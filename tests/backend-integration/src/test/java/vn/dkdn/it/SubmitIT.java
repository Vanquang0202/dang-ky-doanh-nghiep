package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SubmitIT extends BackendITSupport {
    private record Fixture(String owner, String other, String manager, String secondOfficer,
            String schemaId, String requiredId, String conditionalId, byte[] pdf) {}
    private record Prepared(String id, String fileId, String etag, String name) {
        String path() { return "/applications/" + id; }
    }
    private Fixture fixture() {
        execute("INSERT INTO document_types(code,name) VALUES ('DOC_COND','Giấy tờ theo điều kiện')");
        String owner = login(citizen(), "dan01"), other = login(citizen(), "dan02");
        String manager = login(officer(), "canbo01"), staff = login(officer(), "canbo02");
        Map<String,Object> conditional = doc(scalar("SELECT id FROM document_types WHERE code='DOC_COND'"),
                "CONDITIONAL", 1, 2, List.of("application/pdf"));
        conditional.put("conditionJson", Map.of("op", "AND", "rules", List.of(
                Map.of("op", "OR", "rules", List.of(
                        Map.of("op", "EQ", "key", "enterpriseName", "value", "Công ty điều kiện"),
                        Map.of("op", "EQ", "key", "enterpriseName", "value", "Công ty điều kiện 2"))),
                Map.of("op", "NE", "key", "enterpriseName", "value", "Không áp dụng"))));
        JsonNode schema = publish("P01", Map.of("display", "form", "components", List.of(Map.of(
                "type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp",
                "validate", Map.of("required", true)))),
                List.of(doc(typeId(), "REQUIRED", 1, 2, List.of("application/pdf")), conditional));
        JsonNode docs = checked(citizen(), "GET", "/procedures/P01", owner, null, null, 200).get("documents");
        String required = null, condition = null;
        for (JsonNode item : docs) {
            if (item.path("mode").asText().equals("REQUIRED")) required = item.path("id").asText();
            if (item.path("mode").asText().equals("CONDITIONAL")) condition = item.path("id").asText();
        }
        assertNotNull(required); assertNotNull(condition);
        return new Fixture(owner, other, manager, staff, schema.path("id").asText(), required, condition, pdf());
    }
    private Reply c(Fixture f, String method, String path, String token, Object body, String tag, int status) {
        return checked(citizen(), method, path, token, body, tag, status);
    }
    private Reply o(Fixture f, String method, String path, String token, Object body, String tag, int status) {
        return checked(officer(), method, path, token, body, tag, status);
    }
    private Prepared prepare(Fixture f, String name) {
        Reply created = c(f, "POST", "/applications", f.owner,
                Map.of("procedureCode", "P01", "schemaId", f.schemaId), null, 201);
        String id = created.get("id").asText(), path = "/applications/" + id;
        Reply saved = c(f, "PUT", path + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", name), "files", List.of()), created.etag(), 200);
        Reply uploaded = upload(citizen(), id, f.requiredId, f.owner, f.pdf, "submit-test.pdf", "application/pdf");
        assertEquals(201, uploaded.status(), uploaded.body().toString());
        assertEquals("READY", uploaded.get("state").asText());
        assertEquals(sha(f.pdf), uploaded.get("sha256").asText());
        String file = uploaded.get("fileId").asText();
        Reply linked = c(f, "PUT", path + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", name), "files", List.of(link(f.requiredId, file))),
                saved.etag(), 200);
        return new Prepared(id, file, linked.etag(), name);
    }
    private static Map<String,String> link(String doc, String file) { return Map.of("documentId", doc, "fileId", file); }

    @Test
    void submitValidatesRequiredFilesConditionalAndOptionalDocuments() {
        Fixture f = fixture();
        Reply empty = c(f, "POST", "/applications", f.owner,
                Map.of("procedureCode", "P01", "schemaId", f.schemaId), null, 201);
        String path = "/applications/" + empty.get("id").asText();
        c(f, "POST", path + "/submit", f.owner, null, empty.etag(), 422);
        Reply named = c(f, "PUT", path + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", "Thiếu giấy tờ"), "files", List.of()), empty.etag(), 200);
        assertEquals("MISSING_DOCUMENT", c(f, "POST", path + "/submit", f.owner,
                null, named.etag(), 422).code());
        assertEquals("0", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" +
                empty.get("id").asText() + "'"));
        assertEquals(0, o(f, "GET", "/applications?queue=waiting", f.manager, null, null, 200).get("items").size());
        o(f, "GET", path, f.manager, null, null, 404);

        Prepared conditional = prepare(f, "Công ty điều kiện");
        Reply missing = c(f, "POST", conditional.path() + "/submit", f.owner, null, conditional.etag, 422);
        assertEquals("MISSING_DOCUMENT", missing.code());
        assertTrue(missing.get("message").asText().contains(f.conditionalId));
        assertEquals("0", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + conditional.id + "'"));
        Reply extra = upload(citizen(), conditional.id, f.conditionalId, f.owner,
                f.pdf, "conditional.pdf", "application/pdf");
        assertEquals(201, extra.status());
        Reply linked = c(f, "PUT", conditional.path() + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", "Công ty điều kiện"),
                        "files", List.of(link(f.requiredId, conditional.fileId),
                                link(f.conditionalId, extra.get("fileId").asText()))), conditional.etag, 200);
        Reply submitted = c(f, "POST", conditional.path() + "/submit", f.owner, null, linked.etag(), 200);
        assertEquals("2", scalar("SELECT count(*) FROM attachments WHERE submission_id='" +
                submitted.get("submissionId").asText() + "'"));

        JsonNode optionalSchema = publish("P02", Map.of("display", "form", "components", List.of(Map.of(
                "type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp",
                "validate", Map.of("required", true)))),
                List.of(doc(typeId(), "OPTIONAL", 0, 1, List.of("application/pdf"))));
        String optionalId = checked(citizen(), "GET", "/procedures/P02", f.owner,
                null, null, 200).get("documents").get(0).path("id").asText();
        assertEquals(0, checked(citizen(), "GET", "/procedures/P02", f.owner,
                null, null, 200).get("documents").get(0).path("minFiles").asInt());
        for (boolean attach : List.of(false, true)) {
            Reply draft = c(f, "POST", "/applications", f.owner,
                    Map.of("procedureCode", "P02", "schemaId", optionalSchema.path("id").asText()), null, 201);
            String optionalApp = draft.get("id").asText();
            List<Map<String,String>> files = List.of();
            if (attach) {
                Reply file = upload(citizen(), optionalApp, optionalId, f.owner, f.pdf, "optional.pdf", "application/pdf");
                assertEquals(201, file.status());
                files = List.of(link(optionalId, file.get("fileId").asText()));
            }
            Reply saved = c(f, "PUT", "/applications/" + optionalApp + "/draft", f.owner,
                    Map.of("data", Map.of("enterpriseName", "Công ty optional"), "files", files), draft.etag(), 200);
            Reply result = c(f, "POST", "/applications/" + optionalApp + "/submit", f.owner,
                    null, saved.etag(), 200);
            assertEquals(attach ? "1" : "0", scalar("SELECT count(*) FROM attachments WHERE submission_id='" +
                    result.get("submissionId").asText() + "'"));
        }
    }

    @Test
    void submitSnapshotDownloadAuthorizationAndVersionConflict() {
        Fixture f = fixture(); Prepared p = prepare(f, "Công ty nộp thử");
        c(f, "POST", p.path() + "/submit", null, null, p.etag, 401);
        c(f, "POST", p.path() + "/submit", f.manager, null, p.etag, 401);
        c(f, "POST", p.path() + "/submit", f.other, null, p.etag, 404);
        c(f, "POST", p.path() + "/submit", f.owner, null, null, 428);
        c(f, "POST", p.path() + "/submit", f.owner, Map.of(), p.etag, 400);
        c(f, "POST", p.path() + "/submit", f.owner, null, "\"0\"", 412);
        Reply submitted = c(f, "POST", p.path() + "/submit", f.owner, null, p.etag, 200);
        String submissionId = submitted.get("submissionId").asText();
        assertEquals("SUBMITTED", submitted.get("status").asText());
        assertEquals(1, submitted.get("round").asInt());
        assertEquals(Integer.parseInt(p.etag.substring(1, p.etag.length() - 1)) + 1,
                submitted.get("version").asInt());
        assertEquals(tag(submitted.body()), submitted.etag());
        Reply waiting = o(f, "GET", p.path(), f.manager, null, null, 200);
        assertEquals(submitted.etag(), waiting.etag());
        assertEquals("SUBMITTED", waiting.get("application").path("status").asText());
        assertEquals(f.schemaId, waiting.get("schemaId").asText());
        assertTrue(waiting.get("submission").isNull()); assertTrue(waiting.get("schemaJson").isNull());
        assertEquals(0, waiting.get("files").size());
        o(f, "GET", p.path() + "/submissions/1/files/" + p.fileId + "/content", f.manager, null, null, 404);
        assertEquals(p.name, scalar("SELECT data->>'enterpriseName' FROM application_submissions WHERE id='" + submissionId + "'"));
        assertEquals(p.fileId, scalar("SELECT file_id FROM attachments WHERE submission_id='" + submissionId + "'"));
        assertEquals("0", scalar("SELECT count(*) FROM draft_attachments WHERE app_id='" + p.id + "'"));
        assertEquals("SUBMITTED:" + submitted.get("version").asText() + ":true",
                scalar("SELECT status::text||':'||version||':'||(draft_data IS NULL) FROM applications WHERE id='" + p.id + "'"));
        assertEquals("SUBMIT:DRAFT:SUBMITTED:" + submitted.get("version").asText(),
                scalar("SELECT action||':'||from_status||':'||to_status||':'||app_version " +
                        "FROM application_status_history WHERE submission_id='" + submissionId + "'"));
        Reply detail = c(f, "GET", p.path(), f.owner, null, null, 200);
        assertEquals(submitted.etag(), detail.etag());
        assertEquals("SUBMITTED", detail.get("status").asText());
        assertEquals(1, detail.get("latestRound").asInt());
        assertEquals(json("{\"enterpriseName\":\"Công ty nộp thử\"}"), detail.get("data"));
        assertEquals(0, detail.get("allowedActions").size());
        assertEquals(p.fileId, detail.get("files").get(0).path("fileId").asText());
        assertEquals(f.requiredId, detail.get("files").get(0).path("documentId").asText());
        Reply download = c(f, "GET", p.path() + "/files/" + p.fileId + "/content", f.owner,
                null, null, 200);
        assertArrayEquals(f.pdf, download.bytes()); assertEquals(sha(f.pdf), sha(download.bytes()));
        c(f, "PUT", p.path() + "/draft", f.owner,
                Map.of("data", Map.of("enterpriseName", "Không được ghi"), "files", List.of()), submitted.etag(), 409);
        c(f, "POST", p.path() + "/submit", f.owner, null, p.etag, 412);
        c(f, "POST", p.path() + "/submit", f.owner, null, submitted.etag(), 409);
        assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + p.id + "'"));
    }

    @Test
    void officerQueueReadReceiveReviewScopeAndConcurrentAssignment() {
        Fixture f = fixture(); Prepared first = prepare(f, "Công ty nộp thử");
        Reply submitted = c(f, "POST", first.path() + "/submit", f.owner, null, first.etag, 200);
        Prepared second = prepare(f, "Công ty nộp tiếp");
        Reply submittedSecond = c(f, "POST", second.path() + "/submit", f.owner, null, second.etag, 200);
        String waiting = "/applications?queue=waiting&status=SUBMITTED&procedureCode=P01&enterpriseName=" +
                URLEncoder.encode("Công ty", StandardCharsets.UTF_8) + "&limit=1";
        Reply page = o(f, "GET", waiting, f.manager, null, null, 200);
        assertEquals(1, page.get("items").size()); assertTrue(page.get("nextCursor").isTextual());
        Reply next = o(f, "GET", waiting + "&cursor=" + page.get("nextCursor").asText(), f.manager, null, null, 200);
        assertEquals(1, next.get("items").size());
        assertNotEquals(page.get("items").get(0).path("id"), next.get("items").get(0).path("id"));
        String code = c(f, "GET", first.path(), f.owner, null, null, 200).get("code").asText();
        assertEquals(first.id, o(f, "GET", "/applications?queue=waiting&code=" + code,
                f.manager, null, null, 200).get("items").get(0).path("id").asText());
        assertEquals(0, o(f, "GET", "/applications?queue=mine", f.manager, null, null, 200).get("items").size());
        o(f, "GET", "/applications?queue=waiting&status=DRAFT", f.manager, null, null, 400);
        o(f, "GET", "/applications?queue=waiting&cursor=bad", f.manager, null, null, 400);
        assertEquals("INVALID_PAGE", o(f, "GET", "/applications?queue=waiting&limit=bad", f.manager,
                null, null, 400).code());
        assertEquals("INVALID_ID", o(f, "GET", "/applications/not-a-uuid", f.manager, null, null, 400).code());
        o(f, "GET", "/applications/" + UUID.randomUUID(), f.manager, null, null, 404);
        String draftId = c(f, "POST", "/applications", f.owner,
                Map.of("procedureCode", "P01", "schemaId", f.schemaId), null, 201).get("id").asText();
        o(f, "POST", "/applications/" + draftId + "/receive", f.manager, null, "\"0\"", 404);

        o(f, "POST", first.path() + "/receive", null, null, submitted.etag(), 401);
        o(f, "POST", first.path() + "/receive", f.owner, null, submitted.etag(), 401);
        o(f, "POST", first.path() + "/receive", citizenWithOfficerIssuer(), null, submitted.etag(), 403);
        assertEquals("IF_MATCH_REQUIRED", o(f, "POST", first.path() + "/receive", f.manager, null, null, 428).code());
        assertEquals("INVALID_ETAG", o(f, "POST", first.path() + "/receive", f.manager, null, "wrong", 400).code());
        assertEquals("INVALID_BODY", o(f, "POST", first.path() + "/receive", f.manager,
                Map.of(), submitted.etag(), 400).code());
        assertEquals("STALE_VERSION", o(f, "POST", first.path() + "/receive", f.manager,
                null, "\"0\"", 412).code());
        o(f, "POST", "/applications/not-a-uuid/receive", f.manager, null, submitted.etag(), 400);
        o(f, "POST", "/applications/" + UUID.randomUUID() + "/receive", f.manager, null, submitted.etag(), 404);
        Reply received = o(f, "POST", first.path() + "/receive", f.manager, null, submitted.etag(), 200);
        assertEquals("RECEIVED", received.get("status").asText());
        assertEquals(submitted.get("version").asInt() + 1, received.get("version").asInt());
        assertEquals(tag(received.body()), received.etag());
        assertEquals(scalar("SELECT id FROM users WHERE login='canbo01'"),
                scalar("SELECT officer_id FROM applications WHERE id='" + first.id + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + first.id +
                "' AND action='RECEIVE' AND submission_id='" + submitted.get("submissionId").asText() + "'"));
        o(f, "POST", first.path() + "/receive", f.manager, null, submitted.etag(), 412);
        o(f, "POST", first.path() + "/receive", f.manager, null, received.etag(), 409);
        o(f, "POST", first.path() + "/receive", f.secondOfficer, null, received.etag(), 404);
        Reply assigned = o(f, "GET", first.path(), f.manager, null, null, 200);
        assertEquals("RECEIVED", assigned.get("application").path("status").asText());
        assertEquals(received.etag(), assigned.etag());
        assertEquals(1, assigned.get("submission").path("round").asInt());
        assertEquals(submitted.get("submissionId"), assigned.get("submission").path("id"));
        assertEquals(json("{\"enterpriseName\":\"Công ty nộp thử\"}"), assigned.get("submission").path("data"));
        assertEquals(2, assigned.get("documents").size());
        assertEquals(json(scalar("SELECT schema_json FROM form_schemas WHERE id='" + f.schemaId + "'")),
                assigned.get("schemaJson"));
        assertEquals(first.fileId, assigned.get("files").get(0).path("fileId").asText());
        assertEquals("t", scalar("SELECT draft_data IS NULL FROM applications WHERE id='" + first.id + "'"));
        assertEquals(first.id, o(f, "GET", "/applications?queue=mine", f.manager, null, null, 200)
                .get("items").get(0).path("id").asText());
        assertFalse(o(f, "GET", waiting, f.manager, null, null, 200).get("items").findValuesAsText("id").contains(first.id));
        o(f, "GET", first.path(), f.secondOfficer, null, null, 404);
        String content = first.path() + "/submissions/1/files/" + first.fileId + "/content";
        assertArrayEquals(f.pdf, o(f, "GET", content, f.manager, null, null, 200).bytes());
        o(f, "GET", content, f.secondOfficer, null, null, 404);
        o(f, "GET", content, null, null, null, 401);
        o(f, "GET", first.path() + "/submissions/2/files/" + first.fileId + "/content", f.manager, null, null, 404);
        assertEquals("INVALID_ROUND", o(f, "GET", first.path() + "/submissions/bad/files/" +
                first.fileId + "/content", f.manager, null, null, 400).code());
        o(f, "GET", first.path() + "/submissions/1/files/" + UUID.randomUUID() + "/content", f.manager, null, null, 404);

        o(f, "POST", first.path() + "/review", null, null, received.etag(), 401);
        o(f, "POST", first.path() + "/review", citizenWithOfficerIssuer(), null, received.etag(), 403);
        o(f, "POST", first.path() + "/review", f.secondOfficer, null, received.etag(), 404);
        o(f, "POST", first.path() + "/review", f.manager, null, null, 428);
        o(f, "POST", first.path() + "/review", f.manager, null, "bad", 400);
        o(f, "POST", first.path() + "/review", f.manager, null, submitted.etag(), 412);
        Reply reviewed = o(f, "POST", first.path() + "/review", f.manager, null, received.etag(), 200);
        assertEquals("UNDER_REVIEW", reviewed.get("status").asText());
        assertEquals(received.get("version").asInt() + 1, reviewed.get("version").asInt());
        o(f, "POST", first.path() + "/review", f.manager, null, reviewed.etag(), 409);
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + first.id +
                "' AND action='REVIEW' AND submission_id='" + submitted.get("submissionId").asText() + "'"));

        Reply raceDetail = o(f, "GET", second.path(), f.manager, null, null, 200);
        var one = CompletableFuture.supplyAsync(() -> request(officer(), "POST", second.path() + "/receive",
                f.manager, null, raceDetail.etag()));
        var two = CompletableFuture.supplyAsync(() -> request(officer(), "POST", second.path() + "/receive",
                f.secondOfficer, null, raceDetail.etag()));
        List<Integer> statuses = new ArrayList<>(List.of(one.join().status(), two.join().status()));
        statuses.sort(Integer::compareTo); assertEquals(List.of(200, 404), statuses);
        String winner = one.join().status() == 200 ? "canbo01" : "canbo02";
        assertEquals(scalar("SELECT id FROM users WHERE login='" + winner + "'"),
                scalar("SELECT officer_id FROM applications WHERE id='" + second.id + "'"));
        assertEquals(submittedSecond.get("version").asInt() + 1,
                Integer.parseInt(scalar("SELECT version FROM applications WHERE id='" + second.id + "'")));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + second.id +
                "' AND action='RECEIVE'"));
    }

    @Test
    void concurrentReviewWithSameVersionWritesOneTransition() {
        Fixture f = fixture();
        Prepared prepared = prepare(f, "Công ty xét duyệt đồng thời");
        Reply submitted = c(f, "POST", prepared.path() + "/submit", f.owner, null, prepared.etag, 200);
        Reply received = o(f, "POST", prepared.path() + "/receive", f.manager, null, submitted.etag(), 200);

        var first = CompletableFuture.supplyAsync(() -> request(officer(), "POST", prepared.path() + "/review",
                f.manager, null, received.etag()));
        var second = CompletableFuture.supplyAsync(() -> request(officer(), "POST", prepared.path() + "/review",
                f.manager, null, received.etag()));
        List<Integer> statuses = new ArrayList<>(List.of(first.join().status(), second.join().status()));
        statuses.sort(Integer::compareTo);
        assertEquals(List.of(200, 412), statuses);
        assertEquals("UNDER_REVIEW", scalar("SELECT status::text FROM applications WHERE id='" + prepared.id + "'"));
        assertEquals(Integer.toString(received.get("version").asInt() + 1),
                scalar("SELECT version FROM applications WHERE id='" + prepared.id + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + prepared.id +
                "' AND action='REVIEW' AND submission_id='" + submitted.get("submissionId").asText() + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + prepared.id + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM attachments WHERE app_id='" + prepared.id + "'"));
        assertEquals("0", scalar("SELECT count(*) FROM application_results WHERE app_id='" + prepared.id + "'"));
    }

    @Test
    void concurrentSubmitAndHistoryFailuresRollBackAllTables() {
        Fixture f = fixture(); Prepared concurrent = prepare(f, "Công ty cạnh tranh");
        var first = CompletableFuture.supplyAsync(() -> request(citizen(), "POST", concurrent.path() + "/submit",
                f.owner, null, concurrent.etag));
        var second = CompletableFuture.supplyAsync(() -> request(citizen(), "POST", concurrent.path() + "/submit",
                f.owner, null, concurrent.etag));
        List<Integer> statuses = new ArrayList<>(List.of(first.join().status(), second.join().status()));
        statuses.sort(Integer::compareTo); assertEquals(List.of(200, 412), statuses);
        assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + concurrent.id + "'"));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + concurrent.id +
                "' AND action='SUBMIT'"));
        assertEquals("1", scalar("SELECT count(*) FROM attachments WHERE app_id='" + concurrent.id + "'"));
        assertEquals("SUBMITTED:" + (Integer.parseInt(concurrent.etag.replace("\"", "")) + 1),
                scalar("SELECT status::text||':'||version FROM applications WHERE id='" + concurrent.id + "'"));

        Prepared rollback = prepare(f, "Công ty rollback");
        String version = scalar("SELECT version FROM applications WHERE id='" + rollback.id + "'");
        String data = scalar("SELECT draft_data::text FROM applications WHERE id='" + rollback.id + "'");
        String file = scalar("SELECT file_id FROM draft_attachments WHERE app_id='" + rollback.id + "'");
        String history = scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + rollback.id + "'");
        execute("CREATE FUNCTION fail_submit_history_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.app_id='" + rollback.id + "' AND NEW.action='SUBMIT' THEN RAISE EXCEPTION 'submit history failure'; " +
                "END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_submit_history_it BEFORE INSERT ON application_status_history " +
                "FOR EACH ROW EXECUTE FUNCTION fail_submit_history_it()");
        try {
            c(f, "POST", rollback.path() + "/submit", f.owner, null, rollback.etag, 500);
            assertEquals("DRAFT", scalar("SELECT status::text FROM applications WHERE id='" + rollback.id + "'"));
            assertEquals(version, scalar("SELECT version FROM applications WHERE id='" + rollback.id + "'"));
            assertEquals(json(data), json(scalar("SELECT draft_data::text FROM applications WHERE id='" + rollback.id + "'")));
            assertEquals("0", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + rollback.id + "'"));
            assertEquals("0", scalar("SELECT count(*) FROM attachments WHERE app_id='" + rollback.id + "'"));
            assertEquals(file, scalar("SELECT file_id FROM draft_attachments WHERE app_id='" + rollback.id + "'"));
            assertEquals(history, scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + rollback.id + "'"));
        } finally {
            execute("DROP TRIGGER fail_submit_history_it ON application_status_history");
            execute("DROP FUNCTION fail_submit_history_it()");
        }
        c(f, "POST", rollback.path() + "/submit", f.owner, null, rollback.etag, 200);

        Prepared receive = prepare(f, "Công ty rollback tiếp nhận");
        Reply submitted = c(f, "POST", receive.path() + "/submit", f.owner, null, receive.etag, 200);
        String count = scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + receive.id + "'");
        execute("CREATE FUNCTION fail_receive_history_it() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.app_id='" + receive.id + "' AND NEW.action='RECEIVE' THEN RAISE EXCEPTION 'receive history failure'; " +
                "END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_receive_history_it BEFORE INSERT ON application_status_history " +
                "FOR EACH ROW EXECUTE FUNCTION fail_receive_history_it()");
        try {
            o(f, "POST", receive.path() + "/receive", f.manager, null, submitted.etag(), 500);
            assertEquals("SUBMITTED:" + submitted.get("version").asText() + ":true",
                    scalar("SELECT status::text||':'||version||':'||(officer_id IS NULL) FROM applications WHERE id='" + receive.id + "'"));
            assertEquals(count, scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + receive.id + "'"));
            assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + receive.id + "'"));
            assertEquals(receive.fileId, scalar("SELECT file_id FROM attachments WHERE app_id='" + receive.id + "'"));
        } finally {
            execute("DROP TRIGGER fail_receive_history_it ON application_status_history");
            execute("DROP FUNCTION fail_receive_history_it()");
        }
        o(f, "POST", receive.path() + "/receive", f.manager, null, submitted.etag(), 200);
    }
}
