package vn.dkdn.officer.applications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Attachment;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Submission;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Summary;
import vn.dkdn.officer.applications.controller.OfficerApplicationController;
import vn.dkdn.officer.applications.exception.OfficerApplicationErrors.Failure;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository.FileObject;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository.Scope;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository.Locked;
import vn.dkdn.officer.applications.service.OfficerApplicationService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OfficerApplicationServiceTest {
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID APP = UUID.randomUUID();
    private static final UUID SCHEMA = UUID.randomUUID();
    private static final UUID SUBMISSION = UUID.randomUUID();
    private static final UUID FILE = UUID.randomUUID();
    private static final Instant TIME = Instant.parse("2026-12-24T08:30:00Z");
    private final OfficerApplicationRepository repo = mock(OfficerApplicationRepository.class);
    private final S3Client s3 = mock(S3Client.class);
    private final OfficerApplicationService service = new OfficerApplicationService(repo, s3, "test-bucket");
    private final ObjectMapper json = new ObjectMapper();

    @Test void decisionUsesLatestSubmissionAndResultMessage() {
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("UNDER_REVIEW", ACTOR, 3)));
        when(repo.latestSubmissionId(APP)).thenReturn(Optional.of(SUBMISSION));
        var approved = service.decide(ACTOR, APP, "\"3\"", "{\"message\":\"Kết quả thử nghiệm\"}", true);
        assertEquals("APPROVED", approved.status());
        assertEquals(4, approved.version());
        verify(repo).insertResult(APP, SUBMISSION, ACTOR, "APPROVED", "Kết quả thử nghiệm");
        verify(repo).changeStatus(APP, ACTOR, "APPROVED", 3, false);
        verify(repo).insertDecisionHistory(APP, SUBMISSION, ACTOR, true, "Kết quả thử nghiệm", 4);
        clearInvocations(repo);
        var rejected = service.decide(ACTOR, APP, "\"3\"", "{\"reason\":\"  Thiếu căn cứ  \"}", false);
        assertEquals("REJECTED", rejected.status());
        verify(repo).insertResult(APP, SUBMISSION, ACTOR, "REJECTED", "Thiếu căn cứ");
        verify(repo).insertDecisionHistory(APP, SUBMISSION, ACTOR, false, "Thiếu căn cứ", 4);
    }

    @Test void decisionRejectsScopeStateVersionAndPayloadBeforeWrite() {
        assertCode("IF_MATCH_REQUIRED", () -> service.decide(ACTOR, APP, null, "{}", true));
        assertCode("INVALID_ETAG", () -> service.decide(ACTOR, APP, "bad", "{}", true));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("UNDER_REVIEW", UUID.randomUUID(), 3)));
        assertCode("NOT_FOUND", () -> service.decide(ACTOR, APP, "\"3\"", "{}", true));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("UNDER_REVIEW", ACTOR, 3)));
        assertCode("STALE_VERSION", () -> service.decide(ACTOR, APP, "\"2\"", "{}", true));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("APPROVED", ACTOR, 3)));
        assertCode("INVALID_STATE", () -> service.decide(ACTOR, APP, "\"3\"", "{}", true));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("UNDER_REVIEW", ACTOR, 3)));
        assertCode("INVALID_DECISION", () -> service.decide(ACTOR, APP, "\"3\"", "{\"reason\":\"x\"}", true));
        assertCode("INVALID_DECISION", () -> service.decide(ACTOR, APP, "\"3\"", "{\"reason\":\" \"}", false));
        assertCode("INVALID_JSON", () -> service.decide(ACTOR, APP, "\"3\"", "{", true));
        verify(repo, never()).insertResult(any(), any(), any(), any(), any());
    }

    @Test void waitingListUsesStableCursorAndFilters() {
        var a = scope(APP, null, "SUBMITTED");
        var b = scope(UUID.randomUUID(), null, "SUBMITTED");
        when(repo.list(eq(ACTOR), eq("waiting"), eq("SUBMITTED"), eq("P01"), isNull(),
                eq("Công ty"), isNull(), isNull(), eq(2))).thenReturn(List.of(a, b));
        when(repo.list(eq(ACTOR), eq("waiting"), eq("SUBMITTED"), eq("P01"), isNull(),
                eq("Công ty"), eq(TIME), eq(APP), eq(2))).thenReturn(List.of());
        var first = service.list(ACTOR, "waiting", "SUBMITTED", "P01", null, "Công ty", null, 1);
        assertEquals(List.of(a.summary()), first.items());
        assertNotNull(first.nextCursor());
        service.list(ACTOR, "waiting", "SUBMITTED", "P01", null, "Công ty", first.nextCursor(), 1);
        verify(repo).list(eq(ACTOR), eq("waiting"), eq("SUBMITTED"), eq("P01"), isNull(),
                eq("Công ty"), eq(TIME), eq(APP), eq(2));
    }

    @Test void rejectsInvalidFiltersAndCursorBeforeDatabaseAccess() {
        assertCode("INVALID_QUEUE", () -> service.list(ACTOR, "all", null, null, null, null, null, 20));
        assertCode("INVALID_STATUS", () -> service.list(ACTOR, "mine", "DRAFT", null, null, null, null, 20));
        assertCode("INVALID_PAGE", () -> service.list(ACTOR, "mine", null, null, null, null, null, 101));
        assertCode("INVALID_CURSOR", () -> service.list(ACTOR, "mine", null, null, null, null, "invalid", 20));
        verifyNoInteractions(repo);
    }

    @Test void waitingDetailExposesMetadataOnly() {
        when(repo.visible(APP, ACTOR)).thenReturn(Optional.of(scope(APP, null, "SUBMITTED")));
        var detail = service.detail(ACTOR, APP);
        assertEquals("SUBMITTED", detail.application().status());
        assertEquals(SCHEMA, detail.schemaId());
        assertNull(detail.schemaJson());
        assertNull(detail.submission());
        assertTrue(detail.files().isEmpty());
        verify(repo, never()).latestSubmission(any());
    }

    @Test void assignedDetailReadsPinnedSchemaAndLatestSubmissionSnapshot() throws Exception {
        var data = json.readTree("{\"enterpriseName\":\"Bản đã nộp\"}");
        var schema = json.readTree("{\"components\":[]}");
        var documents = json.readTree("[]");
        var submission = new Submission(SUBMISSION, 2, UUID.randomUUID(), TIME, data);
        var attachment = new Attachment(UUID.randomUUID(), "Giấy tờ", FILE, "proof.pdf",
                "application/pdf", 4, "sha");
        when(repo.visible(APP, ACTOR)).thenReturn(Optional.of(scope(APP, ACTOR, "UNDER_REVIEW", 2)));
        when(repo.latestSubmission(APP)).thenReturn(Optional.of(submission));
        when(repo.schemaJson(SCHEMA)).thenReturn(schema);
        when(repo.documents(SCHEMA)).thenReturn(documents);
        when(repo.attachments(SUBMISSION)).thenReturn(List.of(attachment));
        var detail = service.detail(ACTOR, APP);
        assertSame(data, detail.submission().data());
        assertEquals(2, detail.submission().round());
        assertEquals(2, detail.application().latestRound());
        assertSame(schema, detail.schemaJson());
        assertSame(documents, detail.documents());
        assertEquals(List.of(attachment), detail.files());
        assertEquals(SCHEMA, detail.schemaId());
    }

    @Test void missingOrUnassignedApplicationDoesNotExposeSubmission() {
        assertCode("NOT_FOUND", () -> service.detail(ACTOR, APP));
        verify(repo, never()).latestSubmission(any());
    }

    @Test void downloadRequiresAssignedOfficerAndExactSubmissionFile() throws Exception {
        assertCode("INVALID_ROUND", () -> service.openFile(ACTOR, APP, 0, FILE));
        assertCode("NOT_FOUND", () -> service.openFile(ACTOR, APP, 1, FILE));
        verifyNoInteractions(s3);
        when(repo.submittedFile(ACTOR, APP, 2, FILE))
                .thenReturn(Optional.of(new FileObject("applications/key", "proof.pdf", "application/pdf", 4)));
        var response = GetObjectResponse.builder().contentLength(4L).build();
        when(s3.getObject(any(GetObjectRequest.class)))
                .thenReturn(new ResponseInputStream<>(response, new ByteArrayInputStream(new byte[]{1, 2, 3, 4})));
        var opened = service.openFile(ACTOR, APP, 2, FILE);
        try (var stream = opened.stream()) {
            assertArrayEquals(new byte[]{1, 2, 3, 4}, stream.readAllBytes());
        }
        assertEquals("proof.pdf", opened.originalName());
    }

    @Test void storageFailureDoesNotExposeObjectKey() {
        when(repo.submittedFile(ACTOR, APP, 1, FILE))
                .thenReturn(Optional.of(new FileObject("private/key", "proof.pdf", "application/pdf", 4)));
        when(s3.getObject(any(GetObjectRequest.class))).thenThrow(new IllegalStateException("S3 secret"));
        Failure failure = assertThrows(Failure.class, () -> service.openFile(ACTOR, APP, 1, FILE));
        assertEquals(503, failure.status());
        assertEquals("STORAGE_UNAVAILABLE", failure.code());
        assertFalse(failure.getMessage().contains("private/key"));
    }

    @Test void wrongS3ObjectSizeReturnsFileCorruptAndClosesStream() {
        when(repo.submittedFile(ACTOR, APP, 1, FILE))
                .thenReturn(Optional.of(new FileObject("private/key", "proof.pdf", "application/pdf", 4)));
        var stream = new TrackingStream(new byte[]{1, 2, 3, 4, 5});
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength(5L).build(), stream));
        Failure failure = assertThrows(Failure.class, () -> service.openFile(ACTOR, APP, 1, FILE));
        assertEquals(503, failure.status());
        assertEquals("FILE_CORRUPT", failure.code());
        assertEquals(1, stream.closes);
    }

    @Test void timeoutClosesStreamBeforeStreamingCallbackRuns() throws Exception {
        var stream = new TrackingStream(new byte[]{1, 2, 3, 4});
        var mockService = mock(OfficerApplicationService.class);
        when(mockService.openFile(ACTOR, APP, 1, FILE)).thenReturn(
                new OfficerApplicationService.Opened("proof.pdf", "application/pdf", 4, stream));
        var request = new MockHttpServletRequest();
        new OfficerApplicationController(mockService).download(ACTOR, APP, 1, FILE, request);
        assertEquals(0, stream.closes);
        var interceptor = WebAsyncUtils.getAsyncManager(request).getCallableInterceptor(FILE);
        assertNotNull(interceptor);
        var webRequest = new ServletWebRequest(request);
        interceptor.handleTimeout(webRequest, () -> null);
        interceptor.afterCompletion(webRequest, () -> null);
        assertEquals(1, stream.closes);
    }

    private static class TrackingStream extends ByteArrayInputStream {
        int closes;
        TrackingStream(byte[] bytes) { super(bytes); }
        @Override public void close() throws IOException { closes++; super.close(); }
    }

    private Scope scope(UUID id, UUID officer, String status) {
        return scope(id, officer, status, 1);
    }

    private Scope scope(UUID id, UUID officer, String status, int round) {
        return new Scope(new Summary(id, "HS-TEST", "P01", "Thủ tục", "Công ty", status,
                3, round, TIME), officer, SCHEMA, 6, "TEST");
    }

    private void assertCode(String code, org.junit.jupiter.api.function.Executable action) {
        assertEquals(code, assertThrows(Failure.class, action).code());
    }
}
