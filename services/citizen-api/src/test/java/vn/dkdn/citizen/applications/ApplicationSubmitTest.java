package vn.dkdn.citizen.applications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.dkdn.citizen.applications.dto.ApplicationDto.Detail;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.ApplicationRepository;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.DocumentRule;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.DraftLink;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.StoredFile;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.SubmissionRule;
import vn.dkdn.citizen.applications.service.ApplicationService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ApplicationSubmitTest {
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID SCHEMA = UUID.randomUUID();
    private static final UUID DOCUMENT = UUID.randomUUID();
    private static final UUID FILE = UUID.randomUUID();
    private final ObjectMapper json = new ObjectMapper();
    private ApplicationRepository repo;
    private ApplicationService service;

    @BeforeEach void setup() throws Exception {
        repo = mock(ApplicationRepository.class);
        service = new ApplicationService(repo);
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 3, "Công ty A")));
        when(repo.draftLinks(APP)).thenReturn(List.of(new DraftLink(DOCUMENT, FILE)));
        when(repo.documentRules(SCHEMA)).thenReturn(List.of(
                new DocumentRule(DOCUMENT, 2, 4096, List.of("application/pdf"))));
        when(repo.submissionRules(SCHEMA)).thenReturn(List.of(
                new SubmissionRule(DOCUMENT, "REQUIRED", null, 1)));
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(new StoredFile(
                FILE, APP, "READY", null, null, "application/pdf", 100)));
        when(repo.markSubmitted(eq(OWNER), eq(APP), eq(3L), eq("Công ty A"))).thenReturn(1);
    }

    @Test void submitsSavedDataAndFilesInOrder() {
        var result = service.submit(OWNER, APP, "\"3\"", null);
        assertEquals("SUBMITTED", result.status());
        assertEquals(4, result.version());
        assertEquals(1, result.round());
        var order = inOrder(repo);
        order.verify(repo).lock(OWNER, APP);
        order.verify(repo).draftLinks(APP);
        order.verify(repo).lockFile(APP, FILE);
        order.verify(repo).insertSubmission(eq(result.submissionId()), eq(APP), any(), eq(OWNER));
        order.verify(repo).snapshotFiles(result.submissionId(), APP);
        order.verify(repo).clearDraftFiles(APP);
        order.verify(repo).markSubmitted(OWNER, APP, 3, "Công ty A");
        order.verify(repo).insertSubmitHistory(APP, result.submissionId(), OWNER, 4);
    }

    @Test void resubmitCreatesNextRoundAfterValidatingPinnedSchemaAndFiles() {
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(supplementDetail(5, "Công ty B")));
        when(repo.markResubmitted(OWNER, APP, 5, "Công ty B")).thenReturn(1);
        var result = service.resubmit(OWNER, APP, "\"5\"", null);
        assertEquals("RESUBMITTED", result.status());
        assertEquals(6, result.version());
        assertEquals(2, result.round());
        var order = inOrder(repo);
        order.verify(repo).lock(OWNER, APP);
        order.verify(repo).draftLinks(APP);
        order.verify(repo).lockFile(APP, FILE);
        order.verify(repo).insertResubmission(eq(result.submissionId()), eq(APP), eq(2), any(), eq(OWNER));
        order.verify(repo).snapshotFiles(result.submissionId(), APP);
        order.verify(repo).clearDraftFiles(APP);
        order.verify(repo).markResubmitted(OWNER, APP, 5, "Công ty B");
        order.verify(repo).insertResubmitHistory(APP, result.submissionId(), OWNER, 6);
        verify(repo, never()).insertSubmission(any(), any(), any(), any());
    }

    @Test void resubmitRejectsOtherOwnerStaleStateMissingDataAndHistoryFailure() {
        when(repo.lock(OWNER, APP)).thenReturn(Optional.empty());
        assertResubmitError(404, "NOT_FOUND", "\"5\"");
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(supplementDetail(5, "Công ty B")));
        assertResubmitError(412, "STALE_VERSION", "\"4\"");
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 5, "Công ty B")));
        assertResubmitError(409, "NOT_RESUBMITTABLE", "\"5\"");
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(supplementDetail(5, "")));
        assertResubmitError(422, "VALIDATION_FAILED", "\"5\"");
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(supplementDetail(5, "Công ty B")));
        when(repo.draftLinks(APP)).thenReturn(List.of());
        assertResubmitError(422, "MISSING_DOCUMENT", "\"5\"");
        when(repo.draftLinks(APP)).thenReturn(List.of(new DraftLink(DOCUMENT, FILE)));
        when(repo.markResubmitted(OWNER, APP, 5, "Công ty B")).thenReturn(1);
        doThrow(new IllegalStateException("history failure"))
                .when(repo).insertResubmitHistory(eq(APP), any(), eq(OWNER), eq(6L));
        assertThrows(IllegalStateException.class, () -> service.resubmit(OWNER, APP, "\"5\"", null));
        verify(repo).snapshotFiles(any(), eq(APP));
    }

    @Test void supplementalDraftUsesPinnedSchemaAndRetainsPreviousEnterpriseName() {
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(supplementDetail(5, "Công ty B")));
        when(repo.saveDraft(eq(OWNER), eq(APP), eq(5L), any(), eq("Công ty B"))).thenReturn(1);
        when(repo.find(OWNER, APP)).thenReturn(Optional.of(supplementDetail(6, "Công ty B")));
        String body = "{\"data\":{\"enterpriseName\":\"Công ty B\"},\"files\":[]}";
        assertEquals(6, service.save(OWNER, APP, "\"5\"", body).version());
        verify(repo).replaceDraftFiles(APP, SCHEMA, List.of());
    }

    @Test void rejectsMissingFormFieldAndRequiredDocument() {
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 3, "")));
        assertError(422, "VALIDATION_FAILED", "\"3\"", null);
        verify(repo, never()).draftLinks(any());

        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 3, "Công ty A")));
        when(repo.draftLinks(APP)).thenReturn(List.of());
        assertError(422, "MISSING_DOCUMENT", "\"3\"", null);
        verify(repo, never()).insertSubmission(any(), any(), any(), any());
    }

    @Test void conditionalDocumentDependsOnSavedData() throws Exception {
        var condition = json.readTree("{\"op\":\"EQ\",\"key\":\"enterpriseName\",\"value\":\"Công ty A\"}");
        when(repo.submissionRules(SCHEMA)).thenReturn(List.of(
                new SubmissionRule(DOCUMENT, "CONDITIONAL", condition, 1)));
        when(repo.draftLinks(APP)).thenReturn(List.of());
        assertError(422, "MISSING_DOCUMENT", "\"3\"", null);
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 3, "Công ty B")));
        when(repo.markSubmitted(eq(OWNER), eq(APP), eq(3L), eq("Công ty B"))).thenReturn(1);
        assertEquals("SUBMITTED", service.submit(OWNER, APP, "\"3\"", null).status());
    }

    @Test void rejectsOtherOwnerOldVersionDuplicateAndBody() {
        when(repo.lock(OWNER, APP)).thenReturn(Optional.empty());
        assertError(404, "NOT_FOUND", "\"3\"", null);
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 3, "Công ty A")));
        assertError(428, "IF_MATCH_REQUIRED", null, null);
        assertError(412, "STALE_VERSION", "\"2\"", null);
        assertError(400, "INVALID_REQUEST", "\"3\"", "{}");
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("SUBMITTED", 4, "Công ty A")));
        assertError(412, "STALE_VERSION", "\"3\"", null);
        assertError(409, "NOT_SUBMITTABLE", "\"4\"", null);
        verify(repo, never()).insertSubmission(any(), any(), any(), any());
    }

    @Test void rejectsUnavailableFileBeforeWritingAndPropagatesHistoryFailure() {
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(new StoredFile(
                FILE, APP, "FAILED", null, null, "application/pdf", 100)));
        assertError(422, "FILE_NOT_READY", "\"3\"", null);
        verify(repo, never()).insertSubmission(any(), any(), any(), any());
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(new StoredFile(
                FILE, APP, "READY", null, null, "application/pdf", 100)));
        doThrow(new IllegalStateException("history failure"))
                .when(repo).insertSubmitHistory(eq(APP), any(), eq(OWNER), eq(4L));
        assertThrows(IllegalStateException.class, () -> service.submit(OWNER, APP, "\"3\"", null));
        verify(repo).snapshotFiles(any(), eq(APP));
    }

    @Test void rechecksFileOwnerFormatSizeAndMaximumAtSubmit() {
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.empty());
        assertError(422, "INVALID_FILE", "\"3\"", null);
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(new StoredFile(
                FILE, APP, "READY", null, null, "image/png", 100)));
        assertError(422, "FILE_FORMAT", "\"3\"", null);
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(new StoredFile(
                FILE, APP, "READY", null, null, "application/pdf", 4097)));
        assertError(422, "FILE_TOO_LARGE", "\"3\"", null);
        when(repo.draftLinks(APP)).thenReturn(List.of(new DraftLink(DOCUMENT, FILE),
                new DraftLink(DOCUMENT, UUID.randomUUID()), new DraftLink(DOCUMENT, UUID.randomUUID())));
        assertError(422, "TOO_MANY_FILES", "\"3\"", null);
        verify(repo, never()).insertSubmission(any(), any(), any(), any());
    }

    private void assertError(int status, String code, String match, String body) {
        var error = assertThrows(ApplicationException.class,
                () -> service.submit(OWNER, APP, match, body));
        assertEquals(status, error.status());
        assertEquals(code, error.code());
    }

    private void assertResubmitError(int status, String code, String match) {
        var error = assertThrows(ApplicationException.class,
                () -> service.resubmit(OWNER, APP, match, null));
        assertEquals(status, error.status());
        assertEquals(code, error.code());
    }

    private Detail supplementDetail(long version, String name) {
        Detail draft = detail("SUPPLEMENT_REQUIRED", version, name);
        return new Detail(draft.id(), draft.code(), draft.procedureCode(), draft.procedureName(),
                draft.schemaId(), draft.revisionNo(), draft.enterpriseName(), draft.status(),
                draft.version(), 1, draft.allowedActions(), draft.createdAt(), draft.updatedAt(),
                draft.sourceRef(), draft.schemaJson(), draft.data(), draft.files(), draft.documents());
    }

    private Detail detail(String status, long version, String name) {
        var schema = json.createObjectNode();
        schema.putArray("components").addObject().put("type", "textfield")
                .put("key", "enterpriseName").put("label", "Tên doanh nghiệp")
                .putObject("validate").put("required", true);
        var data = json.createObjectNode();
        if (!name.isEmpty()) data.put("enterpriseName", name);
        return new Detail(APP, "HS", "P01", "Thủ tục", SCHEMA, 1, null, status,
                version, null, List.of(), Instant.EPOCH, Instant.EPOCH,
                "TEST", schema, data, List.of(), null);
    }
}
