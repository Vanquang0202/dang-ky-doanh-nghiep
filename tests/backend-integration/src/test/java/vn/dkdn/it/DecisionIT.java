package vn.dkdn.it;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DecisionIT extends BackendITSupport {
    private record Case(String path, String owner, String other, String officerToken,
                        String secondOfficer, String submissionId, Reply reviewed) {}

    private Case reviewedCase() {
        String owner = login(citizen(), "dan01");
        String other = login(citizen(), "dan02");
        String assigned = login(officer(), "canbo01");
        String second = login(officer(), "canbo02");
        var schema = publish("P01", Map.of("display", "form", "components", List.of(Map.of(
                "type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp",
                "validate", Map.of("required", true)))), List.of());
        Reply created = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P01", "schemaId", schema.path("id").asText()), null, 201);
        String path = "/applications/" + created.get("id").asText();
        Reply saved = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("enterpriseName", "Công ty thử nghiệm"), "files", List.of()),
                created.etag(), 200);
        Reply submitted = checked(citizen(), "POST", path + "/submit", owner, null, saved.etag(), 200);
        Reply received = checked(officer(), "POST", path + "/receive", assigned, null, submitted.etag(), 200);
        Reply reviewed = checked(officer(), "POST", path + "/review", assigned, null, received.etag(), 200);
        return new Case(path, owner, other, assigned, second, submitted.get("submissionId").asText(), reviewed);
    }

    @Test void approveAndRejectKeepLatestSnapshotAndExposeResultOnlyToOwner() {
        Case approved = reviewedCase();
        Reply decision = checked(officer(), "POST", approved.path + "/approve", approved.officerToken,
                Map.of("message", "Kết quả mô phỏng"), approved.reviewed.etag(), 200);
        assertEquals("APPROVED", decision.get("status").asText());
        assertEquals(approved.reviewed.get("version").asInt() + 1, decision.get("version").asInt());
        assertEquals('"' + decision.get("version").asText() + '"', decision.etag());
        Reply result = checked(citizen(), "GET", approved.path + "/result", approved.owner, null, null, 200);
        assertEquals("APPROVED", result.get("decision").asText());
        assertEquals("Kết quả mô phỏng", result.get("message").asText());
        assertEquals(approved.submissionId, result.get("submissionId").asText());
        checked(citizen(), "GET", approved.path + "/result", approved.other, null, null, 404);
        assertEquals("UNDER_REVIEW", scalar("SELECT from_status FROM application_status_history WHERE app_id='" +
                approved.path.substring(14) + "' AND action='APPROVE'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" +
                approved.path.substring(14) + "'"));
        assertEquals("Công ty thử nghiệm", scalar("SELECT data->>'enterpriseName' FROM application_submissions " +
                "WHERE id='" + approved.submissionId + "'"));
        checked(officer(), "POST", approved.path + "/approve", approved.officerToken,
                Map.of("message", "Lặp"), decision.etag(), 409);
        checked(officer(), "POST", approved.path + "/reject", approved.officerToken,
                Map.of("reason", "Lặp"), decision.etag(), 409);
    }

    @Test void rejectionWritesReasonToHistoryAndResult() {
        Case rejected = reviewedCase();
        Reply rejectedResult = checked(officer(), "POST", rejected.path + "/reject", rejected.officerToken,
                Map.of("reason", "Thiếu căn cứ"), rejected.reviewed.etag(), 200);
        assertEquals("REJECTED", rejectedResult.get("status").asText());
        assertEquals("Thiếu căn cứ", checked(citizen(), "GET", rejected.path + "/result",
                rejected.owner, null, null, 200).get("message").asText());
        assertEquals("Thiếu căn cứ", scalar("SELECT reason FROM application_status_history WHERE app_id='" +
                rejected.path.substring(14) + "' AND action='REJECT'"));
    }

    @Test void rejectsMissingTokenWrongScopeStateVersionAndPayload() {
        Case f = reviewedCase();
        checked(citizen(), "GET", f.path + "/result", f.owner, null, null, 404);
        checked(officer(), "POST", f.path + "/approve", null, Map.of("message", "A"), f.reviewed.etag(), 401);
        checked(officer(), "POST", f.path + "/approve", citizenWithOfficerIssuer(),
                Map.of("message", "A"), f.reviewed.etag(), 403);
        checked(officer(), "POST", f.path + "/approve", f.secondOfficer,
                Map.of("message", "A"), f.reviewed.etag(), 404);
        checked(officer(), "POST", f.path + "/approve", f.officerToken,
                Map.of("message", "A"), null, 428);
        checked(officer(), "POST", f.path + "/approve", f.officerToken,
                Map.of("message", "A"), "bad", 400);
        checked(officer(), "POST", f.path + "/approve", f.officerToken,
                Map.of("message", "A"), "\"0\"", 412);
        checked(officer(), "POST", f.path + "/approve", f.officerToken,
                Map.of("message", " "), f.reviewed.etag(), 400);
        checked(officer(), "POST", f.path + "/reject", f.officerToken,
                Map.of("reason", " "), f.reviewed.etag(), 400);
        checked(officer(), "POST", f.path + "/approve", f.officerToken,
                Map.of("reason", "Sai field"), f.reviewed.etag(), 400);
        assertEquals("0", scalar("SELECT count(*) FROM application_results WHERE app_id='" +
                f.path.substring(14) + "'"));
    }

    @Test void concurrentDecisionsCreateOnlyOneResultAndOneHistory() {
        Case f = reviewedCase();
        var a = CompletableFuture.supplyAsync(() -> request(officer(), "POST", f.path + "/approve",
                f.officerToken, Map.of("message", "Đồng ý"), f.reviewed.etag()));
        var b = CompletableFuture.supplyAsync(() -> request(officer(), "POST", f.path + "/reject",
                f.officerToken, Map.of("reason", "Từ chối"), f.reviewed.etag()));
        var first = a.join(); var second = b.join();
        assertEquals(1, List.of(first.status(), second.status()).stream().filter(s -> s == 200).count());
        assertEquals(1, List.of(first.status(), second.status()).stream().filter(s -> s == 412).count());
        String appId = f.path.substring(14);
        assertEquals("1", scalar("SELECT count(*) FROM application_results WHERE app_id='" + appId + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + appId +
                "' AND action IN ('APPROVE','REJECT')"));
        assertEquals(Integer.toString(f.reviewed.get("version").asInt() + 1),
                scalar("SELECT version FROM applications WHERE id='" + appId + "'"));
    }

    @Test void historyFailureRollsBackResultStatusAndVersion() {
        Case f = reviewedCase();
        String appId = f.path.substring(14);
        execute("CREATE FUNCTION fail_decision_history() RETURNS trigger LANGUAGE plpgsql AS $$ " +
                "BEGIN IF NEW.action IN ('APPROVE','REJECT') THEN RAISE EXCEPTION 'test rollback'; " +
                "END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_decision_history BEFORE INSERT ON application_status_history " +
                "FOR EACH ROW EXECUTE FUNCTION fail_decision_history()");
        try {
            Reply failed = request(officer(), "POST", f.path + "/approve", f.officerToken,
                    Map.of("message", "Thử rollback"), f.reviewed.etag());
            assertTrue(failed.status() >= 500, "Lỗi ghi history phải rollback toàn bộ");
        } finally {
            execute("DROP TRIGGER fail_decision_history ON application_status_history");
            execute("DROP FUNCTION fail_decision_history()");
        }
        assertEquals("UNDER_REVIEW", scalar("SELECT status FROM applications WHERE id='" + appId + "'"));
        assertEquals(Integer.toString(f.reviewed.get("version").asInt()),
                scalar("SELECT version FROM applications WHERE id='" + appId + "'"));
        assertEquals("0", scalar("SELECT count(*) FROM application_results WHERE app_id='" + appId + "'"));
        assertEquals("0", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + appId +
                "' AND action='APPROVE'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + appId + "'"));
    }

    @Test void resultInsertFailureLeavesApplicationAndHistoryUntouched() {
        Case f = reviewedCase();
        String appId = f.path.substring(14);
        execute("CREATE FUNCTION fail_decision_result() RETURNS trigger LANGUAGE plpgsql AS $$ " +
                "BEGIN RAISE EXCEPTION 'test result rollback'; END $$");
        execute("CREATE TRIGGER fail_decision_result BEFORE INSERT ON application_results " +
                "FOR EACH ROW EXECUTE FUNCTION fail_decision_result()");
        try {
            Reply failed = request(officer(), "POST", f.path + "/reject", f.officerToken,
                    Map.of("reason", "Thử rollback"), f.reviewed.etag());
            assertTrue(failed.status() >= 500);
        } finally {
            execute("DROP TRIGGER fail_decision_result ON application_results");
            execute("DROP FUNCTION fail_decision_result()");
        }
        assertEquals("UNDER_REVIEW", scalar("SELECT status FROM applications WHERE id='" + appId + "'"));
        assertEquals(Integer.toString(f.reviewed.get("version").asInt()),
                scalar("SELECT version FROM applications WHERE id='" + appId + "'"));
        assertEquals("0", scalar("SELECT count(*) FROM application_results WHERE app_id='" + appId + "'"));
        assertEquals("0", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + appId +
                "' AND action='REJECT'"));
    }
}
