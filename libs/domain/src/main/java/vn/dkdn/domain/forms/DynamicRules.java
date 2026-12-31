package vn.dkdn.domain.forms;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Declarative rules shared by form publishing and submission validation. */
public final class DynamicRules {
    private DynamicRules() {}
    private enum Truth { TRUE, FALSE, UNKNOWN }
    private static final BigDecimal MAX_SAFE_INTEGER = new BigDecimal("9007199254740991");
    private static final BigDecimal MAX_DECIMAL = new BigDecimal("1000000000000");
    private static final String NUMBER_MESSAGE = "Số so sánh phải là số nguyên an toàn, hoặc có tối đa 2 chữ số thập phân và trị tuyệt đối không quá 1.000.000.000.000.";

    public record Issue(String path, String message) {}

    public static void validateSchema(JsonNode schema) {
        if (!schema.has("ruleVersion") && !schema.has("validationRules")) return;
        if (!schema.path("ruleVersion").isInt() || schema.path("ruleVersion").intValue() != 1)
            throw new IllegalArgumentException("ruleVersion phải là 1.");
        JsonNode rules = schema.path("validationRules");
        if (!rules.isArray() || rules.size() > 100)
            throw new IllegalArgumentException("validationRules phải là danh sách tối đa 100 quy tắc.");
        Map<String, String> fields = fieldTypes(schema);
        for (JsonNode rule : rules) {
            String kind = rule.path("kind").asText("");
            if (kind.equals("REQUIRED_WHEN")) {
                only(rule, "kind", "field", "when");
                String field = rule.path("field").asText("");
                if (!fields.containsKey(field) || fields.get(field).equals("datagrid"))
                    throw new IllegalArgumentException("Trường bắt buộc theo điều kiện không hợp lệ.");
                validateCondition(rule.path("when"), fields, 0);
            } else if (kind.equals("COMPARE")) {
                only(rule, "kind", "left", "operator", "right");
                String left = rule.path("left").asText("");
                String right = rule.path("right").asText("");
                String op = rule.path("operator").asText("");
                if (!"number".equals(fields.get(left)) || !"number".equals(fields.get(right))
                        || !Set.of("EQ", "NE", "LT", "LTE", "GT", "GTE").contains(op))
                    throw new IllegalArgumentException("So sánh chỉ hỗ trợ hai trường số và phép so sánh hợp lệ.");
            } else throw new IllegalArgumentException("Loại quy tắc không hỗ trợ.");
        }
    }

    public static void validateCondition(JsonNode rule, JsonNode schema) {
        validateCondition(rule, fieldTypes(schema), 0);
    }

    public static void validateCondition(JsonNode rule, Map<String, String> fields) {
        validateCondition(rule, fields, 0);
    }

    private static void validateCondition(JsonNode rule, Map<String, String> fields, int depth) {
        if (depth > 4 || rule == null || !rule.isObject())
            throw new IllegalArgumentException("Điều kiện không hợp lệ hoặc lồng quá sâu.");
        String op = rule.path("op").asText("");
        if (depth == 0 && rule.has("onMissing")
                && !Set.of("ERROR", "SKIP").contains(rule.path("onMissing").asText("")))
            throw new IllegalArgumentException("onMissing phải là ERROR hoặc SKIP.");
        if (op.equals("AND") || op.equals("OR")) {
            if (depth == 0) only(rule, "op", "rules", "onMissing");
            else only(rule, "op", "rules");
            JsonNode children = rule.path("rules");
            if (!children.isArray() || children.isEmpty())
                throw new IllegalArgumentException("Nhóm điều kiện phải có quy tắc con.");
            children.forEach(child -> validateCondition(child, fields, depth + 1));
            return;
        }
        if (depth == 0) only(rule, "op", "key", "value", "onMissing");
        else only(rule, "op", "key", "value");
        String type = fields.get(rule.path("key").asText(""));
        JsonNode value = rule.path("value");
        if (!Set.of("EQ", "NE").contains(op) || type == null || type.equals("datagrid")
                || value.isMissingNode() || value.isNull()
                || (type.equals("number") ? !value.isNumber() : !value.isTextual() || value.textValue().isBlank()))
            throw new IllegalArgumentException("Điều kiện phải tham chiếu trường và giá trị cùng kiểu.");
    }

    public static boolean matches(JsonNode rule, JsonNode data) {
        return evaluate(rule, data) == Truth.TRUE;
    }

    public static Issue missingConditionIssue(JsonNode rule, JsonNode data) {
        if (rule == null || "SKIP".equals(rule.path("onMissing").asText())
                || evaluate(rule, data) != Truth.UNKNOWN) return null;
        String field = firstMissingField(rule, data);
        return field == null ? null : new Issue(field, "Cần nhập trường quyết định điều kiện hoặc cấu hình onMissing=SKIP.");
    }

    private static String firstMissingField(JsonNode rule, JsonNode data) {
        if (rule == null || !rule.isObject()) return null;
        if (rule.path("op").asText().equals("AND") || rule.path("op").asText().equals("OR")) {
            for (JsonNode child : rule.path("rules")) {
                String field = firstMissingField(child, data);
                if (field != null) return field;
            }
            return null;
        }
        String field = rule.path("key").asText("");
        return data == null || missing(data.path(field)) ? field : null;
    }

    private static Truth evaluate(JsonNode rule, JsonNode data) {
        if (rule == null || !rule.isObject() || data == null || !data.isObject()) return Truth.UNKNOWN;
        String op = rule.path("op").asText("");
        if (op.equals("AND") || op.equals("OR")) {
            JsonNode children = rule.path("rules");
            if (!children.isArray() || children.isEmpty()) return Truth.UNKNOWN;
            boolean unknown = false;
            for (JsonNode child : children) {
                Truth result = evaluate(child, data);
                if (op.equals("AND") && result == Truth.FALSE) return Truth.FALSE;
                if (op.equals("OR") && result == Truth.TRUE) return Truth.TRUE;
                if (result == Truth.UNKNOWN) unknown = true;
            }
            return unknown ? Truth.UNKNOWN : op.equals("AND") ? Truth.TRUE : Truth.FALSE;
        }
        if (!op.equals("EQ") && !op.equals("NE")) return Truth.UNKNOWN;
        JsonNode actual = data.path(rule.path("key").asText(""));
        JsonNode expected = rule.path("value");
        if (missing(actual) || missing(expected) || actual.isNumber() != expected.isNumber()
                || actual.isTextual() != expected.isTextual()) return Truth.UNKNOWN;
        boolean equal = actual.isNumber() ? actual.decimalValue().compareTo(expected.decimalValue()) == 0
                : actual.equals(expected);
        return (op.equals("EQ") ? equal : !equal) ? Truth.TRUE : Truth.FALSE;
    }

    public static List<Issue> validateSubmission(JsonNode schema, JsonNode data) {
        List<Issue> issues = new ArrayList<>();
        Set<String> invalidNumbers = new HashSet<>();
        if (schema == null || !schema.has("ruleVersion") && !schema.has("validationRules")) return issues;
        if (!schema.path("ruleVersion").isInt() || schema.path("ruleVersion").intValue() != 1
                || !schema.path("validationRules").isArray()) {
            issues.add(new Issue("ruleVersion", "Phiên bản quy tắc validation không được hỗ trợ."));
            return issues;
        }
        if (data == null || !data.isObject()) return issues;
        for (JsonNode rule : schema.path("validationRules")) {
            String kind = rule.path("kind").asText("");
            if (kind.equals("REQUIRED_WHEN")) {
                String field = rule.path("field").asText();
                Issue conditionIssue = missingConditionIssue(rule.path("when"), data);
                if (conditionIssue != null) issues.add(conditionIssue);
                else if (matches(rule.path("when"), data) && missing(data.path(field)))
                    issues.add(new Issue(field, "Cần nhập trường này theo thông tin đã kê khai."));
            } else if (kind.equals("COMPARE")) {
                String left = rule.path("left").asText();
                String right = rule.path("right").asText();
                JsonNode a = data.path(left), b = data.path(right);
                if (a.isNumber() && !supportedNumber(a) && invalidNumbers.add(left))
                    issues.add(new Issue(left, NUMBER_MESSAGE));
                if (b.isNumber() && !supportedNumber(b) && invalidNumbers.add(right))
                    issues.add(new Issue(right, NUMBER_MESSAGE));
                if (missing(a) || missing(b) || !a.isNumber() || !b.isNumber()) continue;
                if (!supportedNumber(a) || !supportedNumber(b)) continue;
                int cmp = a.decimalValue().compareTo(b.decimalValue());
                String op = rule.path("operator").asText();
                boolean valid = switch (op) {
                    case "EQ" -> cmp == 0;
                    case "NE" -> cmp != 0;
                    case "LT" -> cmp < 0;
                    case "LTE" -> cmp <= 0;
                    case "GT" -> cmp > 0;
                    case "GTE" -> cmp >= 0;
                    default -> false;
                };
                if (!valid) issues.add(new Issue(left, "Giá trị không thỏa quy tắc so sánh với " + right + "."));
            }
        }
        return issues;
    }

    private static Map<String, String> fieldTypes(JsonNode schema) {
        Map<String, String> fields = new HashMap<>();
        JsonNode components = schema.path("components");
        if (components.isArray()) for (JsonNode field : components)
            fields.put(field.path("key").asText(""), field.path("type").asText(""));
        return fields;
    }

    private static boolean missing(JsonNode value) {
        return value == null || value.isMissingNode() || value.isNull()
                || value.isTextual() && value.textValue().isBlank();
    }

    private static boolean supportedNumber(JsonNode node) {
        BigDecimal value = node.decimalValue().stripTrailingZeros();
        return value.scale() <= 0 ? value.abs().compareTo(MAX_SAFE_INTEGER) <= 0
                : value.scale() <= 2 && value.abs().compareTo(MAX_DECIMAL) <= 0;
    }

    private static void only(JsonNode object, String... names) {
        if (object == null || !object.isObject()) throw new IllegalArgumentException("Quy tắc phải là JSON object.");
        Set<String> allowed = new HashSet<>(List.of(names));
        object.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) throw new IllegalArgumentException("Thuộc tính quy tắc không hỗ trợ: " + name);
        });
    }
}
