package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CitizenFormIT extends BackendITSupport {
    @Test
    void publishedP01RevisionSixIsRenderedAndValidatedWithoutCreatingApplications() {
        String manager = login(officer(), "canbo01"), citizen = login(citizen(), "dan01");
        Object schema = Map.of("display", "form", "components", List.of(
                Map.of("type", "textfield", "key", "enterpriseName", "label", "Tên", "validate", Map.of("required", true)),
                Map.of("type", "number", "key", "vonDieuLe", "label", "Vốn", "validate", Map.of("min", 0)),
                Map.of("type", "select", "key", "nganhNghe", "label", "Ngành", "dataSrc", "values",
                        "data", Map.of("values", List.of(Map.of("value", "A", "label", "Ngành A"))))));
        JsonNode retired = publish("P01", schema, List.of());
        for (int i = 2; i <= 5; i++)
            checked(officer(), "POST", "/procedures/P01/schemas", manager, Map.of(), null, 201);
        JsonNode draft = checked(officer(), "POST", "/procedures/P01/schemas", manager, Map.of(), null, 201).body();
        JsonNode saved = checked(officer(), "PUT", "/schemas/" + draft.path("id").asText(), manager,
                Map.of("schemaJson", schema, "documents", List.of(), "sourceRef", "TEST"), tag(draft), 200).body();
        JsonNode current = checked(officer(), "POST", "/schemas/" + draft.path("id").asText() + "/publish",
                manager, Map.of("expectedPublishedId", retired.path("id").asText()), tag(saved), 200).body();
        assertEquals(6, current.path("revisionNo").asInt());
        assertPublishedAndValidate("P01", current, citizen,
                Map.of("enterpriseName", "Công ty thử nghiệm", "vonDieuLe", 100, "nganhNghe", "A"),
                List.of(Map.of(), List.of(), Map.of("other", true),
                        Map.of("enterpriseName", "Công ty", "vonDieuLe", "100", "nganhNghe", "A"),
                        Map.of("enterpriseName", "Công ty", "vonDieuLe", 100, "nganhNghe", "INVALID")),
                retired.path("id").asText(), manager);
    }

    @Test
    void publishedP04RevisionTwoKeepsTextValidationAndRejectsOldSchema() {
        String manager = login(officer(), "canbo01"), citizen = login(citizen(), "dan01");
        Object schema = Map.of("display", "form", "components", List.of(Map.of("type", "textfield",
                "key", "demoName", "label", "Tên thử nghiệm", "validate", Map.of("required", true, "maxLength", 80))));
        JsonNode retired = publish("P04", schema, List.of());
        JsonNode draft = checked(officer(), "POST", "/procedures/P04/schemas", manager,
                Map.of("cloneFromId", retired.path("id").asText()), null, 201).body();
        JsonNode current = checked(officer(), "POST", "/schemas/" + draft.path("id").asText() + "/publish",
                manager, Map.of("expectedPublishedId", retired.path("id").asText()), tag(draft), 200).body();
        assertEquals(2, current.path("revisionNo").asInt());
        assertPublishedAndValidate("P04", current, citizen, Map.of("demoName", "Thử nghiệm"),
                List.of(Map.of(), List.of(), Map.of("other", true), Map.of("demoName", 123),
                        Map.of("demoName", "x".repeat(81))), retired.path("id").asText(), manager);
    }

    private void assertPublishedAndValidate(String code, JsonNode current, String token, Object valid,
            List<?> invalids, String retiredId, String officerToken) {
        String countsBefore = counts();
        JsonNode catalog = checked(citizen(), "GET", "/procedures", token, null, null, 200).get("items");
        assertEquals(5, catalog.size());
        JsonNode form = checked(citizen(), "GET", "/procedures/" + code, token, null, null, 200).body();
        String id = current.path("id").asText();
        assertEquals(id, form.path("schemaId").asText());
        assertEquals(current.path("schemaJson"), form.path("schemaJson"));
        assertEquals(json(scalar("SELECT schema_json FROM form_schemas WHERE id='" + id + "'")), form.path("schemaJson"));
        assertEquals(id, scalar("SELECT s.id FROM form_schemas s JOIN procedures p ON p.id=s.procedure_id " +
                "WHERE p.code='" + code + "' AND s.state='PUBLISHED'"));
        assertTrue(checked(citizen(), "POST", "/procedures/" + code + "/validate", token,
                Map.of("schemaId", id, "data", valid), null, 200).get("valid").asBoolean());
        for (Object data : invalids)
            checked(citizen(), "POST", "/procedures/" + code + "/validate", token,
                    Map.of("schemaId", id, "data", data), null, 422);
        JsonNode draft = checked(officer(), "POST", "/procedures/" + code + "/schemas", officerToken,
                Map.of(), null, 201).body();
        for (String stale : List.of(retiredId, draft.path("id").asText()))
            checked(citizen(), "POST", "/procedures/" + code + "/validate", token,
                    Map.of("schemaId", stale, "data", valid), null, 409);
        assertTrue(checked(citizen(), "GET", "/procedures/P02", token, null, null, 200).get("schemaId").isNull());
        checked(citizen(), "GET", "/procedures/UNKNOWN", token, null, null, 404);
        checked(citizen(), "GET", "/procedures", officerToken, null, null, 401);
        checked(officer(), "GET", "/procedures", token, null, null, 401);
        assertEquals(countsBefore, counts());
    }

    private static String counts() {
        return scalar("SELECT (SELECT count(*) FROM applications)||','||(SELECT count(*) FROM application_submissions)||','||" +
                "(SELECT count(*) FROM attachments)||','||(SELECT count(*) FROM draft_attachments)||','||" +
                "(SELECT count(*) FROM application_status_history)||','||(SELECT count(*) FROM application_results)||','||" +
                "(SELECT count(*) FROM stored_files)");
    }
}
