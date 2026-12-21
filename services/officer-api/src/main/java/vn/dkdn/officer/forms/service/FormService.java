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


    public FormService(FormRepository repo) {
        this.repo = repo;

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
            throw FormException.invalid("Chưa hỗ trợ sao chép.");
        }
        UUID id = repo.insert(procedure, user, draft);
        repo.replaceDocuments(id, draft.documents());
        return repo.find(id, false);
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
