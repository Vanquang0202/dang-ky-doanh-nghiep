package vn.dkdn.citizen.forms;
import com.fasterxml.jackson.databind.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class InputValidatorTest {
    private final ObjectMapper json=new ObjectMapper();
    @Test void dynamicRulesUseSharedFixtureAndDraftStaysIncomplete() throws Exception {
        var fixture=json.readTree(Files.readString(Path.of("..", "..", "tests", "fixtures", "dynamic-rules.json")));
        var schema=fixture.path("schema");
        for (var test:fixture.path("cases")) {
            var data=test.path("data");
            var expected=new ArrayList<String>();
            test.path("issues").forEach(issue->expected.add(issue.asText()));
            var actual=new ArrayList<String>();
            InputValidator.validate(schema,data).forEach(issue->{
                if (issue.message().startsWith("Cần nhập trường này theo")
                        || issue.message().startsWith("Cần nhập trường quyết định điều kiện")
                        || issue.message().startsWith("Số so sánh phải")
                        || issue.message().startsWith("Giá trị không thỏa quy tắc so sánh"))
                    actual.add(issue.path());
            });
            assertEquals(expected,actual,test.path("name").asText());
        }
        assertTrue(InputValidator.validateDraft(schema,json.readTree("{\"ownerType\":\"ORG\"}")).isEmpty());
    }
    @Test void gridAndNestedLimits() throws Exception {
        var schema=json.readTree("""
        {"components":[{"type":"datagrid","key":"rows","validate":{"minLength":1,"maxLength":1},
        "components":[{"type":"number","key":"n","validate":{"min":1,"max":4,"required":true}},
        {"type":"textfield","key":"t","validate":{"minLength":2,"maxLength":3}}]}]}
        """);
        for(String invalid:new String[]{"{}","[]","{\"rows\":[]}","{\"rows\":[{},{}]}","{\"rows\":[{\"n\":0}]}",
            "{\"rows\":[{\"n\":5}]}","{\"rows\":[{\"n\":\"2\"}]}","{\"extra\":1}","{\"rows\":[{\"n\":2,\"t\":\"a\"}]}"})
            assertFalse(InputValidator.validate(schema,json.readTree(invalid)).isEmpty(),invalid);
        assertTrue(InputValidator.validate(schema,json.readTree("{\"rows\":[{\"n\":2,\"t\":\"ok\"}]}")).isEmpty());
    }
    @Test void nestedConditions() throws Exception {
        var rule=json.readTree("""
        {"op":"AND","rules":[{"op":"EQ","key":"n","value":1},{"op":"OR","rules":[{"op":"NE","key":"t","value":"B"}]}]}
        """);
        assertTrue(InputValidator.matches(rule,json.readTree("{\"n\":1.0,\"t\":\"A\"}")));
        assertFalse(InputValidator.matches(rule,json.readTree("{\"n\":1}")));
    }

    @Test void incompleteDraftStillChecksProvidedValues() throws Exception {
        var schema=json.readTree("""
        {"components":[{"type":"textfield","key":"enterpriseName","label":"Tên", "validate":{"required":true,"minLength":4,"maxLength":12}},
          {"type":"datagrid","key":"members","validate":{"minLength":1,"maxLength":2},"components":[
            {"type":"number","key":"share","label":"Vốn","validate":{"required":true,"min":0}}]}]}
        """);
        for (String valid : new String[]{"{}", "{\"enterpriseName\":\"\"}",
                "{\"enterpriseName\":\"A\"}", "{\"members\":[]}", "{\"members\":[{}]}"})
            assertTrue(InputValidator.validateDraft(schema,json.readTree(valid)).isEmpty(),valid);
        for (String invalid : new String[]{"[]", "{\"unknown\":1}",
                "{\"enterpriseName\":1}", "{\"enterpriseName\":\"1234567890123\"}",
                "{\"members\":{}}", "{\"members\":[{\"share\":\"2\"}]}",
                "{\"members\":[{\"share\":-1}]}", "{\"members\":[{\"extra\":1}]}"})
            assertFalse(InputValidator.validateDraft(schema,json.readTree(invalid)).isEmpty(),invalid);
        assertFalse(InputValidator.validate(schema,json.readTree("{}")).isEmpty());
    }
}
