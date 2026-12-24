package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApplicationsIT extends BackendITSupport {
    private record Fixture(String owner, String other, String manager, JsonNode schema, String documentId) {}
    private static final Object SCHEMA = Map.of("display", "form", "components", List.of(
            Map.of("type", "textfield", "key", "enterpriseName", "label", "Tên doanh nghiệp",
                    "validate", Map.of("required", true, "minLength", 3, "maxLength", 100)),
            Map.of("type", "number", "key", "capital", "label", "Vốn", "validate", Map.of("min", 0)),
            Map.of("type", "datagrid", "key", "members", "label", "Thành viên",
                    "validate", Map.of("minLength", 1, "maxLength", 2),
                    "components", List.of(Map.of("type", "textfield", "key", "memberName", "label", "Tên thành viên",
                            "validate", Map.of("required", true))))));

    private Fixture fixture() {
        String a = login(citizen(), "dan01"), b = login(citizen(), "dan02");
        String manager = login(officer(), "canbo01");
        JsonNode schema = publish("P01", SCHEMA, List.of(doc(typeId(), "REQUIRED", 1, 2, List.of("application/pdf"))));
        String docId = scalar("SELECT id FROM procedure_documents WHERE schema_id='" + schema.path("id").asText() + "'");
        return new Fixture(a, b, manager, schema, docId);
    }
    private Reply create(String token, String code, String schemaId, int status) {
        return checked(citizen(), "POST", "/applications", token,
                Map.of("procedureCode", code, "schemaId", schemaId), null, status);
    }
    private Reply save(String token, String id, Object data, Object files, String etag, int status) {
        return checked(citizen(), "PUT", "/applications/" + id + "/draft", token,
                Map.of("data", data, "files", files), etag, status);
    }

    @Test
    void draftCreationPartialSaveOwnershipPaginationAndInputErrors() {
        Fixture f = fixture(); String id = f.schema.path("id").asText();
        create(null, "P01", id, 401);
        create(f.owner, "UNKNOWN", id, 404);
        create(f.owner, "P02", id, 409);
        create(f.owner, "P01", "invalid", 400);
        create(f.owner, "P01", "00000000-0000-0000-0000-000000000001", 409);
        Reply created = create(f.owner, "P01", id, 201);
        String appId = created.get("id").asText(), path = "/applications/" + appId;
        assertEquals("\"0\"", created.etag());
        assertEquals("/api/v1/applications/" + appId, created.header("Location"));
        assertEquals(1, created.get("revisionNo").asInt());
        assertEquals(json("{}"), created.get("data"));
        assertEquals(1, created.get("documents").size());
        assertEquals(f.documentId, created.get("documents").get(0).path("id").asText());
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + appId + "' AND action='CREATE'"));
        assertEquals("0", scalar("SELECT count(*) FROM application_submissions"));
        Reply empty = save(f.owner, appId, Map.of(), List.of(), "\"0\"", 200);
        assertEquals(1, empty.get("version").asInt());
        assertTrue(empty.get("enterpriseName").isNull());
        for (Object data : List.of(Map.of("capital", "10"), Map.of("unknown", true),
                Map.of("members", List.of(Map.of(), Map.of(), Map.of())),
                Map.of("members", List.of(Map.of("memberName", 3)))))
            save(f.owner, appId, data, List.of(), "\"1\"", 422);
        save(f.owner, appId, Map.of(), List.of(Map.of("documentId", id, "fileId", id)), "\"1\"", 422);
        save(f.owner, appId, Map.of(), List.of(), null, 428);
        save(f.owner, appId, Map.of(), List.of(), "\"x\"", 400);
        checked(citizen(), "PUT", path + "/draft", f.owner, "{", "\"1\"", 400);
        save(f.owner, appId, Map.of(), List.of(), "\"0\"", 412);
        Object data = Map.of("enterpriseName", "  Công ty thử nghiệm  ", "capital", 10);
        Reply updated = save(f.owner, appId, data, List.of(), "\"1\"", 200);
        assertEquals(2, updated.get("version").asInt());
        assertEquals("Công ty thử nghiệm", updated.get("enterpriseName").asText());
        assertEquals(JSON.valueToTree(data), checked(citizen(), "GET", path, f.owner, null, null, 200).get("data"));
        assertEquals(0, checked(citizen(), "GET", "/applications", f.other, null, null, 200).get("items").size());
        checked(citizen(), "GET", path, f.other, null, null, 404);
        save(f.other, appId, Map.of(), List.of(), "\"2\"", 404);
        save(f.other, appId, Map.of(), java.util.Collections.singletonList(null), "\"2\"", 404);
        Reply second = create(f.owner, "P01", id, 201);
        JsonNode page = checked(citizen(), "GET", "/applications?status=DRAFT&limit=1", f.owner,
                null, null, 200).body();
        assertEquals(1, page.path("items").size()); assertTrue(page.path("nextCursor").isTextual());
        JsonNode next = checked(citizen(), "GET", "/applications?status=DRAFT&limit=1&cursor=" +
                page.path("nextCursor").asText(), f.owner, null, null, 200).body();
        assertEquals(1, next.path("items").size());
        assertNotEquals(page.path("items").get(0).path("id"), next.path("items").get(0).path("id"));
        checked(citizen(), "GET", "/applications?status=INVALID", f.owner, null, null, 400);
        checked(citizen(), "GET", "/applications?cursor=INVALID", f.owner, null, null, 400);
        String invalidTime = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("invalid-time|" + appId).getBytes(StandardCharsets.UTF_8));
        assertEquals("INVALID_CURSOR", checked(citizen(), "GET", "/applications?cursor=" + invalidTime,
                f.owner, null, null, 400).code());
        assertNotEquals(appId, second.get("id").asText());
    }

    @Test
    void concurrentSaveAndHistoryFailureDoNotCorruptDraft() {
        Fixture f = fixture(); String schemaId = f.schema.path("id").asText();
        String appId = create(f.owner, "P01", schemaId, 201).get("id").asText();
        save(f.owner, appId, Map.of("enterpriseName", "Khởi đầu"), List.of(), "\"0\"", 200);
        var one = CompletableFuture.supplyAsync(() -> request(citizen(), "PUT", "/applications/" + appId + "/draft",
                f.owner, Map.of("data", Map.of("enterpriseName", "Bản A"), "files", List.of()), "\"1\""));
        var two = CompletableFuture.supplyAsync(() -> request(citizen(), "PUT", "/applications/" + appId + "/draft",
                f.owner, Map.of("data", Map.of("enterpriseName", "Bản B"), "files", List.of()), "\"1\""));
        Reply a = one.join(), b = two.join();
        List<Integer> statuses = new ArrayList<>(List.of(a.status(), b.status())); statuses.sort(Integer::compareTo);
        assertEquals(List.of(200, 412), statuses);
        JsonNode winner = a.status() == 200 ? a.body() : b.body();
        JsonNode after = checked(citizen(), "GET", "/applications/" + appId, f.owner, null, null, 200).body();
        assertEquals(2, after.path("version").asInt());
        assertEquals(winner.path("data"), after.path("data"));

        String before = scalar("SELECT count(*) FROM applications");
        String histories = scalar("SELECT count(*) FROM application_status_history");
        execute("CREATE FUNCTION fail_create_history_it() RETURNS trigger LANGUAGE plpgsql AS $$ " +
                "BEGIN IF NEW.action='CREATE' THEN RAISE EXCEPTION 'forced history failure'; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_create_history_it BEFORE INSERT ON application_status_history " +
                "FOR EACH ROW EXECUTE FUNCTION fail_create_history_it()");
        try {
            create(f.owner, "P01", schemaId, 500);
            assertEquals(before, scalar("SELECT count(*) FROM applications"));
            assertEquals(histories, scalar("SELECT count(*) FROM application_status_history"));
        } finally {
            execute("DROP TRIGGER fail_create_history_it ON application_status_history");
            execute("DROP FUNCTION fail_create_history_it()");
        }
        assertEquals("0", scalar("SELECT count(*) FROM application_submissions"));
    }

    @Test
    void createPublishRacePinsSchemaAndEnterpriseNameMappingUsesPinnedVersion() {
        Fixture f = fixture(); String old = f.schema.path("id").asText();
        String firstId = create(f.owner, "P01", old, 201).get("id").asText();
        String secondOld = create(f.owner, "P01", old, 201).get("id").asText();
        String docId = f.documentId;
        JsonNode clone = checked(officer(), "POST", "/procedures/P01/schemas", f.manager,
                Map.of("cloneFromId", old), null, 201).body();
        JsonNode legacy = JSON.valueToTree(SCHEMA);
        ((com.fasterxml.jackson.databind.node.ObjectNode) legacy.path("components").get(0)).put("key", "tenDoanhNghiep");
        Map<String,Object> document = doc(typeId(), "REQUIRED", 1, 3, List.of("application/pdf"));
        document.put("label", "Giấy tờ phiên bản 2");
        JsonNode saved = checked(officer(), "PUT", "/schemas/" + clone.path("id").asText(), f.manager,
                Map.of("schemaJson", legacy, "documents", List.of(document), "sourceRef", "TEST"), tag(clone), 200).body();
        var creation = CompletableFuture.supplyAsync(() -> request(citizen(), "POST", "/applications", f.owner,
                Map.of("procedureCode", "P01", "schemaId", old), null));
        var publication = CompletableFuture.supplyAsync(() -> request(officer(), "POST", "/schemas/" +
                clone.path("id").asText() + "/publish", f.manager,
                Map.of("expectedPublishedId", old), tag(saved)));
        Reply created = creation.join(), published = publication.join();
        assertEquals(200, published.status());
        assertTrue(created.status() == 201 || created.status() == 409);
        if (created.status() == 201) assertEquals(old, created.get("schemaId").asText());
        JsonNode pinned = checked(citizen(), "GET", "/applications/" + firstId, f.owner, null, null, 200).body();
        assertEquals(old, pinned.path("schemaId").asText());
        assertEquals(docId, pinned.path("documents").get(0).path("id").asText());
        assertEquals("Giấy tờ test", pinned.path("documents").get(0).path("label").asText());
        assertEquals(2, pinned.path("documents").get(0).path("maxFiles").asInt());
        assertEquals(1, pinned.path("documents").get(0).path("allowedFormats").size());
        assertEquals("application/pdf", pinned.path("documents").get(0).path("allowedFormats").get(0).asText());
        create(f.owner, "P01", old, 409);
        Reply newest = create(f.owner, "P01", clone.path("id").asText(), 201);
        assertEquals(2, newest.get("revisionNo").asInt());
        assertEquals(3, newest.get("documents").get(0).path("maxFiles").asInt());
        assertNotEquals(docId, newest.get("documents").get(0).path("id").asText());
        String newestId = newest.get("id").asText();
        Reply mapped = save(f.owner, newestId, Map.of("tenDoanhNghiep", "  Công ty ABC  "),
                List.of(), "\"0\"", 200);
        assertEquals("Công ty ABC", mapped.get("enterpriseName").asText());
        assertEquals("Công ty ABC", scalar("SELECT enterprise_name FROM applications WHERE id='" + newestId + "'"));
        assertTrue(save(f.owner, newestId, Map.of(), List.of(), "\"1\"", 200).get("enterpriseName").isNull());
        assertEquals("t", scalar("SELECT enterprise_name IS NULL FROM applications WHERE id='" + newestId + "'"));
        assertEquals(old, save(f.owner, secondOld, Map.of("enterpriseName", "Tên bản cũ"), List.of(),
                "\"0\"", 200).get("schemaId").asText());
        execute("UPDATE applications SET status='SUBMITTED',draft_data=NULL WHERE id='" + firstId + "'");
        save(f.owner, firstId, Map.of(), List.of(), "\"1\"", 409);
        assertEquals("0", scalar("SELECT count(*) FROM application_submissions"));
        assertEquals("1", scalar("SELECT count(*) FROM application_status_history WHERE app_id='" + firstId + "'"));
        assertNotEquals(firstId, secondOld);
    }
}
