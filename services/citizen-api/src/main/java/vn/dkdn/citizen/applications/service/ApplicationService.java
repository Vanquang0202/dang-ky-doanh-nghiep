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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.dkdn.citizen.applications.dto.ApplicationDto.*;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.ApplicationRepository;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.DraftLink;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.DocumentRule;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.HistoryEntry;
import vn.dkdn.citizen.applications.repository.ApplicationRepository.SubmissionRule;
import vn.dkdn.domain.forms.DynamicRules;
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

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID owner, UUID id) {
        return repo.find(owner, id).orElseThrow(this::missing);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<HistoryEntry> history(UUID owner, UUID id) {
        repo.find(owner, id).orElseThrow(this::missing);
        return repo.history(owner, id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApplicationRepository.Result result(UUID owner, UUID id) {
        repo.find(owner, id).orElseThrow(this::missing);
        return repo.result(owner, id).orElseThrow(this::missing);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail save(UUID owner, UUID id, String match, String body) {
        Detail current = repo.lock(owner, id).orElseThrow(this::missing);
        long expected = version(match);
        JsonNode request = parse(body);
        if (request.size() != 2 || !request.path("data").isObject() || !request.path("files").isArray())
            throw bad("INVALID_REQUEST", "Cần data dạng object và files dạng array.");

        if (!"DRAFT".equals(current.status()) && !"SUPPLEMENT_REQUIRED".equals(current.status()))
            throw new ApplicationException(409, "NOT_EDITABLE", "Hồ sơ không còn ở trạng thái nháp.");
        if (current.version() != expected)
            throw stale();
        JsonNode data = request.path("data");
        var issues = InputValidator.validateDraft(current.schemaJson(), data);
        if (!issues.isEmpty())
            throw new ApplicationException(422, "VALIDATION_FAILED", "Dữ liệu nháp không hợp lệ.", issues);
        List<DraftLink> links = validateFiles(id, current.schemaId(), request.path("files"));
        String name = enterpriseName(current.schemaJson(), data);
        if (repo.saveDraft(owner, id, expected, data, name) != 1) {
            Detail latest = detail(owner, id);
            if (!"DRAFT".equals(latest.status()) && !"SUPPLEMENT_REQUIRED".equals(latest.status()))
                throw new ApplicationException(409, "NOT_EDITABLE", "Hồ sơ không còn ở trạng thái nháp.");
            throw stale();
        }
        repo.replaceDraftFiles(id, current.schemaId(), links);
        return detail(owner, id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SubmitResult submit(UUID owner, UUID id, String match, String body) {
        Detail current = repo.lock(owner, id).orElseThrow(this::missing);
        long expected = version(match);
        if (body != null && !body.isBlank())
            throw bad("INVALID_REQUEST", "Nộp hồ sơ không nhận dữ liệu trong body; hãy lưu nháp trước.");
        if (current.version() != expected) throw stale();
        if (!"DRAFT".equals(current.status()) || current.latestRound() != null)
            throw new ApplicationException(409, "NOT_SUBMITTABLE", "Hồ sơ không còn ở trạng thái có thể nộp.");

        JsonNode data = current.data();
        validateSubmission(current, id);

        UUID submissionId = UUID.randomUUID();
        repo.insertSubmission(submissionId, id, data, owner);
        repo.snapshotFiles(submissionId, id);
        repo.clearDraftFiles(id);
        if (repo.markSubmitted(owner, id, expected, enterpriseName(current.schemaJson(), data)) != 1)
            throw stale();
        repo.insertSubmitHistory(id, submissionId, owner, expected + 1);
        return new SubmitResult("SUBMITTED", expected + 1, 1, submissionId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SubmitResult resubmit(UUID owner, UUID id, String match, String body) {
        Detail current = repo.lock(owner, id).orElseThrow(this::missing);
        long expected = version(match);
        if (body != null && !body.isBlank())
            throw bad("INVALID_REQUEST", "Nộp lại không nhận dữ liệu trong body; hãy lưu nháp trước.");
        if (current.version() != expected) throw stale();
        if (!"SUPPLEMENT_REQUIRED".equals(current.status()) || current.latestRound() == null)
            throw new ApplicationException(409, "NOT_RESUBMITTABLE", "Hồ sơ chưa được yêu cầu bổ sung.");

        validateSubmission(current, id);
        int round = Math.addExact(current.latestRound(), 1);
        UUID submissionId = UUID.randomUUID();
        repo.insertResubmission(submissionId, id, round, current.data(), owner);
        repo.snapshotFiles(submissionId, id);
        repo.clearDraftFiles(id);
        if (repo.markResubmitted(owner, id, expected,
                enterpriseName(current.schemaJson(), current.data())) != 1) throw stale();
        repo.insertResubmitHistory(id, submissionId, owner, expected + 1);
        return new SubmitResult("RESUBMITTED", expected + 1, round, submissionId);
    }

    private void validateSubmission(Detail current, UUID id) {
        JsonNode data = current.data();
        var issues = InputValidator.validate(current.schemaJson(), data);
        if (!issues.isEmpty())
            throw new ApplicationException(422, "VALIDATION_FAILED", "Thông tin hồ sơ chưa hợp lệ.", issues);

        List<DraftLink> links = repo.draftLinks(id);
        validateFiles(id, current.schemaId(), json.valueToTree(links));
        Map<UUID, Integer> counts = new HashMap<>();
        for (DraftLink link : links) counts.merge(link.documentId(), 1, Integer::sum);
        for (SubmissionRule rule : repo.submissionRules(current.schemaId())) {
            if ("CONDITIONAL".equals(rule.mode()) && current.schemaJson().path("ruleVersion").asInt(0) == 1) {
                var issue = DynamicRules.missingConditionIssue(rule.condition(), data);
                if (issue != null) throw new ApplicationException(422, "VALIDATION_FAILED",
                        "Thiếu thông tin quyết định giấy tờ cần nộp.", List.of(issue));
            }
            boolean required = "REQUIRED".equals(rule.mode()) || "CONDITIONAL".equals(rule.mode())
                    && InputValidator.matches(rule.condition(), data);
            if (required && counts.getOrDefault(rule.id(), 0) < rule.minFiles())
                throw new ApplicationException(422, "MISSING_DOCUMENT",
                        "Chưa đủ giấy tờ bắt buộc cho documentId " + rule.id() + ".");
        }
    }

    private List<DraftLink> validateFiles(UUID appId, UUID schemaId, JsonNode input) {
        Map<UUID, DocumentRule> rules = new HashMap<>();
        for (DocumentRule rule : repo.documentRules(schemaId)) rules.put(rule.id(), rule);
        Map<UUID, Integer> counts = new HashMap<>();
        Set<UUID> uniqueFiles = new HashSet<>();
        List<DraftLink> links = new ArrayList<>();
        for (JsonNode item : input) {
            if (!item.isObject() || item.size() != 2 || !item.path("documentId").isTextual()
                    || !item.path("fileId").isTextual())
                throw new ApplicationException(422, "INVALID_FILE_REFERENCE",
                        "Mỗi file cần documentId và fileId hợp lệ.");
            UUID documentId = fileUuid(item.path("documentId").asText());
            UUID fileId = fileUuid(item.path("fileId").asText());
            DocumentRule rule = rules.get(documentId);
            if (rule == null)
                throw new ApplicationException(422, "INVALID_DOCUMENT", "Giấy tờ không thuộc phiên bản biểu mẫu của hồ sơ.");
            if (!uniqueFiles.add(fileId))
                throw new ApplicationException(422, "DUPLICATE_FILE", "Một file không được gắn nhiều lần.");
            if (counts.merge(documentId, 1, Integer::sum) > rule.maxFiles())
                throw new ApplicationException(422, "TOO_MANY_FILES", "Số file vượt giới hạn của loại giấy tờ.");
            links.add(new DraftLink(documentId, fileId));
        }
        links.sort(Comparator.comparing(DraftLink::fileId));
        for (DraftLink link : links) {
            var file = repo.lockFile(appId, link.fileId()).orElseThrow(() ->
                    new ApplicationException(422, "INVALID_FILE", "File không thuộc hồ sơ."));
            if (!"READY".equals(file.state()) || file.purgeAt() != null || file.deletedAt() != null)
                throw new ApplicationException(422, "FILE_NOT_READY", "File chưa sẵn sàng hoặc đã bị xóa.");
            DocumentRule rule = rules.get(link.documentId());
            if (!rule.formats().contains(file.mediaType()))
                throw new ApplicationException(422, "FILE_FORMAT", "Định dạng file không được phép cho loại giấy tờ.");
            if (file.sizeBytes() > rule.maxFileSize())
                throw new ApplicationException(422, "FILE_TOO_LARGE", "File vượt dung lượng của loại giấy tờ.");
        }
        return links;
    }

    private UUID fileUuid(String text) {
        try { return UUID.fromString(text); }
        catch (IllegalArgumentException error) {
            throw new ApplicationException(422, "INVALID_FILE_REFERENCE", "documentId hoặc fileId không hợp lệ.");
        }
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
