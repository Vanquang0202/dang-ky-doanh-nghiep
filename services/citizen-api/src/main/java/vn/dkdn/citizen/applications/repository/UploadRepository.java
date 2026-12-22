package vn.dkdn.citizen.applications.repository;

import java.sql.Array;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vn.dkdn.citizen.applications.exception.ApplicationException;

@Repository
public class UploadRepository {
    public record Rule(long maxSize, List<String> formats) {}
    public record Reservation(UUID fileId, String objectKey) {}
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
    public void failed(UUID appId, UUID fileId) {
        db.sql("""
                UPDATE stored_files SET state='FAILED',version=version+1,
                    next_attempt_at=NULL,lease_until=NULL
                WHERE id=? AND app_id=? AND state='PENDING'
                """).params(fileId, appId).update();
    }

    public String state(UUID appId, UUID fileId) {
        return db.sql("SELECT state FROM stored_files WHERE id=? AND app_id=?")
                .params(fileId, appId).query(String.class).optional().orElse(null);
    }

    private Rule rule(UUID owner, UUID appId, UUID documentId, boolean lock) {
        Scope scope = db.sql("SELECT schema_id,status::text AS status FROM applications WHERE id=? AND owner_id=?"
                + (lock ? " FOR UPDATE" : ""))
                .params(appId, owner).query((rs, row) -> new Scope(rs.getObject("schema_id", UUID.class),
                        rs.getString("status"))).optional()
                .orElseThrow(() -> new ApplicationException(404, "NOT_FOUND", "Không tìm thấy hồ sơ."));
        if (!scope.status().equals("DRAFT"))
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
