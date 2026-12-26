package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SupplementIT extends BackendITSupport {
    private record Case(String owner, String other, String officer, String secondOfficer,
                        String schemaId, String documentId, String appId, String fileId,
                        String submissionId, String path, Reply reviewed, byte[] content) {}

    private Case reviewedCase() {
        String owner = login(citizen(), "dan01");
        String other = login(citizen(), "dan02");
        String officerToken = login(officer(), "canbo01");
        String secondOfficer = login(officer(), "canbo02");
        JsonNode schema = publish("P01", Map.of("display", "form", "components", List.of(Map.of(
                "type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp",
                "validate", Map.of("required", true)))),
                List.of(doc(typeId(), "REQUIRED", 1, 2, List.of("application/pdf"))));
        String documentId = checked(citizen(), "GET", "/procedures/P01", owner,
                null, null, 200).get("documents").get(0).path("id").asText();
        Reply created = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P01", "schemaId", schema.path("id").asText()), null, 201);
        String appId = created.get("id").asText();
        String path = "/applications/" + appId;
        byte[] content = pdf();
        Reply uploaded = upload(citizen(), appId, documentId, owner, content, "round-one.pdf", "application/pdf");
        assertEquals(201, uploaded.status());
        Reply saved = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("enterpriseName", "Công ty vòng một"),
                        "files", List.of(link(documentId, uploaded.get("fileId").asText()))), created.etag(), 200);
        Reply submitted = checked(citizen(), "POST", path + "/submit", owner, null, saved.etag(), 200);
        Reply received = checked(officer(), "POST", path + "/receive", officerToken,
                null, submitted.etag(), 200);
        Reply reviewed = checked(officer(), "POST", path + "/review", officerToken,
                null, received.etag(), 200);
        return new Case(owner, other, officerToken, secondOfficer, schema.path("id").asText(),
                documentId, appId, uploaded.get("fileId").asText(),
                submitted.get("submissionId").asText(), path, reviewed, content);
    }

    private static Map<String, String> link(String documentId, String fileId) {
        return Map.of("documentId", documentId, "fileId", fileId);
    }

    @Test
    void supplementCopiesRoundOneAndResubmitKeepsBothSnapshots() {
        Case f = reviewedCase();
        Reply required = checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", " Cần bổ sung quyết định "), f.reviewed.etag(), 200);
        assertEquals("SUPPLEMENT_REQUIRED", required.get("status").asText());
        assertEquals(1, required.get("version").asInt() - f.reviewed.get("version").asInt());
        assertEquals("Cần bổ sung quyết định", scalar("SELECT reason FROM application_status_history WHERE app_id='" +
                f.appId + "' AND action='SUPPLEMENT'"));
        assertEquals(f.submissionId, scalar("SELECT submission_id FROM application_status_history WHERE app_id='" +
                f.appId + "' AND action='SUPPLEMENT'"));
        JsonNode history = checked(citizen(), "GET", f.path + "/history", f.owner,
                null, null, 200).body();
        assertEquals("Cần bổ sung quyết định", history.get(history.size() - 1).path("reason").asText());
        checked(citizen(), "GET", f.path + "/history", f.other, null, null, 404);
        Reply draft = checked(citizen(), "GET", f.path, f.owner, null, null, 200);
        assertEquals("SUPPLEMENT_REQUIRED", draft.get("status").asText());
        assertEquals(f.schemaId, draft.get("schemaId").asText());
        assertEquals("Công ty vòng một", draft.get("data").path("enterpriseName").asText());
        assertEquals(f.fileId, draft.get("files").get(0).path("fileId").asText());
        assertTrue(draft.get("allowedActions").toString().contains("RESUBMIT"));

        JsonNode nextDraft = checked(officer(), "POST", "/procedures/P01/schemas", f.officer,
                Map.of(), null, 201).body();
        JsonNode nextSaved = checked(officer(), "PUT", "/schemas/" + nextDraft.path("id").asText(), f.officer,
                Map.of("schemaJson", Map.of("display", "form", "components", List.of(Map.of(
                        "type", "textfield", "key", "enterpriseName", "label", "Tên mới",
                        "validate", Map.of("required", true)))),
                        "documents", List.of(doc(typeId(), "REQUIRED", 1, 2, List.of("application/pdf"))),
                        "sourceRef", "TEST"), tag(nextDraft), 200).body();
        checked(officer(), "POST", "/schemas/" + nextDraft.path("id").asText() + "/publish", f.officer,
                Map.of("expectedPublishedId", f.schemaId), tag(nextSaved), 200);
        assertEquals(f.schemaId, checked(citizen(), "GET", f.path, f.owner, null, null, 200)
                .get("schemaId").asText());

        Reply uploaded = upload(citizen(), f.appId, f.documentId, f.owner,
                f.content, "round-two.pdf", "application/pdf");
        assertEquals(201, uploaded.status());
        String replacement = uploaded.get("fileId").asText();
        Reply saved = checked(citizen(), "PUT", f.path + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", "Công ty vòng hai"),
                        "files", List.of(link(f.documentId, replacement))), draft.etag(), 200);
        assertEquals("Công ty vòng một", scalar("SELECT enterprise_name FROM applications WHERE id='" + f.appId + "'"));
        assertEquals("Công ty vòng một", scalar("SELECT data->>'enterpriseName' FROM application_submissions " +
                "WHERE app_id='" + f.appId + "' AND round_no=1"));
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, draft.etag(), 412);
        Reply resubmitted = checked(citizen(), "POST", f.path + "/resubmit", f.owner,
                null, saved.etag(), 200);
        assertEquals("RESUBMITTED", resubmitted.get("status").asText());
        assertEquals(2, resubmitted.get("round").asInt());
        assertEquals("2", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + f.appId + "'"));
        assertEquals(f.fileId, scalar("SELECT file_id FROM attachments a JOIN application_submissions s " +
                "ON s.id=a.submission_id WHERE s.app_id='" + f.appId + "' AND s.round_no=1"));
        assertEquals(replacement, scalar("SELECT file_id FROM attachments a JOIN application_submissions s " +
                "ON s.id=a.submission_id WHERE s.app_id='" + f.appId + "' AND s.round_no=2"));
        assertEquals(f.schemaId, scalar("SELECT schema_id FROM applications WHERE id='" + f.appId + "'"));
        assertEquals("Công ty vòng hai", scalar("SELECT enterprise_name FROM applications WHERE id='" + f.appId + "'"));
        Reply detail = checked(citizen(), "GET", f.path, f.owner, null, null, 200);
        assertEquals("RESUBMITTED", detail.get("status").asText());
        assertEquals(2, detail.get("latestRound").asInt());
        assertEquals(replacement, detail.get("files").get(0).path("fileId").asText());
        assertArrayEquals(f.content, checked(officer(), "GET", f.path + "/submissions/1/files/" +
                f.fileId + "/content", f.officer, null, null, 200).bytes());
        checked(officer(), "POST", f.path + "/review", f.secondOfficer, null, resubmitted.etag(), 404);
        Reply reviewedAgain = checked(officer(), "POST", f.path + "/review", f.officer,
                null, resubmitted.etag(), 200);
        assertEquals("UNDER_REVIEW", reviewedAgain.get("status").asText());
        assertEquals(resubmitted.get("submissionId").asText(), scalar("SELECT submission_id FROM " +
                "application_status_history WHERE app_id='" + f.appId + "' AND action='REVIEW' " +
                "ORDER BY app_version DESC LIMIT 1"));
    }

    @Test
    void supplementAndResubmitRejectInvalidAuthorizationStateVersionAndPayload() {
        Case f = reviewedCase();
        checked(officer(), "POST", f.path + "/supplement", null,
                Map.of("reason", "A"), f.reviewed.etag(), 401);
        checked(officer(), "POST", f.path + "/supplement", citizenWithOfficerIssuer(),
                Map.of("reason", "A"), f.reviewed.etag(), 403);
        checked(officer(), "POST", f.path + "/supplement", f.secondOfficer,
                Map.of("reason", "A"), f.reviewed.etag(), 404);
        checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "A"), null, 428);
        checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "A"), "invalid", 400);
        checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "A"), "\"0\"", 412);
        checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", " "), f.reviewed.etag(), 400);
        checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("other", "A"), f.reviewed.etag(), 400);
        Reply required = checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "Bổ sung"), f.reviewed.etag(), 200);
        checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "Lặp"), required.etag(), 409);
        checked(citizen(), "PUT", f.path + "/draft", f.other,
                Map.of("data", Map.of(), "files", List.of()), required.etag(), 404);
        checked(citizen(), "POST", f.path + "/resubmit", f.other, null, required.etag(), 404);
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, null, 428);
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, "invalid", 400);
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, f.reviewed.etag(), 412);
        checked(citizen(), "POST", f.path + "/submit", f.owner, null, required.etag(), 409);
        Reply incomplete = checked(citizen(), "PUT", f.path + "/draft", f.owner,
                Map.of("data", Map.of(), "files", List.of()), required.etag(), 200);
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, incomplete.etag(), 422);
        Reply noFiles = checked(citizen(), "PUT", f.path + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", "Công ty đã sửa"), "files", List.of()),
                incomplete.etag(), 200);
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, noFiles.etag(), 422);
        Reply restored = checked(citizen(), "PUT", f.path + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", "Công ty đã sửa"),
                        "files", List.of(link(f.documentId, f.fileId))), noFiles.etag(), 200);
        Reply resubmitted = checked(citizen(), "POST", f.path + "/resubmit", f.owner,
                null, restored.etag(), 200);
        checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, resubmitted.etag(), 409);
        checked(citizen(), "PUT", f.path + "/draft", f.owner,
                Map.of("data", Map.of(), "files", List.of()), resubmitted.etag(), 409);
    }

    @Test
    void concurrentResubmitCreatesOneRoundOnly() {
        Case f = reviewedCase();
        Reply required = checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "Bổ sung"), f.reviewed.etag(), 200);
        var one = CompletableFuture.supplyAsync(() -> request(citizen(), "POST", f.path + "/resubmit",
                f.owner, null, required.etag()));
        var two = CompletableFuture.supplyAsync(() -> request(citizen(), "POST", f.path + "/resubmit",
                f.owner, null, required.etag()));
        List<Integer> statuses = new ArrayList<>(List.of(one.join().status(), two.join().status()));
        statuses.sort(Integer::compareTo);
        assertEquals(List.of(200, 412), statuses);
        assertEquals("2", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + f.appId + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" +
                f.appId + "' AND action='RESUBMIT'"));
        assertEquals("1,1", scalar("SELECT string_agg(file_count::text,',' ORDER BY round_no) FROM (" +
                "SELECT s.round_no,count(a.file_id) AS file_count FROM application_submissions s " +
                "LEFT JOIN attachments a ON a.submission_id=s.id WHERE s.app_id='" + f.appId +
                "' GROUP BY s.round_no) counted"));
        assertEquals("0", scalar("SELECT count(*) FROM application_results WHERE app_id='" + f.appId + "'"));
        assertEquals(required.get("version").asInt() + 1,
                Integer.parseInt(scalar("SELECT version FROM applications WHERE id='" + f.appId + "'")));
    }

    @Test
    void supplementAndResubmitRollBackOnHistoryFailure() {
        Case f = reviewedCase();
        execute("CREATE FUNCTION fail_supplement_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.app_id='" + f.appId + "' AND NEW.action='SUPPLEMENT' THEN " +
                "RAISE EXCEPTION 'supplement failure'; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_supplement_it BEFORE INSERT ON application_status_history " +
                "FOR EACH ROW EXECUTE FUNCTION fail_supplement_it()");
        try {
            checked(officer(), "POST", f.path + "/supplement", f.officer,
                    Map.of("reason", "Bổ sung"), f.reviewed.etag(), 500);
            assertEquals("UNDER_REVIEW", scalar("SELECT status FROM applications WHERE id='" + f.appId + "'"));
            assertEquals("t", scalar("SELECT draft_data IS NULL FROM applications WHERE id='" + f.appId + "'"));
            assertEquals("0", scalar("SELECT count(*) FROM draft_attachments WHERE app_id='" + f.appId + "'"));
            assertEquals(f.reviewed.get("version").asInt(),
                    Integer.parseInt(scalar("SELECT version FROM applications WHERE id='" + f.appId + "'")));
        } finally {
            execute("DROP TRIGGER fail_supplement_it ON application_status_history");
            execute("DROP FUNCTION fail_supplement_it()");
        }
        Reply required = checked(officer(), "POST", f.path + "/supplement", f.officer,
                Map.of("reason", "Bổ sung"), f.reviewed.etag(), 200);
        execute("CREATE FUNCTION fail_resubmit_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.app_id='" + f.appId + "' AND NEW.action='RESUBMIT' THEN " +
                "RAISE EXCEPTION 'resubmit failure'; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_resubmit_it BEFORE INSERT ON application_status_history " +
                "FOR EACH ROW EXECUTE FUNCTION fail_resubmit_it()");
        try {
            checked(citizen(), "POST", f.path + "/resubmit", f.owner, null, required.etag(), 500);
            assertEquals("SUPPLEMENT_REQUIRED", scalar("SELECT status FROM applications WHERE id='" + f.appId + "'"));
            assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + f.appId + "'"));
            assertEquals("1", scalar("SELECT count(*) FROM attachments a JOIN application_submissions s " +
                    "ON s.id=a.submission_id WHERE s.app_id='" + f.appId + "'"));
            assertEquals("1", scalar("SELECT count(*) FROM draft_attachments WHERE app_id='" + f.appId + "'"));
            assertEquals("Công ty vòng một", scalar("SELECT draft_data->>'enterpriseName' FROM applications " +
                    "WHERE id='" + f.appId + "'"));
            assertEquals(required.get("version").asInt(),
                    Integer.parseInt(scalar("SELECT version FROM applications WHERE id='" + f.appId + "'")));
        } finally {
            execute("DROP TRIGGER fail_resubmit_it ON application_status_history");
            execute("DROP FUNCTION fail_resubmit_it()");
        }
    }
}
