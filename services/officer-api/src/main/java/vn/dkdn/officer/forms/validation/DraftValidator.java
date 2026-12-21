package vn.dkdn.officer.forms.validation;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import vn.dkdn.officer.forms.dto.Forms.*;

import java.util.*;
import java.util.regex.Pattern;

import static vn.dkdn.officer.forms.exception.FormException.invalid;

@Component
public class DraftValidator {
    private static final Set<String> TYPES = Set.of("textfield", "number", "select", "datagrid");
    private static final Set<String> RESERVED = Set.of("constructor", "prototype", "toString", "valueOf",
            "hasOwnProperty", "isPrototypeOf", "propertyIsEnumerable", "toLocaleString");
    private static final Pattern UNSAFE = Pattern.compile("[<>\\p{Cntrl}]|\\{\\{|\\}\\}|://|javascript:|data:", Pattern.CASE_INSENSITIVE);

    public void validateForPublish(Detail detail, List<CatalogItem> catalog) {
        validate(new Draft(detail.schemaJson(), detail.documents(), detail.sourceRef()), catalog);
        JsonNode fields = detail.schemaJson().get("components");
        if (fields.isEmpty()) throw invalid("Thêm ít nhất một trường trước khi phát hành.");
        for (JsonNode field : fields) {
            if (field.has("components") && field.get("components").isEmpty())
                throw invalid("Bảng cần ít nhất một cột trước khi phát hành.");
        }
    }

    public void validate(Draft draft, List<CatalogItem> catalog) {
        if (draft == null || !text(draft.sourceRef()) || draft.documents() == null)
            throw invalid("Cần ghi nguồn biểu mẫu và danh sách giấy tờ.");
        JsonNode schema = draft.schemaJson();
        only(schema, "display", "components");
        if (schema.has("display") && !"form".equals(schema.path("display").asText()))
            throw invalid("Chỉ hỗ trợ biểu mẫu một trang.");
        Set<String> keys = new HashSet<>();
        Map<String, String> fields = new HashMap<>();
        components(schema.path("components"), false, keys, fields);
        Set<UUID> available = new HashSet<>();
        catalog.forEach(type -> available.add(type.id()));
        for (Document doc : draft.documents()) {
            if (doc == null || !available.remove(doc.typeId()))
                throw invalid("Loại giấy tờ không tồn tại hoặc bị lặp.");
            document(doc, fields);
        }
    }

    private void components(JsonNode list, boolean nested, Set<String> keys, Map<String, String> fields) {
        if (!list.isArray()) throw invalid("components phải là danh sách.");
        for (JsonNode field : list) {
            String key = field.path("key").asText("");
            String type = field.path("type").asText("");
            if (!TYPES.contains(type) || (nested && type.equals("datagrid")))
                throw invalid("Loại trường không hỗ trợ hoặc bảng bị lồng.");
            if (!key.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}") || RESERVED.contains(key)
                    || !keys.add(key) || keys.size() > 100)
                throw invalid("Mã trường sai, trùng hoặc biểu mẫu vượt 100 trường.");
            if (!text(field.path("label").textValue()) || (field.has("input") && !field.get("input").booleanValue()))
                throw invalid("Nhãn trường hoặc thuộc tính input không hợp lệ.");
            Set<String> allowed = new HashSet<>(List.of("type", "key", "label", "input", "validate"));
            if (type.equals("datagrid")) {
                allowed.add("components");
                components(field.path("components"), true, keys, fields);
            } else {
                if (!nested) fields.put(key, type);
                if (type.equals("select")) {
                    allowed.addAll(List.of("dataSrc", "data", "widget"));
                    select(field);
                }
            }
            only(field, allowed.toArray(String[]::new));
            if (field.has("validate")) rules(type, field.get("validate"));
        }
    }

    private void select(JsonNode field) {
        if (!"values".equals(field.path("dataSrc").textValue())
                || (field.has("widget") && !"html5".equals(field.path("widget").textValue())))
            throw invalid("Chỉ hỗ trợ danh sách tĩnh.");
        only(field.get("data"), "values");
        JsonNode values = field.path("data").path("values");
        if (!values.isArray() || values.isEmpty()) throw invalid("Danh sách cần ít nhất một lựa chọn.");
        var seen = new HashSet<String>();
        for (JsonNode option : values) {
            only(option, "label", "value");
            String value = option.path("value").textValue();
            if (!text(option.path("label").textValue()) || !text(value) || !seen.add(value))
                throw invalid("Lựa chọn thiếu nhãn, giá trị hoặc bị trùng.");
        }
    }

    private void rules(String type, JsonNode rule) {
        boolean number = type.equals("number");
        String min = number ? "min" : "minLength";
        String max = number ? "max" : "maxLength";
        if (type.equals("select")) only(rule, "required");
        else only(rule, "required", min, max);
        if (rule.has("required") && !rule.get("required").isBoolean())
            throw invalid("required phải là true hoặc false.");
        for (String name : List.of(min, max)) {
            JsonNode n = rule.get(name);
            if (n == null) continue;
            if (!n.isNumber() || !Double.isFinite(n.doubleValue())
                    || (!number && (!n.isInt() || n.intValue() < 0
                    || (type.equals("datagrid") && n.intValue() > 100))))
                throw invalid("Giới hạn số, độ dài hoặc số dòng không hợp lệ.");
        }
        if (rule.has(min) && rule.has(max)
                && rule.get(min).decimalValue().compareTo(rule.get(max).decimalValue()) > 0)
            throw invalid("Giới hạn dưới vượt giới hạn trên.");
    }

    private void document(Document d, Map<String, String> fields) {
        if (!text(d.label()) || !text(d.sourceRef()) || d.mode() == null
                || !Set.of("REQUIRED", "OPTIONAL", "CONDITIONAL").contains(d.mode()))
            throw invalid("Kiểm tra tên, nguồn và chế độ giấy tờ.");
        if (d.minFiles() == null || d.maxFiles() == null || d.maxFileSize() == null
                || d.minFiles() < 0 || d.maxFiles() < 1 || d.maxFiles() < d.minFiles()
                || d.maxFileSize() < 1 || d.mode().equals("OPTIONAL") != (d.minFiles() == 0))
            throw invalid("Số file hoặc dung lượng không hợp lệ.");
        var formats = d.allowedFormats();
        if (formats == null || formats.isEmpty() || new HashSet<>(formats).size() != formats.size()
                || formats.stream().anyMatch(s -> s == null || !s.matches("[a-z0-9]+/[a-z0-9.+-]+")))
            throw invalid("Định dạng phải là các MIME khác nhau, ví dụ application/pdf.");
        if (d.mode().equals("CONDITIONAL")) condition(d.conditionJson(), fields, 0);
        else if (d.conditionJson() != null && !d.conditionJson().isNull())
            throw invalid("Chỉ cấu hình điều kiện cho chế độ có điều kiện.");
    }

    private void condition(JsonNode node, Map<String, String> fields, int depth) {
        if (node == null || depth > 4) throw invalid("Thiếu điều kiện hoặc nhóm quá sâu.");
        String op = node.path("op").asText("");
        if (op.equals("AND") || op.equals("OR")) {
            only(node, "op", "rules");
            JsonNode rules = node.path("rules");
            if (!rules.isArray() || rules.isEmpty()) throw invalid("Nhóm điều kiện rỗng.");
            rules.forEach(child -> condition(child, fields, depth + 1));
            return;
        }
        only(node, "op", "key", "value");
        String type = fields.get(node.path("key").textValue());
        JsonNode value = node.path("value");
        if (type == null || !Set.of("EQ", "NE").contains(op)
                || (type.equals("number") ? !value.isNumber() : !text(value.textValue())))
            throw invalid("Kiểm tra mã trường, phép so sánh và giá trị điều kiện.");
    }

    private void only(JsonNode node, String... names) {
        if (node == null || !node.isObject()) throw invalid("Cấu hình phải là JSON object.");
        var supported = Set.of(names);
        node.fieldNames().forEachRemaining(name -> {
            if (!supported.contains(name)) throw invalid("Có thuộc tính ngoài phạm vi hỗ trợ.");
        });
    }

    private boolean text(String value) {
        return value != null && !value.isBlank() && value.length() <= 500 && !UNSAFE.matcher(value).find();
    }
}
