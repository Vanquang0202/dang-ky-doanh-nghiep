package vn.dkdn.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DynamicRulesIT extends BackendITSupport {
    private static Map<String, Object> field(String type, String key) {
        return Map.of("type", type, "key", key, "label", key, "validate", Map.of("required", false));
    }

    private static Map<String, Object> saveBody(Object schema, List<?> documents) {
        return Map.of("schemaJson", schema, "documents", documents, "sourceRef", "TEST");
    }

    @Test void optionalDecisionFieldCanExplicitlySkipMissingValue() {
        String owner = login(citizen(), "dan01");
        Map<String, Object> condition = Map.of("op", "EQ", "key", "ownerType", "value", "ORG",
                "onMissing", "SKIP");
        Map<String, Object> select = new LinkedHashMap<>(field("select", "ownerType"));
        select.put("dataSrc", "values");
        select.put("data", Map.of("values", List.of(Map.of("label", "Tổ chức", "value", "ORG"))));
        Map<String, Object> schema = Map.of("display", "form", "components", List.of(select,
                field("textfield", "organizationName")), "ruleVersion", 1, "validationRules", List.of(
                Map.of("kind", "REQUIRED_WHEN", "field", "organizationName", "when", condition)));
        Map<String, Object> document = doc(typeId(), "CONDITIONAL", 1, 1, List.of("application/pdf"));
        document.put("conditionJson", condition);
        JsonNode published = publish("P03", schema, List.of(document));
        Reply created = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P03", "schemaId", published.path("id").asText()), null, 201);
        assertEquals("SUBMITTED", checked(citizen(), "POST", "/applications/" + created.get("id").asText()
                + "/submit", owner, null, created.etag(), 200).get("status").asText());
    }

    @Test void conditionalDocumentCannotBeSkippedByOmittingDecisionField() {
        String owner = login(citizen(), "dan01");
        Map<String, Object> select = new LinkedHashMap<>(field("select", "ownerType"));
        select.put("dataSrc", "values");
        select.put("data", Map.of("values", List.of(Map.of("label", "Cá nhân", "value", "PERSON"),
                Map.of("label", "Tổ chức", "value", "ORG"))));
        Map<String, Object> schema = Map.of("display", "form", "components", List.of(select),
                "ruleVersion", 1, "validationRules", List.of());
        Map<String, Object> document = doc(typeId(), "CONDITIONAL", 1, 1, List.of("application/pdf"));
        document.put("conditionJson", Map.of("op", "EQ", "key", "ownerType", "value", "ORG"));
        JsonNode published = publish("P04", schema, List.of(document));
        Reply created = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P04", "schemaId", published.path("id").asText()), null, 201);
        String path = "/applications/" + created.get("id").asText();
        assertEquals("VALIDATION_FAILED", checked(citizen(), "POST", path + "/submit", owner,
                null, created.etag(), 422).code());
        Reply saved = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "PERSON"), "files", List.of()), created.etag(), 200);
        assertEquals("SUBMITTED", checked(citizen(), "POST", path + "/submit", owner,
                null, saved.etag(), 200).get("status").asText());
    }

    @Test void directSubmitAndResubmitEnforceRulesAndDocumentDecision() {
        String owner = login(citizen(), "dan01"), manager = login(officer(), "canbo01");
        Map<String, Object> ownerType = new LinkedHashMap<>(field("select", "ownerType"));
        ownerType.put("dataSrc", "values");
        ownerType.put("data", Map.of("values", List.of(
                Map.of("label", "Cá nhân", "value", "PERSON"), Map.of("label", "Tổ chức", "value", "ORG"))));
        Map<String, Object> schema = Map.of("display", "form", "components", List.of(ownerType,
                field("textfield", "organizationName"), field("number", "amount"), field("number", "limit")),
                "ruleVersion", 1, "validationRules", List.of(
                        Map.of("kind", "REQUIRED_WHEN", "field", "organizationName",
                                "when", Map.of("op", "EQ", "key", "ownerType", "value", "ORG")),
                        Map.of("kind", "COMPARE", "left", "amount", "operator", "LTE", "right", "limit")));
        Map<String, Object> document = doc(typeId(), "CONDITIONAL", 1, 1, List.of("application/pdf"));
        document.put("conditionJson", Map.of("op", "EQ", "key", "ownerType", "value", "ORG"));
        JsonNode published = publish("P01", schema, List.of(document));
        Reply created = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P01", "schemaId", published.path("id").asText()), null, 201);
        String id = created.get("id").asText(), path = "/applications/" + id;
        assertEquals("VALIDATION_FAILED", checked(citizen(), "POST", path + "/submit", owner,
                null, created.etag(), 422).code());
        Reply organization = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "ORG"), "files", List.of()), created.etag(), 200);
        assertEquals("VALIDATION_FAILED", checked(citizen(), "POST", path + "/submit", owner,
                null, organization.etag(), 422).code());
        Reply documentRequired = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "ORG", "organizationName", "A"), "files", List.of()),
                organization.etag(), 200);
        assertEquals("MISSING_DOCUMENT", checked(citizen(), "POST", path + "/submit", owner,
                null, documentRequired.etag(), 422).code());
        Reply invalid = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "PERSON", "amount", 2, "limit", 1), "files", List.of()),
                documentRequired.etag(), 200);
        assertEquals("VALIDATION_FAILED", checked(citizen(), "POST", path + "/submit", owner,
                null, invalid.etag(), 422).code());
        assertEquals("0", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + id + "'"));
        Reply valid = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "PERSON", "amount", 1, "limit", 2), "files", List.of()),
                invalid.etag(), 200);
        Reply submitted = checked(citizen(), "POST", path + "/submit", owner, null, valid.etag(), 200);
        Reply received = checked(officer(), "POST", path + "/receive", manager, null, submitted.etag(), 200);
        Reply reviewed = checked(officer(), "POST", path + "/review", manager, null, received.etag(), 200);
        Reply supplement = checked(officer(), "POST", path + "/supplement", manager,
                Map.of("reason", "Kiểm tra lại số"), reviewed.etag(), 200);
        Reply badRound = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "PERSON", "amount", 3, "limit", 2), "files", List.of()),
                supplement.etag(), 200);
        assertEquals("VALIDATION_FAILED", checked(citizen(), "POST", path + "/resubmit", owner,
                null, badRound.etag(), 422).code());
        assertEquals("1", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + id + "'"));
        Reply goodRound = checked(citizen(), "PUT", path + "/draft", owner,
                Map.of("data", Map.of("ownerType", "PERSON", "amount", 2, "limit", 3), "files", List.of()),
                badRound.etag(), 200);
        assertEquals("RESUBMITTED", checked(citizen(), "POST", path + "/resubmit", owner,
                null, goodRound.etag(), 200).get("status").asText());
        assertEquals("2", scalar("SELECT count(*) FROM application_submissions WHERE app_id='" + id + "'"));
    }

    @Test void oldPinnedSchemaKeepsOldValidationAfterNewPublish() throws Exception {
        String owner = login(citizen(), "dan01"), manager = login(officer(), "canbo01");
        JsonNode old = publish("P02", Map.of("display", "form", "components",
                List.of(field("textfield", "enterpriseName"))), List.of());
        Reply created = checked(citizen(), "POST", "/applications", owner,
                Map.of("procedureCode", "P02", "schemaId", old.path("id").asText()), null, 201);
        JsonNode newSchema = JSON.readTree(Files.readString(Path.of("..", "..", "tests", "fixtures", "dynamic-rules.json")))
                .path("schema");
        Reply draft = checked(officer(), "POST", "/procedures/P02/schemas", manager, Map.of(), null, 201);
        Reply saved = checked(officer(), "PUT", "/schemas/" + draft.get("id").asText(), manager,
                saveBody(newSchema, List.of()), draft.etag(), 200);
        Reply current = checked(officer(), "POST", "/schemas/" + draft.get("id").asText() + "/publish",
                manager, Map.of("expectedPublishedId", old.path("id").asText()), saved.etag(), 200);
        assertEquals("PUBLISHED", current.get("state").asText());
        assertEquals("SUBMITTED", checked(citizen(), "POST", "/applications/" + created.get("id").asText() + "/submit",
                owner, null, created.etag(), 200).get("status").asText());
        assertEquals(old.path("id").asText(), checked(citizen(), "GET", "/applications/" + created.get("id").asText(),
                owner, null, null, 200).get("schemaId").asText());
    }
}
