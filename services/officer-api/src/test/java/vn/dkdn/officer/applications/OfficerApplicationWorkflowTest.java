package vn.dkdn.officer.applications;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.ActionResult;
import vn.dkdn.officer.applications.exception.OfficerApplicationErrors.Failure;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository.Locked;
import vn.dkdn.officer.applications.service.OfficerApplicationService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OfficerApplicationWorkflowTest {
    private static final UUID APP = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final UUID SUBMISSION = UUID.randomUUID();
    private final OfficerApplicationRepository repo = mock(OfficerApplicationRepository.class);
    private final OfficerApplicationService service = new OfficerApplicationService(repo, null, "unused");

    @Test void receiveAssignsCurrentOfficerAndWritesHistoryForLatestSubmission() {
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("SUBMITTED", null, 7)));
        when(repo.latestSubmissionId(APP)).thenReturn(Optional.of(SUBMISSION));
        ActionResult result = service.receive(ACTOR, APP, "\"7\"");
        assertEquals("RECEIVED", result.status());
        assertEquals(8, result.version());
        var ordered = inOrder(repo);
        ordered.verify(repo).lock(APP);
        ordered.verify(repo).latestSubmissionId(APP);
        ordered.verify(repo).changeStatus(APP, ACTOR, "RECEIVED", 7, true);
        ordered.verify(repo).insertHistory(APP, SUBMISSION, ACTOR, "RECEIVE", "SUBMITTED", "RECEIVED", 8);
    }

    @Test void reviewRequiresAssignedOfficerAndWritesHistory() {
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("RECEIVED", ACTOR, 8)));
        when(repo.latestSubmissionId(APP)).thenReturn(Optional.of(SUBMISSION));
        ActionResult result = service.startReview(ACTOR, APP, "\"8\"");
        assertEquals("UNDER_REVIEW", result.status());
        assertEquals(9, result.version());
        verify(repo).changeStatus(APP, ACTOR, "UNDER_REVIEW", 8, false);
        verify(repo).insertHistory(APP, SUBMISSION, ACTOR, "REVIEW", "RECEIVED", "UNDER_REVIEW", 9);
    }

    @Test void rejectsMissingAndInvalidIfMatchBeforeLock() {
        assertFailure(428, "IF_MATCH_REQUIRED", () -> service.receive(ACTOR, APP, null));
        assertFailure(400, "INVALID_ETAG", () -> service.receive(ACTOR, APP, "7"));
        assertFailure(400, "INVALID_ETAG", () -> service.receive(ACTOR, APP, "\"99999999999999999999\""));
        verifyNoInteractions(repo);
    }

    @Test void rejectsMissingDraftOtherOfficerStaleAndInvalidState() {
        assertFailure(404, "NOT_FOUND", () -> service.receive(ACTOR, APP, "\"1\""));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("DRAFT", null, 1)));
        assertFailure(404, "NOT_FOUND", () -> service.receive(ACTOR, APP, "\"1\""));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("RECEIVED", OTHER, 2)));
        assertFailure(404, "NOT_FOUND", () -> service.receive(ACTOR, APP, "\"1\""));
        assertFailure(404, "NOT_FOUND", () -> service.startReview(ACTOR, APP, "\"2\""));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("SUBMITTED", null, 3)));
        assertFailure(412, "STALE_VERSION", () -> service.receive(ACTOR, APP, "\"2\""));
        assertFailure(404, "NOT_FOUND", () -> service.startReview(ACTOR, APP, "\"3\""));
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("UNDER_REVIEW", ACTOR, 4)));
        assertFailure(409, "INVALID_STATE", () -> service.startReview(ACTOR, APP, "\"4\""));
        assertFailure(409, "INVALID_STATE", () -> service.receive(ACTOR, APP, "\"4\""));
        verify(repo, never()).changeStatus(any(), any(), any(), anyLong(), anyBoolean());
        verify(repo, never()).insertHistory(any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test void missingSubmissionPreventsUpdateAndHistoryFailurePropagates() {
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("SUBMITTED", null, 7)));
        assertFailure(409, "SUBMISSION_MISSING", () -> service.receive(ACTOR, APP, "\"7\""));
        verify(repo, never()).changeStatus(any(), any(), any(), anyLong(), anyBoolean());
        when(repo.latestSubmissionId(APP)).thenReturn(Optional.of(SUBMISSION));
        doThrow(new IllegalStateException("history failure")).when(repo)
                .insertHistory(APP, SUBMISSION, ACTOR, "RECEIVE", "SUBMITTED", "RECEIVED", 8);
        assertThrows(IllegalStateException.class, () -> service.receive(ACTOR, APP, "\"7\""));
    }

    @Test void submittedAlreadyAssignedToCurrentOfficerCannotBeReceivedAgain() {
        when(repo.lock(APP)).thenReturn(Optional.of(new Locked("SUBMITTED", ACTOR, 7)));
        assertFailure(409, "INVALID_STATE", () -> service.receive(ACTOR, APP, "\"7\""));
        verify(repo, never()).latestSubmissionId(any());
        verify(repo, never()).changeStatus(any(), any(), any(), anyLong(), anyBoolean());
        verify(repo, never()).insertHistory(any(), any(), any(), any(), any(), any(), anyLong());
    }

    private void assertFailure(int status, String code, org.junit.jupiter.api.function.Executable action) {
        Failure failure = assertThrows(Failure.class, action);
        assertEquals(status, failure.status());
        assertEquals(code, failure.code());
    }
}
