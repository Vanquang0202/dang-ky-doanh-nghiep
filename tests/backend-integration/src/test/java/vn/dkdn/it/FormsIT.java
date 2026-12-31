package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FormsIT extends BackendITSupport {
    private static final String LIST = "/procedures/P02/schemas";

    @Test
    void dynamicRulesSaveClonePublishAndRejectBadConfiguration() throws Exception {
        String manager = login(officer(), "canbo01");
        JsonNode schema = JSON.readTree(Files.readString(Path.of("..", "..", "tests", "fixtures", "dynamic-rules.json"))).path("schema");
        Reply created = checked(officer(), "POST", LIST, manager, Map.of(), null, 201);
        String path = "/schemas/" + created.get("id").asText();
        var invalid = schema.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) invalid).put("ruleVersion", 2);
        checked(officer(), "PUT", path, manager,
                Map.of("schemaJson", invalid, "documents", List.of(), "sourceRef", "TEST"), created.etag(), 422);
        var badCondition = schema.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) badCondition.path("validationRules").get(0).path("when"))
                .put("key", "missing");
        checked(officer(), "PUT", path, manager,
                Map.of("schemaJson", badCondition, "documents", List.of(), "sourceRef", "TEST"), created.etag(), 422);
        var badMissingPolicy = schema.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) badMissingPolicy.path("validationRules").get(0).path("when"))
                .put("onMissing", "IGNORE");
        checked(officer(), "PUT", path, manager,
                Map.of("schemaJson", badMissingPolicy, "documents", List.of(), "sourceRef", "TEST"), created.etag(), 422);
        Reply saved = checked(officer(), "PUT", path, manager,
                Map.of("schemaJson", schema, "documents", List.of(), "sourceRef", "TEST"), created.etag(), 200);
        assertEquals(schema, checked(officer(), "GET", path, manager, null, null, 200).get("schemaJson"));
        Reply clone = checked(officer(), "POST", LIST, manager,
                Map.of("cloneFromId", created.get("id").asText()), null, 201);
        assertEquals(schema, clone.get("schemaJson"));
        Reply published = checked(officer(), "POST", "/schemas/" + clone.get("id").asText() + "/publish",
                manager, java.util.Collections.singletonMap("expectedPublishedId", null), clone.etag(), 200);
        assertEquals("PUBLISHED", published.get("state").asText());
        assertEquals(schema, published.get("schemaJson"));
        checked(officer(), "PUT", "/schemas/" + clone.get("id").asText(), manager,
                Map.of("schemaJson", schema, "documents", List.of(), "sourceRef", "TEST"), published.etag(), 409);
        assertEquals(schema, saved.get("schemaJson"));
    }

    @Test
    void migratedDocumentTypesRemainAvailableToOfficerApi() {
        String manager = login(officer(), "canbo01");
        JsonNode types = checked(officer(), "GET", "/document-types", manager, null, null, 200).get("items");
        List<String> codes = types.findValuesAsText("code");
        List<String> expected = List.of("APPLICATION_FORM", "CHARTER", "MEMBER_LIST",
                "FOUNDING_SHAREHOLDER_LIST", "FOREIGN_INVESTOR_LIST", "BENEFICIAL_OWNER_LIST",
                "INDIVIDUAL_LEGAL_DOC", "ORGANIZATION_LEGAL_DOC", "REPRESENTATIVE_APPOINTMENT",
                "INVESTMENT_CERTIFICATE", "OWNER_DECISION", "FILING_AUTHORIZATION");
        assertTrue(codes.containsAll(expected));
        assertEquals(expected.size(), codes.stream().filter(expected::contains).count());
        assertTrue(codes.containsAll(List.of("DEMO_A", "DEMO_B", "DOC_TEST")));
        assertEquals("1", scalar("SELECT count(*) FROM flyway_schema_history WHERE version='7' AND success"));
        assertEquals("t", scalar("SELECT has_table_privilege('officer_api','document_types','SELECT')"));
        assertEquals("f", scalar("SELECT has_table_privilege('officer_api','document_types','INSERT')"));
        assertEquals("f", scalar("SELECT has_table_privilege('officer_api','document_types','UPDATE')"));
        assertEquals("f", scalar("SELECT has_table_privilege('officer_api','document_types','DELETE')"));
    }

    @Test
    void catalogAndAllManagementRoutesRequireFormManager() {
        String manager = login(officer(), "canbo01"), regular = login(officer(), "canbo02");
        var procedures = checked(officer(), "GET", "/procedures", manager, null, null, 200).get("items");
        assertEquals(List.of("P01", "P02", "P03", "P04", "P05"), procedures.findValuesAsText("code"));
        checked(officer(), "GET", "/document-types", manager, null, null, 200);
        JsonNode draft = checked(officer(), "POST", LIST, manager, Map.of(), null, 201).body();
        assertEquals("DRAFT", draft.path("state").asText());
        String path = "/schemas/" + draft.path("id").asText();
        for (String route : List.of("/procedures", "/document-types", LIST, path))
            assertEquals("FORBIDDEN", checked(officer(), "GET", route, regular, null, null, 403).code());
        checked(officer(), "POST", LIST, regular, Map.of(), null, 403);
        checked(officer(), "PUT", path, regular, Map.of(), "\"0\"", 403);
    }

    @Test
    void draftValidationPersistenceClonePaginationAndDatabaseState() {
        String manager = login(officer(), "canbo01");
        JsonNode draft = checked(officer(), "POST", LIST, manager, Map.of(), null, 201).body();
        String path = "/schemas/" + draft.path("id").asText();
        Map<String,Object> field = Map.of("type", "textfield", "key", "demoName", "input", true,
                "label", "Tên thử nghiệm", "validate", Map.of("required", true));
        Map<String,Object> doc = doc(typeId(), "CONDITIONAL", 1, 2, List.of("application/pdf"));
        doc.put("conditionJson", Map.of("op", "AND", "rules", List.of(Map.of("key", "demoName", "op", "EQ", "value", "A"))));
        Object grid = Map.of("type", "datagrid", "key", "rows", "label", "Bảng mẫu", "components",
                List.of(Map.of("type", "number", "key", "demoNumber", "label", "Số", "validate", Map.of("min", 0))));
        Object select = Map.of("type", "select", "key", "pick", "label", "Chọn", "dataSrc", "values",
                "data", Map.of("values", List.of(Map.of("value", "a", "label", "A"))));
        Map<String,Object> body = Map.of("schemaJson", Map.of("display", "form", "components", List.of(field, grid, select)),
                "documents", List.of(doc), "sourceRef", "TEST");
        checked(officer(), "PUT", path, manager, body, null, 428);
        checked(officer(), "PUT", path, manager, "{", "\"0\"", 400);
        JsonNode saved = checked(officer(), "PUT", path, manager, body, "\"0\"", 200).body();
        assertEquals(1, saved.path("version").asInt());
        checked(officer(), "PUT", path, manager, body, "\"0\"", 412);

        List<Object> invalidComponents = List.of(List.of(field, field),
                List.of(with(field, "type", "button")), List.of(with(field, "key", "constructor")),
                List.of(with(field, "validate", Map.of("custom", "true"))),
                List.of(with(field, "label", "<b>test</b>")),
                List.of(with(field, "type", "select", "dataSrc", "url")),
                List.of(with(field, "validate", Map.of("minLength", 8, "maxLength", 2))));
        for (Object components : invalidComponents)
            checked(officer(), "PUT", path, manager, with(body, "schemaJson", Map.of("components", components)),
                    "\"1\"", 422);
        for (Object badDoc : List.of(List.of(doc, doc), List.of(with(doc, "maxFiles", 0)),
                List.of(with(doc, "conditionJson", null)), List.of(with(doc, "allowedFormats", List.of("pdf"))),
                List.of(with(doc, "conditionJson", Map.of("op", "EQ", "key", "unknown", "value", "A")))))
            checked(officer(), "PUT", path, manager, with(body, "documents", badDoc), "\"1\"", 422);

        assertEquals(saved, checked(officer(), "GET", path, manager, null, null, 200).body());
        assertEquals(JSON.valueToTree(body.get("schemaJson")), saved.path("schemaJson"));
        assertEquals(JSON.valueToTree(body.get("documents")), saved.path("documents"));
        JsonNode clone = checked(officer(), "POST", LIST, manager,
                Map.of("cloneFromId", draft.path("id").asText()), null, 201).body();
        assertEquals(saved.path("documents"), clone.path("documents"));
        checked(officer(), "POST", "/procedures/P03/schemas", manager,
                Map.of("cloneFromId", draft.path("id").asText()), null, 422);
        JsonNode firstPage = checked(officer(), "GET", LIST + "?limit=1", manager, null, null, 200).body();
        assertEquals(clone.path("id"), firstPage.path("items").get(0).path("id"));
        assertEquals(draft.path("id"), checked(officer(), "GET", LIST + "?cursor=" +
                firstPage.path("nextCursor").asText(), manager, null, null, 200).get("items").get(0).path("id"));
        assertEquals("1", scalar("SELECT count(*) FROM procedure_documents WHERE schema_id='" + clone.path("id").asText() + "'"));
        assertEquals("DRAFT|0", scalar("SELECT state||'|'||version FROM form_schemas WHERE id='" +
                clone.path("id").asText() + "'"));
        assertEquals("DRAFT|1", scalar("SELECT state||'|'||version FROM form_schemas WHERE id='" +
                draft.path("id").asText() + "'"));
        assertEquals("demoName", scalar("SELECT schema_json->'components'->0->>'key' FROM form_schemas WHERE id='" +
                clone.path("id").asText() + "'"));
    }

    @Test
    void simultaneousDraftUpdatesHaveOneWinnerAndNoChangeToSource() {
        String manager = login(officer(), "canbo01");
        JsonNode draft = checked(officer(), "POST", LIST, manager, Map.of(), null, 201).body();
        Map<String,Object> field = Map.of("type", "textfield", "key", "demoName", "label", "Tên thử nghiệm");
        Map<String,Object> sourceBody = Map.of("schemaJson", Map.of("components", List.of(field)),
                "documents", List.of(), "sourceRef", "TEST");
        JsonNode source = checked(officer(), "PUT", "/schemas/" + draft.path("id").asText(), manager,
                sourceBody, "\"0\"", 200).body();
        JsonNode clone = checked(officer(), "POST", LIST, manager,
                Map.of("cloneFromId", draft.path("id").asText()), null, 201).body();
        String path = "/schemas/" + clone.path("id").asText();
        var first = with(sourceBody, "schemaJson", Map.of("components", List.of(with(field, "label", "Bản A"))));
        var second = with(sourceBody, "schemaJson", Map.of("components", List.of(with(field, "label", "Bản B"))));
        var a = CompletableFuture.supplyAsync(() -> request(officer(), "PUT", path, manager, first, "\"0\""));
        var b = CompletableFuture.supplyAsync(() -> request(officer(), "PUT", path, manager, second, "\"0\""));
        Reply aResult = a.join(), bResult = b.join();
        List<Integer> statuses = new ArrayList<>(List.of(aResult.status(), bResult.status()));
        statuses.sort(Integer::compareTo);
        assertEquals(List.of(200, 412), statuses);
        JsonNode current = checked(officer(), "GET", path, manager, null, null, 200).body();
        assertEquals(1, current.path("version").asInt());
        assertEquals((aResult.status() == 200 ? aResult : bResult).body().path("schemaJson"), current.path("schemaJson"));
        assertEquals(source, checked(officer(), "GET", "/schemas/" + draft.path("id").asText(), manager,
                null, null, 200).body());
    }

    private static Map<String,Object> with(Map<String,Object> source, Object... pairs) {
        Map<String,Object> copy = new LinkedHashMap<>(source);
        for (int i = 0; i < pairs.length; i += 2) copy.put((String) pairs[i], pairs[i + 1]);
        return copy;
    }
}
