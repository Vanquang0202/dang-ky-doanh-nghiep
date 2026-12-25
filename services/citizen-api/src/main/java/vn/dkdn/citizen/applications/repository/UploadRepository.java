package vn.dkdn.citizen.applications.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vn.dkdn.citizen.applications.exception.ApplicationException;

@Repository
public class UploadRepository {
    public record Rule(long maxSize, List<String> formats) {}
    public record Reservation(UUID fileId, String objectKey) {}
    public record FileInfo(UUID fileId, UUID appId, String objectKey, String originalName,
                           String mediaType, long sizeBytes, String sha256, String state,
                           Instant createdAt, Instant purgeAt, Instant deletedAt, long version) {}
    public record Claim(FileInfo file, int attempts, long claimVersion) {}
    private record Scope(UUID schemaId, String status) {}

    private final JdbcClient db;
    public UploadRepository(JdbcClient db) { this.db = db; }

    public Rule rule(UUID owner, UUID appId, UUID documentId) {
        return rule(owner, appId, documentId, false);
    }

    @Transactional
    public Reservation reserve(UUID owner, UUID appId, UUID documentId, String name,
                               String mediaType, long size, String sha256) {
        Rule rule = rule(owner, appId, documentId, true);
        if (size > rule.maxSize())
            throw new ApplicationException(413, "FILE_TOO_LARGE", "File vượt dung lượng của loại giấy tờ.");
        if (!rule.formats().contains(mediaType))
            throw new ApplicationException(415, "FORMAT_NOT_ALLOWED", "Định dạng file không được phép.");
        UUID fileId = UUID.randomUUID();
        String key = "applications/" + appId + "/" + fileId;
        db.sql("""
                INSERT INTO stored_files(id,app_id,object_key,original_name,media_type,size_bytes,sha256,
                                         state,attempts,next_attempt_at,lease_until)
                VALUES (?,?,?,?,?,?,?,'PENDING',1,clock_timestamp()+interval '2 minutes',
                        clock_timestamp()+interval '2 minutes')
                """).params(fileId, appId, key, name, mediaType, size, sha256).update();
        return new Reservation(fileId, key);
    }

    @Transactional
    public void ready(UUID appId, UUID fileId) {
        int changed = db.sql("""
                UPDATE stored_files SET state='READY',version=version+1,
                    next_attempt_at=NULL,lease_until=NULL
                WHERE id=? AND app_id=? AND state='PENDING' AND version=0
                """).params(fileId, appId).update();
        if (changed != 1) throw new IllegalStateException("Không thể xác nhận file READY.");
    }

    @Transactional
    public boolean prepareCompensation(UUID appId, UUID fileId) {
        return db.sql("""
                UPDATE stored_files f SET state='FAILED',version=version+1,
                    purge_at=clock_timestamp(),next_attempt_at=clock_timestamp()+interval '2 minutes',
                    lease_until=clock_timestamp()+interval '2 minutes'
                WHERE f.id=? AND f.app_id=? AND f.state='PENDING' AND f.version=0
                  AND EXISTS (SELECT 1 FROM applications a WHERE a.id=f.app_id AND a.status='DRAFT')
                  AND NOT EXISTS (SELECT 1 FROM application_submissions s WHERE s.app_id=f.app_id)
                  AND NOT EXISTS (SELECT 1 FROM draft_attachments d WHERE d.file_id=f.id)
                  AND NOT EXISTS (SELECT 1 FROM attachments a WHERE a.file_id=f.id)
                """).params(fileId, appId).update() == 1;
    }

    @Transactional
    public boolean completePurge(UUID fileId, long version) {
        return db.sql("""
                UPDATE stored_files SET deleted_at=clock_timestamp(),version=version+1,
                    next_attempt_at=NULL,lease_until=NULL
                WHERE id=? AND version=? AND state='FAILED' AND purge_at IS NOT NULL
                  AND deleted_at IS NULL AND next_attempt_at IS NOT NULL
                  AND lease_until>clock_timestamp()
                """).params(fileId, version).update() == 1;
    }

    public String state(UUID appId, UUID fileId) {
        return db.sql("SELECT state FROM stored_files WHERE id=? AND app_id=?")
                .params(fileId, appId).query(String.class).optional().orElse(null);
    }

    public List<FileInfo> list(UUID owner, UUID appId) {
        requireOwner(owner, appId);
        return db.sql("""
                SELECT id,app_id,object_key,original_name,media_type,size_bytes,sha256,
                       state,created_at,purge_at,deleted_at,version
                FROM stored_files WHERE app_id=? ORDER BY created_at DESC,id DESC
                """).param(appId).query((rs, row) -> file(rs)).list();
    }

    public FileInfo find(UUID owner, UUID appId, UUID fileId) {
        return db.sql("""
                SELECT f.id,f.app_id,f.object_key,f.original_name,f.media_type,f.size_bytes,
                       f.sha256,f.state,f.created_at,f.purge_at,f.deleted_at,f.version
                FROM stored_files f JOIN applications a ON a.id=f.app_id
                WHERE f.id=? AND f.app_id=? AND a.owner_id=?
                """).params(fileId, appId, owner).query((rs, row) -> file(rs)).optional()
                .orElseThrow(() -> new ApplicationException(404, "FILE_NOT_FOUND", "Không tìm thấy file."));
    }

    @Transactional
    public void logicalDelete(UUID owner, UUID appId, UUID fileId) {
        Scope scope = db.sql("""
                SELECT schema_id,status::text AS status FROM applications
                WHERE id=? AND owner_id=? FOR UPDATE
                """).params(appId, owner).query((rs, row) ->
                        new Scope(rs.getObject("schema_id", UUID.class), rs.getString("status")))
                .optional().orElseThrow(() -> new ApplicationException(404, "NOT_FOUND", "Không tìm thấy hồ sơ."));
        FileInfo file = db.sql("""
                SELECT id,app_id,object_key,original_name,media_type,size_bytes,sha256,
                       state,created_at,purge_at,deleted_at,version
                FROM stored_files WHERE id=? AND app_id=? FOR UPDATE
                """).params(fileId, appId).query((rs, row) -> file(rs)).optional()
                .orElseThrow(() -> new ApplicationException(404, "FILE_NOT_FOUND", "Không tìm thấy file."));
        if (!"DRAFT".equals(scope.status()) || db.sql(
                "SELECT 1 FROM application_submissions WHERE app_id=? LIMIT 1")
                .param(appId).query(Integer.class).optional().isPresent())
            throw new ApplicationException(409, "NOT_EDITABLE", "Hồ sơ đã nộp hoặc không còn là bản nháp.");
        if (file.purgeAt() != null && file.deletedAt() == null && "FAILED".equals(file.state()))
            return; // DELETE lặp lại không thay đổi version.
        if (!"READY".equals(file.state()) || file.purgeAt() != null || file.deletedAt() != null)
            throw new ApplicationException(409, "FILE_NOT_READY", "File không ở trạng thái cho phép xóa.");
        boolean referenced = db.sql("""
                SELECT EXISTS(SELECT 1 FROM draft_attachments WHERE file_id=?) OR
                       EXISTS(SELECT 1 FROM attachments WHERE file_id=?)
                """).params(fileId, fileId).query(Boolean.class).single();
        if (referenced)
            throw new ApplicationException(409, "FILE_REFERENCED", "File đang được hồ sơ tham chiếu.");
        int changed = db.sql("""
                UPDATE stored_files SET state='FAILED',purge_at=clock_timestamp(),
                    next_attempt_at=NULL,lease_until=NULL,version=version+1
                WHERE id=? AND app_id=? AND state='READY' AND version=?
                """).params(fileId, appId, file.version()).update();
        if (changed != 1)
            throw new ApplicationException(412, "FILE_VERSION_CHANGED", "File đã được cập nhật bởi request khác.");
    }

    @Transactional
    public List<Claim> claimPending(int limit) {
        var candidates = db.sql("""
                SELECT id,app_id,object_key,original_name,media_type,size_bytes,sha256,
                       state,created_at,purge_at,deleted_at,version,attempts
                FROM stored_files
                WHERE state='PENDING' AND deleted_at IS NULL
                  AND next_attempt_at<=clock_timestamp()
                  AND (lease_until IS NULL OR lease_until<clock_timestamp())
                ORDER BY next_attempt_at,id LIMIT ? FOR UPDATE SKIP LOCKED
                """).param(limit).query((rs, row) -> new Claim(file(rs), rs.getInt("attempts") + 1,
                        rs.getLong("version") + 1)).list();
        for (Claim candidate : candidates) {
            db.sql("""
                    UPDATE stored_files SET version=version+1,attempts=attempts+1,
                        lease_until=clock_timestamp()+interval '2 minutes',
                        next_attempt_at=clock_timestamp()+interval '2 minutes'
                    WHERE id=? AND version=? AND state='PENDING'
                    """).params(candidate.file().fileId(), candidate.file().version()).update();
        }
        return candidates;
    }

    @Transactional
    public List<Claim> claimPurge(int limit) {
        var candidates = db.sql("""
                SELECT f.id,f.app_id,f.object_key,f.original_name,f.media_type,f.size_bytes,f.sha256,
                       f.state,f.created_at,f.purge_at,f.deleted_at,f.version,f.attempts
                FROM stored_files f JOIN applications a ON a.id=f.app_id
                WHERE f.state='FAILED' AND f.purge_at IS NOT NULL AND f.deleted_at IS NULL
                  AND a.status='DRAFT' AND f.next_attempt_at<=clock_timestamp()
                  AND (f.lease_until IS NULL OR f.lease_until<clock_timestamp())
                  AND NOT EXISTS (SELECT 1 FROM application_submissions s WHERE s.app_id=f.app_id)
                  AND NOT EXISTS (SELECT 1 FROM draft_attachments d WHERE d.file_id=f.id)
                  AND NOT EXISTS (SELECT 1 FROM attachments t WHERE t.file_id=f.id)
                ORDER BY f.next_attempt_at,f.id LIMIT ? FOR UPDATE OF f SKIP LOCKED
                """).param(limit).query((rs, row) -> new Claim(file(rs), rs.getInt("attempts") + 1,
                        rs.getLong("version") + 1)).list();
        for (Claim candidate : candidates) {
            db.sql("""
                    UPDATE stored_files SET version=version+1,attempts=attempts+1,
                        lease_until=clock_timestamp()+interval '2 minutes',
                        next_attempt_at=clock_timestamp()+interval '2 minutes'
                    WHERE id=? AND version=? AND state='FAILED'
                    """).params(candidate.file().fileId(), candidate.file().version()).update();
        }
        return candidates;
    }

    public boolean claimActive(Claim claim, String state) {
        return db.sql("""
                SELECT 1 FROM stored_files WHERE id=? AND version=? AND state=CAST(? AS text)
                  AND lease_until>clock_timestamp()
                  AND (CAST(? AS text)<>'FAILED' OR (purge_at IS NOT NULL AND next_attempt_at IS NOT NULL))
                """).params(claim.file().fileId(), claim.claimVersion(), state, state)
                .query(Integer.class).optional().isPresent();
    }

    @Transactional
    public boolean finishClaim(Claim claim, String state, Integer retrySeconds) {
        return db.sql("""
                UPDATE stored_files SET state=CAST(? AS text),version=version+1,lease_until=NULL,
                    next_attempt_at=CASE WHEN ?::integer IS NULL THEN NULL ELSE clock_timestamp()+(?::integer * interval '1 second') END
                WHERE id=? AND state='PENDING' AND version=? AND lease_until>clock_timestamp()
                """).params(state, retrySeconds, retrySeconds, claim.file().fileId(), claim.claimVersion())
                .update() == 1;
    }

    @Transactional
    public boolean retryPurge(Claim claim, Integer retrySeconds) {
        return db.sql("""
                UPDATE stored_files SET version=version+1,lease_until=NULL,
                    next_attempt_at=CASE WHEN ?::integer IS NULL THEN NULL ELSE clock_timestamp()+(?::integer * interval '1 second') END
                WHERE id=? AND state='FAILED' AND version=? AND lease_until>clock_timestamp()
                  AND purge_at IS NOT NULL AND next_attempt_at IS NOT NULL
                """).params(retrySeconds, retrySeconds, claim.file().fileId(), claim.claimVersion())
                .update() == 1;
    }

    private void requireOwner(UUID owner, UUID appId) {
        boolean found = db.sql("SELECT 1 FROM applications WHERE id=? AND owner_id=?")
                .params(appId, owner).query(Integer.class).optional().isPresent();
        if (!found) throw new ApplicationException(404, "NOT_FOUND", "Không tìm thấy hồ sơ.");
    }

    private FileInfo file(java.sql.ResultSet rs) throws SQLException {
        return new FileInfo(rs.getObject("id", UUID.class), rs.getObject("app_id", UUID.class),
                rs.getString("object_key"), rs.getString("original_name"), rs.getString("media_type"),
                rs.getLong("size_bytes"), rs.getString("sha256"), rs.getString("state"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("purge_at") == null ? null : rs.getTimestamp("purge_at").toInstant(),
                rs.getTimestamp("deleted_at") == null ? null : rs.getTimestamp("deleted_at").toInstant(),
                rs.getLong("version"));
    }

    private Rule rule(UUID owner, UUID appId, UUID documentId, boolean lock) {
        Scope scope = db.sql("SELECT schema_id,status::text AS status FROM applications WHERE id=? AND owner_id=?"
                + (lock ? " FOR UPDATE" : ""))
                .params(appId, owner).query((rs, row) -> new Scope(rs.getObject("schema_id", UUID.class),
                        rs.getString("status"))).optional()
                .orElseThrow(() -> new ApplicationException(404, "NOT_FOUND", "Không tìm thấy hồ sơ."));
        if (!scope.status().equals("DRAFT") && !scope.status().equals("SUPPLEMENT_REQUIRED"))
            throw new ApplicationException(409, "NOT_EDITABLE", "Hồ sơ không còn ở trạng thái nháp.");
        return db.sql("SELECT max_file_size,allowed_formats FROM procedure_documents WHERE id=? AND schema_id=?")
                .params(documentId, scope.schemaId()).query((rs, row) ->
                        new Rule(rs.getLong("max_file_size"), formats(rs.getArray("allowed_formats"))))
                .optional().orElseThrow(() -> new ApplicationException(422, "INVALID_DOCUMENT",
                        "Loại giấy tờ không thuộc phiên bản biểu mẫu của hồ sơ."));
    }

    private List<String> formats(Array value) throws SQLException {
        return Arrays.asList((String[]) value.getArray());
    }
}
