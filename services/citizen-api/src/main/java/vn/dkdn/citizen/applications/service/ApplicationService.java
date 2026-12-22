package vn.dkdn.citizen.applications.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.dkdn.citizen.applications.dto.Applications.*;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.ApplicationRepository;
import vn.dkdn.citizen.forms.InputValidator;
import vn.dkdn.domain.ApplicationStatus;
import java.time.format.DateTimeParseException;

@Service
public class ApplicationService {
    private record Cursor(Instant time, UUID id) {
    }

    private final ObjectMapper json = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final ApplicationRepository repo;

    public ApplicationService(ApplicationRepository repo) {
        this.repo = repo;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail create(UUID owner, String body) {
        JsonNode request = parse(body);
        if (request.size() != 2 || !request.path("procedureCode").isTextual()
                || !request.path("schemaId").isTextual())
            throw bad("INVALID_REQUEST", "Cần procedureCode và schemaId.");
        String code = request.path("procedureCode").asText();
        UUID requestedSchema = uuid(request.path("schemaId").asText());
        UUID procedure = repo.lockProcedure(code)
                .orElseThrow(() -> new ApplicationException(404, "PROCEDURE_NOT_FOUND",
                        "Không tìm thấy thủ tục đang hoạt động."));
        var published = repo.published(procedure)
                .orElseThrow(() -> new ApplicationException(409, "NO_PUBLISHED_SCHEMA",
                        "Thủ tục chưa có biểu mẫu đang áp dụng."));
        if (!published.id().equals(requestedSchema))
            throw new ApplicationException(409, "PUBLISHED_CHANGED", "Biểu mẫu đang áp dụng đã thay đổi.");

        UUID id = UUID.randomUUID();
        repo.insert(id, "HS-" + id, owner, published.id());
        repo.insertCreateHistory(id, owner);
        return detail(owner, id);
    }

    @Transactional(readOnly = true)
    public Page list(UUID owner, String status, String cursorText, int limit) {
        if (limit < 1 || limit > 100)
            throw bad("INVALID_LIMIT", "limit phải từ 1 đến 100.");
        if (status != null) {
            try {
                ApplicationStatus.valueOf(status);
            } catch (IllegalArgumentException error) {
                throw bad("INVALID_STATUS", "Trạng thái không hợp lệ.");
            }
        }
        Cursor cursor = cursor(cursorText);
        List<Summary> rows = repo.list(owner, status, cursor == null ? null : cursor.time(),
                cursor == null ? null : cursor.id(), limit + 1);
        if (rows.size() <= limit)
            return new Page(rows, null);
        List<Summary> page = rows.subList(0, limit);
        Summary last = page.getLast();
        String next = Base64.getUrlEncoder().withoutPadding().encodeToString(
                (last.updatedAt() + "|" + last.id()).getBytes(StandardCharsets.UTF_8));
        return new Page(page, next);
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID owner, UUID id) {
        return repo.find(owner, id).orElseThrow(this::missing);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail save(UUID owner, UUID id, String match, String body) {
        Detail current = detail(owner, id);
        long expected = version(match);
        JsonNode request = parse(body);
        if (request.size() != 2 || !request.path("data").isObject() || !request.path("files").isArray())
            throw bad("INVALID_REQUEST", "Cần data dạng object và files dạng array.");
        if (!request.path("files").isEmpty())
            throw new ApplicationException(422, "FILES_NOT_SUPPORTED",
                    "Task này chưa hỗ trợ gắn file; files phải là mảng rỗng.");

        if (!"DRAFT".equals(current.status()))
            throw new ApplicationException(409, "NOT_EDITABLE", "Hồ sơ không còn ở trạng thái nháp.");
        if (current.version() != expected)
            throw stale();
        JsonNode data = request.path("data");
        var issues = InputValidator.validateDraft(current.schemaJson(), data);
        if (!issues.isEmpty())
            throw new ApplicationException(422, "VALIDATION_FAILED", "Dữ liệu nháp không hợp lệ.", issues);
        String name = enterpriseName(current.schemaJson(), data);
        if (repo.saveDraft(owner, id, expected, data, name) != 1) {
            Detail latest = detail(owner, id);
            if (!"DRAFT".equals(latest.status()))
                throw new ApplicationException(409, "NOT_EDITABLE", "Hồ sơ không còn ở trạng thái nháp.");
            throw stale();
        }
        return detail(owner, id);
    }

    private String enterpriseName(JsonNode schema, JsonNode data) {
        for (String key : List.of("enterpriseName", "tenDoanhNghiep")) {
            for (JsonNode field : schema.path("components")) {
                if (key.equals(field.path("key").asText())
                        && "textfield".equals(field.path("type").asText())) {

                    JsonNode value = data.path(key);

                    if (value.isTextual()) {
                        String name = value.asText().trim();
                        if (!name.isEmpty()) {
                            return name;
                        }
                    }
                }
            }
        }
        return null;
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank())
            throw bad("INVALID_REQUEST", "Thiếu JSON request.");
        if (body.length() > 256000)
            throw new ApplicationException(413, "TOO_LARGE", "Dữ liệu quá lớn.");
        try {
            JsonNode value = json.readTree(body);
            if (value == null || !value.isObject())
                throw bad("INVALID_REQUEST", "Request phải là JSON object.");
            return value;
        } catch (JsonProcessingException error) {
            throw bad("INVALID_JSON", "JSON không hợp lệ.");
        }
    }

    private long version(String match) {
        if (match == null)
            throw new ApplicationException(428, "IF_MATCH_REQUIRED", "Thiếu If-Match.");
        if (!match.matches("\"[0-9]+\""))
            throw bad("INVALID_ETAG", "If-Match không hợp lệ.");
        try {
            return Long.parseLong(match.substring(1, match.length() - 1));
        } catch (NumberFormatException error) {
            throw bad("INVALID_ETAG", "If-Match không hợp lệ.");
        }
    }

    private UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException error) {
            throw bad("INVALID_SCHEMA_ID", "schemaId không hợp lệ.");
        }
    }

    private Cursor cursor(String text) {
        if (text == null)
            return null;
        try {
            if (text.length() > 200)
                throw new IllegalArgumentException();
            String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 2)
                throw new IllegalArgumentException();
            return new Cursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException | DateTimeParseException error) {
            throw bad("INVALID_CURSOR", "Cursor không hợp lệ.");
        }
    }

    private ApplicationException missing() {
        return new ApplicationException(404, "NOT_FOUND", "Không tìm thấy hồ sơ.");
    }

    private ApplicationException stale() {
        return new ApplicationException(412, "STALE_VERSION", "Hồ sơ đã được cập nhật. Tải lại trước khi lưu.");
    }

    private ApplicationException bad(String code, String message) {
        return new ApplicationException(400, code, message);
    }
}
