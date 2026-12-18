package vn.dkdn.officer.forms.service;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.dkdn.officer.forms.dto.Forms.*;
import vn.dkdn.officer.forms.exception.FormException;
import vn.dkdn.officer.forms.repository.FormRepository;
import vn.dkdn.officer.forms.validation.DraftValidator;

import java.util.List;
import java.util.UUID;

@Service
public class FormService {
    private final ObjectMapper json = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();
    private final FormRepository repo;
    private final DraftValidator validator;

    public FormService(FormRepository repo, DraftValidator validator) {
        this.repo = repo;
        this.validator = validator;
    }

    public List<CatalogItem> procedures() { return repo.procedures(); }
    public List<CatalogItem> types() { return repo.types(); }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RevisionPage revisions(String code, Integer cursor, int limit) {
        if (limit < 1 || limit > 100 || (cursor != null && cursor < 1))
            throw new FormException(400, "INVALID_PAGE", "Tham số phân trang không hợp lệ.");
        UUID procedure = repo.procedure(code, false);
        Revision published = repo.current(procedure);
        var rows = repo.revisions(procedure, cursor, limit + 1);
        return rows.size() > limit ? new RevisionPage(rows.subList(0, limit), rows.get(limit - 1).revisionNo(), published)
                : new RevisionPage(rows, null, published);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail get(UUID id) {
        return repo.find(id, false);
    }

    @Transactional
    public Detail create(String code, UUID user, String body) {
        Create request = body == null ? new Create(null) : parse(body, Create.class);
        UUID procedure = repo.procedure(code, true);
        Draft draft = new Draft(json.createObjectNode().put("display", "form")
                .set("components", json.createArrayNode()), List.of(), "Thử nghiệm kỹ thuật");
        if (request.cloneFromId() != null) {
            var original = repo.find(request.cloneFromId(), true);
            if (!procedure.equals(original.procedureId()))
                throw FormException.invalid("Chỉ sao chép phiên bản cùng thủ tục.");
            draft = new Draft(original.schemaJson(), original.documents(), original.sourceRef());
            validator.validate(draft, repo.types());
        }
        UUID id = repo.insert(procedure, user, draft);
        repo.replaceDocuments(id, draft.documents());
        return repo.find(id, false);
    }

    @Transactional
    public Detail save(UUID id, String match, String body) {
        requireMatch(match);
        Draft draft = parse(body, Draft.class);
        Detail current = repo.find(id, true);
        checkDraft(current, match);
        validator.validate(draft, repo.types());
        if (repo.update(id, current.version(), draft) != 1) throw stale();
        repo.replaceDocuments(id, draft.documents());
        return repo.find(id, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Detail publish(UUID id, UUID user, String match, String body) {
        requireMatch(match);
        Publish request = parse(body, Publish.class);
        UUID procedure = repo.lockForPublication(id);
        Detail draft = repo.find(id, false);
        if (!procedure.equals(draft.procedureId())) throw stale();
        checkDraft(draft, match);
        Revision current = repo.current(procedure);
        if (!java.util.Objects.equals(request.expectedPublishedId(), current == null ? null : current.id()))
            throw new FormException(409, "PUBLISHED_CHANGED",
                    "Phiên bản đang áp dụng đã thay đổi. Tải lại danh sách và kiểm tra trước khi phát hành.");
        validator.validateForPublish(draft, repo.types());
        if (current != null && repo.retire(current) != 1) throw stale();
        if (repo.publish(draft, user) != 1) throw stale();
        return repo.find(id, false);
    }

    private void requireMatch(String match) {
        if (match == null) throw new FormException(428, "IF_MATCH_REQUIRED", "Thiếu If-Match.");
        if (!match.matches("\"[0-9]+\"")) throw new FormException(400, "INVALID_ETAG", "If-Match không hợp lệ.");
    }

    private void checkDraft(Detail current, String match) {
        if (!current.state().equals("DRAFT"))
            throw new FormException(409, "NOT_DRAFT", "Phiên bản đã được phát hành. Tải lại danh sách để xem trạng thái mới nhất.");
        if (!match.equals("\"" + current.version() + "\"")) throw stale();
    }

    private FormException stale() {
        return new FormException(412, "STALE_VERSION", "Bản nháp đã thay đổi. Mở lại để xem bản mới nhất.");
    }

    private <T> T parse(String body, Class<T> type) {
        if (body == null) throw FormException.invalid("Thiếu dữ liệu.");
        if (body.length() > 256000) throw new FormException(413, "TOO_LARGE", "Cấu hình quá lớn.");
        try {
            T result = json.readValue(body, type);
            if (result == null) throw FormException.invalid("Thiếu cấu hình.");
            return result;
        } catch (JsonProcessingException e) {
            throw new FormException(400, "INVALID_JSON", "JSON sai cấu trúc hoặc kiểu dữ liệu.");
        }
    }
}
