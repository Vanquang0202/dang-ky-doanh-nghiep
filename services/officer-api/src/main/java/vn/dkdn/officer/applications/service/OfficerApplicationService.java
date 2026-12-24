package vn.dkdn.officer.applications.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Detail;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Page;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.ActionResult;
import vn.dkdn.officer.applications.repository.OfficerApplicationRepository;
import vn.dkdn.officer.applications.exception.OfficerApplicationErrors.Failure;

@Service
public class OfficerApplicationService {
    public record Opened(String originalName, String mediaType, long sizeBytes, InputStream stream) {}
    private record Cursor(Instant time, UUID id) {}
    private static final Set<String> STATUSES = Set.of("SUBMITTED", "RECEIVED", "UNDER_REVIEW",
            "SUPPLEMENT_REQUIRED", "RESUBMITTED", "APPROVED", "REJECTED");

    private final OfficerApplicationRepository repo;
    private final S3Client s3;
    private final String bucket;

    public OfficerApplicationService(OfficerApplicationRepository repo, S3Client s3,
                                     @Value("${S3_BUCKET:dkdn-local}") String bucket) {
        this.repo = repo;
        this.s3 = s3;
        this.bucket = bucket;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page list(UUID actor, String queue, String status, String procedureCode,
                     String code, String enterpriseName, String cursorText, int limit) {
        if (!"waiting".equals(queue) && !"mine".equals(queue))
            throw bad("INVALID_QUEUE", "queue phải là waiting hoặc mine.");
        if (status != null && !STATUSES.contains(status))
            throw bad("INVALID_STATUS", "Trạng thái lọc không hợp lệ.");
        if (limit < 1 || limit > 100) throw bad("INVALID_PAGE", "limit phải từ 1 đến 100.");
        procedureCode = filter(procedureCode, 30);
        code = filter(code, 50);
        enterpriseName = filter(enterpriseName, 200);
        Cursor cursor = decode(cursorText);
        var rows = repo.list(actor, queue, status, procedureCode, code, enterpriseName,
                cursor == null ? null : cursor.time(), cursor == null ? null : cursor.id(), limit + 1);
        boolean more = rows.size() > limit;
        var items = rows.subList(0, Math.min(rows.size(), limit)).stream()
                .map(OfficerApplicationRepository.Scope::summary).toList();
        var last = items.isEmpty() ? null : items.getLast();
        return new Page(items, more ? encode(last.updatedAt(), last.id()) : null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID actor, UUID id) {
        var scope = repo.visible(id, actor).orElseThrow(() -> missing("Không tìm thấy hồ sơ."));
        if (scope.officerId() == null)
            return new Detail(scope.summary(), scope.schemaId(), scope.revisionNo(),
                    scope.sourceRef(), null, null, null, List.of());
        var submission = repo.latestSubmission(id)
                .orElseThrow(() -> new Failure(409, "SUBMISSION_MISSING", "Hồ sơ chưa có bản nộp."));
        return new Detail(scope.summary(), scope.schemaId(), scope.revisionNo(),
                scope.sourceRef(), repo.schemaJson(scope.schemaId()), repo.documents(scope.schemaId()),
                submission, repo.attachments(submission.id()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ActionResult receive(UUID actor, UUID id, String match) {
        return transition(actor, id, match, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ActionResult startReview(UUID actor, UUID id, String match) {
        return transition(actor, id, match, false);
    }

    private ActionResult transition(UUID actor, UUID id, String match, boolean receive) {
        long expectedVersion = version(match);
        var locked = repo.lock(id).orElseThrow(() -> missing("Không tìm thấy hồ sơ."));
        if ("DRAFT".equals(locked.status()) ||
                (receive && locked.officerId() != null && !actor.equals(locked.officerId())) ||
                (!receive && !actor.equals(locked.officerId())))
            throw missing("Không tìm thấy hồ sơ trong phạm vi xử lý.");
        if (locked.version() != expectedVersion)
            throw new Failure(412, "STALE_VERSION", "Hồ sơ đã được cập nhật. Hãy tải lại trước khi thao tác.");
        String from = receive ? "SUBMITTED" : "RECEIVED";
        String to = receive ? "RECEIVED" : "UNDER_REVIEW";
        if (!from.equals(locked.status()) || (receive && locked.officerId() != null))
            throw new Failure(409, "INVALID_STATE", "Trạng thái hồ sơ không cho phép thao tác này.");
        UUID submissionId = repo.latestSubmissionId(id)
                .orElseThrow(() -> new Failure(409, "SUBMISSION_MISSING", "Hồ sơ chưa có bản nộp."));
        repo.changeStatus(id, actor, to, expectedVersion, receive);
        repo.insertHistory(id, submissionId, actor, receive ? "RECEIVE" : "REVIEW",
                from, to, expectedVersion + 1);
        return new ActionResult(to, expectedVersion + 1);
    }

    private long version(String match) {
        if (match == null) throw new Failure(428, "IF_MATCH_REQUIRED", "Thiếu If-Match.");
        if (!match.matches("\"[0-9]+\"")) throw bad("INVALID_ETAG", "If-Match không hợp lệ.");
        try { return Long.parseLong(match.substring(1, match.length() - 1)); }
        catch (NumberFormatException error) { throw bad("INVALID_ETAG", "If-Match không hợp lệ."); }
    }

    public Opened openFile(UUID actor, UUID id, int round, UUID fileId) {
        if (round < 1) throw bad("INVALID_ROUND", "Lần nộp không hợp lệ.");
        var file = repo.submittedFile(actor, id, round, fileId)
                .orElseThrow(() -> missing("Không tìm thấy file trong lần nộp."));
        try {
            var object = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(file.objectKey()).build());
            if (object.response().contentLength() != file.sizeBytes()) {
                try { object.close(); } catch (IOException ignored) { /* Ưu tiên báo lỗi dữ liệu file. */ }
                throw new Failure(503, "FILE_CORRUPT", "File lưu trữ có kích thước không khớp.");
            }
            return new Opened(file.originalName(), file.mediaType(), file.sizeBytes(), object);
        } catch (Failure error) {
            throw error;
        } catch (RuntimeException error) {
            throw new Failure(503, "STORAGE_UNAVAILABLE", "Không tải được file từ Object Storage.");
        }
    }

    private String filter(String text, int max) {
        if (text == null) return null;
        if (text.isBlank() || text.length() > max)
            throw bad("INVALID_FILTER", "Giá trị lọc không hợp lệ.");
        return text.trim();
    }

    private String encode(Instant time, UUID id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (time + "|" + id).getBytes(StandardCharsets.UTF_8));
    }

    private Cursor decode(String text) {
        if (text == null) return null;
        if (text.length() > 128) throw bad("INVALID_CURSOR", "Cursor không hợp lệ.");
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8)
                    .split("\\|", -1);
            if (parts.length != 2) throw new IllegalArgumentException();
            return new Cursor(Instant.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (IllegalArgumentException | java.time.DateTimeException error) {
            throw bad("INVALID_CURSOR", "Cursor không hợp lệ.");
        }
    }

    private Failure bad(String code, String message) { return new Failure(400, code, message); }
    private Failure missing(String message) { return new Failure(404, "NOT_FOUND", message); }
}
