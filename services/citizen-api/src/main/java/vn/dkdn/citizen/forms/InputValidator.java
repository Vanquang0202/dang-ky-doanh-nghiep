package vn.dkdn.citizen.forms;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;

final class InputValidator {
    record Issue(String path, String message) {}
    static List<Issue> validate(JsonNode schema, JsonNode data) {
        var issues = new ArrayList<Issue>();
        fields(schema.path("components"), data, "", issues);
        return issues;
    }
    private static void fields(JsonNode components, JsonNode data, String prefix, List<Issue> errors) {
        if (data == null || !data.isObject()) {
            errors.add(new Issue(prefix,"Dữ liệu phải là một đối tượng.")); return;
        }
        Set<String> keys = new HashSet<>();
        for (JsonNode f : components) {
            String key=f.path("key").asText(), path=prefix+key, type=f.path("type").asText();
            keys.add(key);
            JsonNode v=data.get(key), rules=f.path("validate");
            boolean required=rules.path("required").asBoolean();
            if (v==null || v.isNull() || (v.isTextual() && v.textValue().isBlank() && !type.equals("number") && !type.equals("datagrid"))) {
                if (required || (type.equals("datagrid") && rules.path("minLength").asInt()>0))
                    errors.add(new Issue(path,"Cần nhập "+f.path("label").asText()+"."));
                continue;
            }
            boolean valid=switch(type) {
                case "textfield" -> v.isTextual() && length(v.asText().length(),rules);
                case "select" -> v.isTextual() && f.path("data").path("values").findValues("value").contains(v);
                case "number" -> v.isNumber() && (!rules.has("min") || v.decimalValue().compareTo(rules.get("min").decimalValue())>=0)
                    && (!rules.has("max") || v.decimalValue().compareTo(rules.get("max").decimalValue())<=0);
                case "datagrid" -> v.isArray() && (!required || !v.isEmpty()) && length(v.size(),rules);
                default -> false;
            };
            if (!valid) errors.add(new Issue(path,"Giá trị của "+f.path("label").asText()+" sai kiểu, lựa chọn hoặc giới hạn."));
            if (type.equals("datagrid") && v.isArray())
                for (int i=0;i<v.size();i++) fields(f.path("components"),v.get(i),path+"["+i+"].",errors);
        }
        data.fieldNames().forEachRemaining(k->{if (!keys.contains(k)) errors.add(new Issue(prefix+k,"Trường ngoài biểu mẫu."));});
    }
    private static boolean length(int n, JsonNode rules) {
        return n>=rules.path("minLength").asInt(0) && n<=rules.path("maxLength").asInt(Integer.MAX_VALUE);
    }
    static boolean matches(JsonNode rule, JsonNode data) {
        String op=rule.path("op").asText();
        if (op.equals("AND") || op.equals("OR")) {
            boolean and=op.equals("AND");
            for (JsonNode child:rule.path("rules")) if (matches(child,data)!=and) return !and;
            return and;
        }
        JsonNode value=data.path(rule.path("key").asText()), expected=rule.path("value");
        if(value.isMissingNode() || value.isNull() || (value.isTextual() && value.asText().isBlank())) return false;
        boolean equal=value.isNumber() && expected.isNumber() ? value.decimalValue().compareTo(expected.decimalValue())==0 : value.equals(expected);
        return op.equals("EQ") ? equal : op.equals("NE") && !equal;
    }
}
