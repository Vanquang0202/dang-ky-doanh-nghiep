package vn.dkdn.citizen.applications;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.dkdn.citizen.applications.dto.ApplicationDto.AttachedFile;
import vn.dkdn.citizen.applications.dto.ApplicationDto.Detail;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.ApplicationRepository;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.DocumentRule;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.StoredFile;
import vn.dkdn.citizen.applications.service.ApplicationService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ApplicationDraftFilesTest {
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
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 0)));
        when(repo.documentRules(SCHEMA)).thenReturn(List.of(
                new DocumentRule(DOCUMENT, 1, 1000, List.of("image/png"))));
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(file("READY", null, "image/png", 500)));
        when(repo.saveDraft(eq(OWNER), eq(APP), eq(0L), any(), nullable(String.class))).thenReturn(1);
        when(repo.find(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 1).withFiles(
                List.of(new AttachedFile(DOCUMENT, FILE, "proof.png", "image/png", 500, "sha")))));
    }

    @Test void savesFileWithIncompleteDraftAndReturnsUpdatedDetail() {
        Detail result = service.save(OWNER, APP, "\"0\"", request(DOCUMENT, FILE));
        assertEquals(1, result.version());
        assertEquals(FILE, result.files().getFirst().fileId());
        var order = inOrder(repo);
        order.verify(repo).lock(OWNER, APP);
        order.verify(repo).lockFile(APP, FILE);
        order.verify(repo).saveDraft(eq(OWNER), eq(APP), eq(0L), any(), nullable(String.class));
        order.verify(repo).replaceDraftFiles(eq(APP), eq(SCHEMA), argThat(links ->
                links.size() == 1 && links.getFirst().fileId().equals(FILE)));
        order.verify(repo).find(OWNER, APP);
    }

    @Test void rejectsWrongOwnerStatusAndVersionBeforeFileLookup() throws Exception {
        when(repo.lock(OWNER, APP)).thenReturn(Optional.empty());
        assertError(404, request(DOCUMENT, FILE), "\"0\"");
        verify(repo, never()).lockFile(any(), any());

        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("SUBMITTED", 0)));
        assertError(409, request(DOCUMENT, FILE), "\"0\"");
        when(repo.lock(OWNER, APP)).thenReturn(Optional.of(detail("DRAFT", 1)));
        assertError(412, request(DOCUMENT, FILE), "\"0\"");
        verify(repo, never()).replaceDraftFiles(any(), any(), any());
    }

    @Test void rejectsInvalidDocumentDuplicateAndExcessCount() {
        assertError(422, request(UUID.randomUUID(), FILE), "\"0\"");
        String one = "{\"documentId\":\"" + DOCUMENT + "\",\"fileId\":\"" + FILE + "\"}";
        assertError(422, "{\"data\":{},\"files\":[" + one + "," + one + "]}", "\"0\"");
        String two = "{\"documentId\":\"" + DOCUMENT + "\",\"fileId\":\"" + UUID.randomUUID() + "\"}";
        assertError(422, "{\"data\":{},\"files\":[" + one + "," + two + "]}", "\"0\"");
        assertError(422, "{\"data\":{},\"files\":[null]}", "\"0\"");
    }

    @Test void rejectsWrongApplicationAndUnavailableOrNonconformingFile() {
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.empty());
        assertError(422, request(DOCUMENT, FILE), "\"0\"");
        for (String state : List.of("PENDING", "FAILED")) {
            when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(file(state, null, "image/png", 500)));
            assertError(422, request(DOCUMENT, FILE), "\"0\"");
        }
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(file("READY", Instant.now(), "image/png", 500)));
        assertError(422, request(DOCUMENT, FILE), "\"0\"");
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(file("READY", null, "image/jpeg", 500)));
        assertError(422, request(DOCUMENT, FILE), "\"0\"");
        when(repo.lockFile(APP, FILE)).thenReturn(Optional.of(file("READY", null, "image/png", 1001)));
        assertError(422, request(DOCUMENT, FILE), "\"0\"");
        verify(repo, never()).replaceDraftFiles(any(), any(), any());
    }

    private void assertError(int status, String body, String match) {
        assertEquals(status, assertThrows(ApplicationException.class,
                () -> service.save(OWNER, APP, match, body)).status());
    }

    private String request(UUID document, UUID file) {
        return "{\"data\":{},\"files\":[{\"documentId\":\"" + document
                + "\",\"fileId\":\"" + file + "\"}]}";
    }

    private StoredFile file(String state, Instant purgeAt, String mediaType, long size) {
        return new StoredFile(FILE, APP, state, purgeAt, null, mediaType, size);
    }

    private Detail detail(String status, long version) {
        return new Detail(APP, "HS", "P01", "Thủ tục", SCHEMA, 1, null, status,
                version, null, List.of("SAVE_DRAFT"), Instant.EPOCH, Instant.EPOCH,
                "TEST", json.createObjectNode(), json.createObjectNode(), List.of(), null);
    }
}
