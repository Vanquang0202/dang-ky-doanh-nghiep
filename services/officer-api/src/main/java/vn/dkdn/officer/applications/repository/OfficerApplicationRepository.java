package vn.dkdn.officer.applications.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Attachment;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Submission;
import vn.dkdn.officer.applications.dto.OfficerApplicationDto.Summary;

@Repository
public class OfficerApplicationRepository {
    public record Scope(Summary summary, UUID officerId, UUID schemaId, int revisionNo,
                        String sourceRef) {}
    public record FileObject(String objectKey, String originalName, String mediaType, long sizeBytes) {}
    public record Locked(String status, UUID officerId, long version) {}

    private static final String BASE = """
            SELECT a.id,a.code,a.officer_id,a.schema_id,a.enterprise_name,a.status::text AS status,
                   a.version,a.updated_at,p.code AS procedure_code,p.name AS procedure_name,
                   f.revision_no,f.source_ref,
                   COALESCE((SELECT max(round_no) FROM application_submissions x WHERE x.app_id=a.id),0) AS latest_round
            FROM applications a JOIN form_schemas f ON f.id=a.schema_id
            JOIN procedures p ON p.id=f.procedure_id
            """;

    private final JdbcClient db;
    private final ObjectMapper json;

    public OfficerApplicationRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<Scope> list(UUID actor, String queue, String status, String procedureCode,
                            String code, String enterpriseName, Instant cursorTime,
                            UUID cursorId, int limit) {
        StringBuilder sql = new StringBuilder(BASE).append(" WHERE ");
        List<Object> params = new ArrayList<>();
        if ("waiting".equals(queue)) sql.append("a.status='SUBMITTED' AND a.officer_id IS NULL");
        else { sql.append("a.officer_id=? AND a.status<>'DRAFT'"); params.add(actor); }
        if (status != null) { sql.append(" AND a.status::text=?"); params.add(status); }
        if (procedureCode != null) { sql.append(" AND p.code=?"); params.add(procedureCode); }
        if (code != null) { sql.append(" AND a.code=?"); params.add(code); }
        if (enterpriseName != null) {
            sql.append(" AND a.enterprise_name ILIKE ? ESCAPE '\\'");
            params.add(prefix(enterpriseName));
        }
        if (cursorTime != null) {
            sql.append(" AND (a.updated_at,a.id)<(?,?)");
            params.add(Timestamp.from(cursorTime)); params.add(cursorId);
        }
        sql.append(" ORDER BY a.updated_at DESC,a.id DESC LIMIT ?");
        params.add(limit);
        return db.sql(sql.toString()).params(params.toArray()).query((rs, row) -> scope(rs)).list();
    }

    public Optional<Scope> visible(UUID id, UUID actor) {
        return db.sql(BASE + """
                 WHERE a.id=? AND (a.officer_id=? OR (a.status='SUBMITTED' AND a.officer_id IS NULL))
                   AND a.status<>'DRAFT'
                """).params(id, actor).query((rs, row) -> scope(rs)).optional();
    }

    public Optional<Submission> latestSubmission(UUID appId) {
        return db.sql("""
                SELECT id,round_no,submitted_by,submitted_at,data::text AS data
                FROM application_submissions WHERE app_id=? ORDER BY round_no DESC LIMIT 1
                """).param(appId).query((rs, row) -> new Submission(
                rs.getObject("id", UUID.class), rs.getInt("round_no"),
                rs.getObject("submitted_by", UUID.class), rs.getTimestamp("submitted_at").toInstant(),
                parse(rs.getString("data")))).optional();
    }

    public JsonNode schemaJson(UUID schemaId) {
        return db.sql("SELECT schema_json::text FROM form_schemas WHERE id=?")
                .param(schemaId).query(String.class).optional().map(this::parse).orElseThrow();
    }

    public JsonNode documents(UUID schemaId) {
        return db.sql("""
                SELECT COALESCE(jsonb_agg(jsonb_build_object(
                    'id',d.id,'label',d.label,'mode',d.mode,'conditionJson',d.condition_json,
                    'minFiles',d.min_files,'maxFiles',d.max_files,'maxFileSize',d.max_file_size,
                    'allowedFormats',d.allowed_formats,'sourceRef',d.source_ref)
                    ORDER BY d.label,d.id),'[]'::jsonb)::text AS documents
                FROM procedure_documents d WHERE d.schema_id=?
                """).param(schemaId).query((rs, row) -> parse(rs.getString("documents"))).single();
    }

    public List<Attachment> attachments(UUID submissionId) {
        return db.sql("""
                SELECT a.document_id,d.label,a.file_id,f.original_name,f.media_type,f.size_bytes,f.sha256
                FROM attachments a JOIN stored_files f ON f.id=a.file_id AND f.app_id=a.app_id
                JOIN procedure_documents d ON d.id=a.document_id AND d.schema_id=a.schema_id
                WHERE a.submission_id=? ORDER BY d.label,a.document_id,a.file_id
                """).param(submissionId).query((rs, row) -> new Attachment(
                rs.getObject("document_id", UUID.class), rs.getString("label"),
                rs.getObject("file_id", UUID.class), rs.getString("original_name"),
                rs.getString("media_type"), rs.getLong("size_bytes"), rs.getString("sha256"))).list();
    }

    public Optional<FileObject> submittedFile(UUID actor, UUID appId, int round, UUID fileId) {
        return db.sql("""
                SELECT f.object_key,f.original_name,f.media_type,f.size_bytes
                FROM applications a JOIN application_submissions s ON s.app_id=a.id
                JOIN attachments att ON att.submission_id=s.id AND att.app_id=a.id
                JOIN stored_files f ON f.id=att.file_id AND f.app_id=a.id
                WHERE a.id=? AND a.officer_id=? AND s.round_no=? AND att.file_id=?
                  AND f.state='READY' AND f.deleted_at IS NULL AND f.purge_at IS NULL
                """).params(appId, actor, round, fileId).query((rs, row) -> new FileObject(
                rs.getString("object_key"), rs.getString("original_name"),
                rs.getString("media_type"), rs.getLong("size_bytes"))).optional();
    }

    public Optional<Locked> lock(UUID id) {
        return db.sql("SELECT status::text AS status,officer_id,version FROM applications WHERE id=? FOR UPDATE")
                .param(id).query((rs, row) -> new Locked(rs.getString("status"),
                        rs.getObject("officer_id", UUID.class), rs.getLong("version"))).optional();
    }

    public Optional<UUID> latestSubmissionId(UUID id) {
        return db.sql("SELECT id FROM application_submissions WHERE app_id=? ORDER BY round_no DESC LIMIT 1")
                .param(id).query(UUID.class).optional();
    }

    public void lockSubmissionFiles(UUID appId, UUID submissionId) {
        db.sql("""
                SELECT f.id FROM attachments att
                JOIN stored_files f ON f.id=att.file_id AND f.app_id=att.app_id
                WHERE att.app_id=? AND att.submission_id=? ORDER BY f.id FOR UPDATE OF f
                """).params(appId, submissionId).query(UUID.class).list();
    }

    public void beginSupplement(UUID appId, UUID submissionId, long expectedVersion) {
        int count = db.sql("""
                UPDATE applications a SET status='SUPPLEMENT_REQUIRED',
                    draft_data=(SELECT s.data FROM application_submissions s
                                WHERE s.id=? AND s.app_id=a.id),
                    updated_at=clock_timestamp(),version=version+1
                WHERE a.id=? AND a.status='UNDER_REVIEW' AND a.version=?
                """).params(submissionId, appId, expectedVersion).update();
        if (count != 1) throw new IllegalStateException("Hồ sơ đã thay đổi sau khi khóa.");
    }

    public void copySubmissionFiles(UUID appId, UUID submissionId) {
        db.sql("""
                INSERT INTO draft_attachments(app_id,schema_id,document_id,file_id)
                SELECT att.app_id,att.schema_id,att.document_id,att.file_id
                FROM attachments att WHERE att.app_id=? AND att.submission_id=?
                ORDER BY att.file_id
                """).params(appId, submissionId).update();
    }

    public void insertSupplementHistory(UUID appId, UUID submissionId, UUID actor,
                                        String reason, long version) {
        db.sql("""
                INSERT INTO application_status_history
                    (app_id,submission_id,actor_id,action,from_status,to_status,reason,app_version)
                VALUES (?,?,?,'SUPPLEMENT','UNDER_REVIEW','SUPPLEMENT_REQUIRED',?,?)
                """).params(appId, submissionId, actor, reason, version).update();
    }

    public void insertResult(UUID appId, UUID submissionId, UUID actor, String decision, String message) {
        db.sql("""
                INSERT INTO application_results(app_id,submission_id,decision,message,decided_by)
                VALUES (?,?,CAST(? AS app_status),?,?)
                """).params(appId, submissionId, decision, message, actor).update();
    }

    public void insertDecisionHistory(UUID appId, UUID submissionId, UUID actor,
                                      boolean approve, String message, long version) {
        db.sql("""
                INSERT INTO application_status_history
                    (app_id,submission_id,actor_id,action,from_status,to_status,reason,app_version)
                VALUES (?,?,?,?,'UNDER_REVIEW',CAST(? AS app_status),?,?)
                """).params(appId, submissionId, actor, approve ? "APPROVE" : "REJECT",
                        approve ? "APPROVED" : "REJECTED", approve ? null : message, version).update();
    }

    public void changeStatus(UUID id, UUID actor, String status, long expectedVersion, boolean receive) {
        int count = db.sql("""
                UPDATE applications SET status=CAST(? AS app_status),
                    officer_id=CASE WHEN ? THEN ? ELSE officer_id END,
                    updated_at=clock_timestamp(),version=version+1
                WHERE id=? AND version=?
                """).params(status, receive, actor, id, expectedVersion).update();
        if (count != 1) throw new IllegalStateException("Hồ sơ đã thay đổi sau khi khóa.");
    }

    public void insertHistory(UUID id, UUID submissionId, UUID actor, String action,
                              String from, String to, long version) {
        db.sql("""
                INSERT INTO application_status_history
                    (app_id,submission_id,actor_id,action,from_status,to_status,app_version)
                VALUES (?,?,?,?,CAST(? AS app_status),CAST(? AS app_status),?)
                """).params(id, submissionId, actor, action, from, to, version).update();
    }

    private Scope scope(ResultSet rs) throws SQLException {
        Summary summary = new Summary(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("procedure_code"), rs.getString("procedure_name"),
                rs.getString("enterprise_name"), rs.getString("status"), rs.getLong("version"),
                rs.getInt("latest_round"), rs.getTimestamp("updated_at").toInstant());
        return new Scope(summary, rs.getObject("officer_id", UUID.class),
                rs.getObject("schema_id", UUID.class), rs.getInt("revision_no"),
                rs.getString("source_ref"));
    }

    private String prefix(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private JsonNode parse(String value) {
        try { return json.readTree(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("JSONB không hợp lệ", error); }
    }
}
