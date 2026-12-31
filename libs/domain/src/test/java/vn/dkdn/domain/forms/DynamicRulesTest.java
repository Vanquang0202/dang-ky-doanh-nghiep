package vn.dkdn.domain.forms;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class DynamicRulesTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void sharedFixture() throws Exception {
        Path fixture = Path.of("..", "..", "tests", "fixtures", "dynamic-rules.json");
        var root = json.readTree(Files.readString(fixture));
        DynamicRules.validateSchema(root.path("schema"));
        DynamicRules.validateCondition(root.path("documentCondition"), root.path("schema"));
        for (var test : root.path("cases")) {
            List<String> actual = new ArrayList<>();
            DynamicRules.validateSubmission(root.path("schema"), test.path("data"))
                    .forEach(issue -> actual.add(issue.path()));
            List<String> expected = new ArrayList<>();
            test.path("issues").forEach(issue -> expected.add(issue.asText()));
            assertEquals(expected, actual, test.path("name").asText());
            assertEquals(test.path("documentRequired").asBoolean(),
                    DynamicRules.matches(root.path("documentCondition"), test.path("data")),
                    test.path("name").asText());
            if (test.path("name").asText().equals("missing-decision-field")) {
                assertEquals("ownerType", DynamicRules.missingConditionIssue(
                        root.path("documentCondition"), test.path("data")).path());
                assertNull(DynamicRules.missingConditionIssue(root.path("optionalCondition"), test.path("data")));
            }
        }
    }

    @Test void oldSchemaAndInvalidRules() throws Exception {
        var old = json.readTree("{\"components\":[{\"type\":\"textfield\",\"key\":\"name\"}]}");
        assertDoesNotThrow(() -> DynamicRules.validateSchema(old));
        assertTrue(DynamicRules.validateSubmission(old, json.readTree("{}")).isEmpty());
        var future = json.readTree("{\"ruleVersion\":2,\"validationRules\":[]}");
        assertEquals("ruleVersion", DynamicRules.validateSubmission(future, json.readTree("{}")).get(0).path());
        for (String rule : List.of(
                "{\"kind\":\"REQUIRED_WHEN\",\"field\":\"missing\",\"when\":{\"op\":\"EQ\",\"key\":\"ownerType\",\"value\":\"ORG\"}}",
                "{\"kind\":\"COMPARE\",\"left\":\"ownerType\",\"operator\":\"LT\",\"right\":\"capital\"}",
                "{\"kind\":\"SCRIPT\",\"code\":\"alert(1)\"}")) {
            var schema = json.readTree("{\"ruleVersion\":1,\"components\":[{\"type\":\"select\",\"key\":\"ownerType\"},{\"type\":\"number\",\"key\":\"capital\"}]}");
            ((com.fasterxml.jackson.databind.node.ObjectNode) schema).set("validationRules", json.readTree("[" + rule + "]"));
            assertThrows(IllegalArgumentException.class, () -> DynamicRules.validateSchema(schema));
        }
    }
}
