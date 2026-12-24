package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PublishIT extends BackendITSupport {
    private static final String LIST = "/procedures/P03/schemas";

    @Test
    void rejectsEmptyInvalidAndStaleDraftAndProtectsPublishedContents() {
        String manager = login(officer(), "canbo01"), regular = login(officer(), "canbo02");
        assertTrue(checked(officer(), "GET", LIST, manager, null, null, 200).get("published").isNull());
        JsonNode empty = create(manager, null);
        String path = path(empty);
        checked(officer(), "POST", path + "/publish", regular, expected(null), tag(empty), 403);
        checked(officer(), "POST", path + "/publish", manager, Map.of(), tag(empty), 400);
        checked(officer(), "POST", path + "/publish", manager, expected(null), null, 428);
        checked(officer(), "POST", path + "/publish", manager, expected(null), tag(empty), 422);

        Map<String,Object> body = validBody();
        JsonNode saved = checked(officer(), "PUT", path, manager, body, tag(empty), 200).body();
        checked(officer(), "POST", path + "/publish", manager, expected(null), tag(empty), 412);
        JsonNode invalid = create(manager, saved.path("id").asText());
        execute("UPDATE procedure_documents SET allowed_formats=ARRAY['invalid'] WHERE schema_id='" + invalid.path("id").asText() + "'");
        checked(officer(), "POST", path(invalid) + "/publish", manager, expected(null), tag(invalid), 422);
        execute("UPDATE procedure_documents SET allowed_formats=ARRAY['application/pdf'] WHERE schema_id='" + invalid.path("id").asText() + "'");
        execute("UPDATE form_schemas SET schema_json='{\"components\":[{\"type\":\"button\"}]}' WHERE id='" +
                invalid.path("id").asText() + "'");
        checked(officer(), "POST", path(invalid) + "/publish", manager, expected(null), tag(invalid), 422);
        String snapshot = snapshot(saved);
        JsonNode published = checked(officer(), "POST", path + "/publish", manager, expected(null), tag(saved), 200).body();
        assertEquals("PUBLISHED", published.path("state").asText());
        immutable(manager, published, body, snapshot);
    }

    @Test
    void replacementRetiresOldVersionAndRollsBackAfterRetirementFailure() {
        String manager = login(officer(), "canbo01");
        JsonNode first = create(manager, null);
        Map<String,Object> body = validBody();
        first = checked(officer(), "PUT", path(first), manager, body, tag(first), 200).body();
        JsonNode published = checked(officer(), "POST", path(first) + "/publish", manager,
                expected(null), tag(first), 200).body();
        String original = snapshot(published);
        JsonNode clone = create(manager, published.path("id").asText());
        assertEquals(published.path("schemaJson"), clone.path("schemaJson"));
        assertEquals(published.path("documents"), clone.path("documents"));
        Map<String,Object> next = new LinkedHashMap<>(body);
        next.put("schemaJson", Map.of("display", "form", "components",
                List.of(Map.of("type", "textfield", "key", "demoName", "label", "Đã sửa"))));
        Map<String,Object> nextDoc = new LinkedHashMap<>((Map<String,Object>) ((List<?>) body.get("documents")).get(0));
        nextDoc.put("label", "Bản sao"); next.put("documents", List.of(nextDoc));
        JsonNode replacement = checked(officer(), "PUT", path(clone), manager, next, tag(clone), 200).body();
        checked(officer(), "POST", path(replacement) + "/publish", manager, expected(null), tag(replacement), 409);

        String oldId = published.path("id").asText();
        execute("CREATE SEQUENCE publish_fault_seq");
        execute("CREATE FUNCTION fail_publish_it() RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER AS $$ " +
                "BEGIN IF NEW.state='PUBLISHED' AND EXISTS(SELECT FROM form_schemas WHERE id='" + oldId +
                "' AND state='RETIRED') THEN PERFORM nextval('publish_fault_seq'); RETURN NULL; END IF; RETURN NEW; END $$");
        execute("CREATE TRIGGER fail_publish_it BEFORE UPDATE ON form_schemas FOR EACH ROW EXECUTE FUNCTION fail_publish_it()");
        try {
            checked(officer(), "POST", path(replacement) + "/publish", manager,
                    expected(oldId), tag(replacement), 412);
            assertEquals("t", scalar("SELECT is_called FROM publish_fault_seq"));
            assertEquals(published, checked(officer(), "GET", path(published), manager, null, null, 200).body());
            assertEquals(replacement, checked(officer(), "GET", path(replacement), manager, null, null, 200).body());
        } finally {
            execute("DROP TRIGGER fail_publish_it ON form_schemas");
            execute("DROP FUNCTION fail_publish_it()");
            execute("DROP SEQUENCE publish_fault_seq");
        }
        JsonNode current = checked(officer(), "POST", path(replacement) + "/publish", manager,
                expected(oldId), tag(replacement), 200).body();
        assertEquals("PUBLISHED", current.path("state").asText());
        JsonNode retired = checked(officer(), "GET", path(published), manager, null, null, 200).body();
        assertEquals("RETIRED", retired.path("state").asText());
        immutable(manager, retired, body, original);
        assertEquals(snapshot(retired), original);
    }

    @Test
    void concurrentManagersPublishOnlyOneDraft() {
        String firstManager = login(officer(), "canbo01");
        user("manager2", "OFFICER", "FORM_MANAGER");
        String secondManager = login(officer(), "manager2");
        JsonNode initial = create(firstManager, null);
        initial = checked(officer(), "PUT", path(initial), firstManager, validBody(), tag(initial), 200).body();
        JsonNode old = checked(officer(), "POST", path(initial) + "/publish", firstManager,
                expected(null), tag(initial), 200).body();
        String oldId = old.path("id").asText();
        JsonNode a = create(firstManager, oldId), b = create(firstManager, oldId);
        checked(officer(), "POST", path(a) + "/publish", firstManager, expected("00000000-0000-0000-0000-000000000001"),
                tag(a), 409);
        var left = CompletableFuture.supplyAsync(() -> request(officer(), "POST", path(a) + "/publish",
                firstManager, expected(oldId), tag(a)));
        var right = CompletableFuture.supplyAsync(() -> request(officer(), "POST", path(b) + "/publish",
                secondManager, expected(oldId), tag(b)));
        List<Integer> statuses = new ArrayList<>(List.of(left.join().status(), right.join().status()));
        statuses.sort(Integer::compareTo);
        assertEquals(List.of(200, 409), statuses);
        JsonNode page = checked(officer(), "GET", LIST, firstManager, null, null, 200).body();
        String winningId = left.join().status() == 200 ? a.path("id").asText() : b.path("id").asText();
        String losingId = left.join().status() == 200 ? b.path("id").asText() : a.path("id").asText();
        long publishedCount = page.path("items").findValuesAsText("state").stream().filter("PUBLISHED"::equals).count();
        assertEquals(1, publishedCount);
        assertEquals("RETIRED", checked(officer(), "GET", path(old), firstManager, null, null, 200).get("state").asText());
        assertEquals(winningId, page.path("published").path("id").asText());
        assertEquals("DRAFT", checked(officer(), "GET", "/schemas/" + losingId, firstManager,
                null, null, 200).get("state").asText());
    }

    private static String path(JsonNode node) { return "/schemas/" + node.path("id").asText(); }
    private JsonNode create(String token, String source) {
        Object body = source == null ? Map.of() : Map.of("cloneFromId", source);
        return checked(officer(), "POST", LIST, token, body, null, 201).body();
    }
    private static Map<String,Object> expected(String id) {
        Map<String,Object> body = new LinkedHashMap<>(); body.put("expectedPublishedId", id); return body;
    }
    private Map<String,Object> validBody() {
        return Map.of("sourceRef", "TEST", "schemaJson", Map.of("display", "form", "components",
                List.of(Map.of("type", "textfield", "key", "demoName", "label", "Tên thử nghiệm"))),
                "documents", List.of(doc(typeId(), "REQUIRED", 1, 2, List.of("application/pdf"))));
    }
    private static String snapshot(JsonNode node) {
        return scalar("SELECT jsonb_build_array(schema_json,source_ref,(SELECT jsonb_agg(to_jsonb(d) ORDER BY type_id) " +
                "FROM procedure_documents d WHERE d.schema_id=s.id)) FROM form_schemas s WHERE id='" +
                node.path("id").asText() + "'");
    }
    private static void immutable(String manager, JsonNode node, Object body, String snapshot) {
        checked(officer(), "PUT", path(node), manager, body, tag(node), 409);
        for (String sql : List.of("UPDATE form_schemas SET source_ref='changed' WHERE id=",
                "DELETE FROM form_schemas WHERE id=", "UPDATE procedure_documents SET label='changed' WHERE schema_id=",
                "DELETE FROM procedure_documents WHERE schema_id="))
            assertThrows(AssertionError.class, () -> execute(sql + "'" + node.path("id").asText() + "'"));
        assertEquals(snapshot, snapshot(node));
    }
}
