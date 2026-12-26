package vn.dkdn.citizen.applications.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.dkdn.citizen.applications.dto.ApplicationDto.Detail;
import vn.dkdn.citizen.applications.dto.ApplicationDto.AttachedFile;
import vn.dkdn.citizen.applications.dto.ApplicationDto.Summary;

@Repository
public class ApplicationRepository {
    public record PublishedSchema(UUID id, int revisionNo, JsonNode schemaJson) {}
    public record DraftLink(UUID documentId, UUID fileId) {}
    public record DocumentRule(UUID id, int maxFiles, long maxFileSize, List<String> formats) {}
    public record StoredFile(UUID id, UUID appId, String state, Instant purgeAt,
                             Instant deletedAt, String mediaType, long sizeBytes) {}
    public record HistoryEntry(UUID submissionId, String action, String fromStatus, String toStatus,
                               String reason, Instant occurredAt, long appVersion) {}
    public record Result(UUID id, UUID submissionId, String decision, String message,
                         UUID decidedBy, Instant decidedAt) {}

    public Optional<Result> result(UUID owner, UUID appId) {
        return db.sql("""
                SELECT r.id,r.submission_id,r.decision::text AS decision,r.message,r.decided_by,r.decided_at
                FROM application_results r JOIN applications a ON a.id=r.app_id
                WHERE a.id=? AND a.owner_id=?
                """).params(appId, owner).query((rs, row) -> new Result(
                rs.getObject("id", UUID.class), rs.getObject("submission_id", UUID.class),
                rs.getString("decision"), rs.getString("message"),
                rs.getObject("decided_by", UUID.class), rs.getTimestamp("decided_at").toInstant())).optional();
    }

    private static final String SELECT = """
            SELECT a.id,a.code,a.schema_id,a.enterprise_name,a.status::text AS status,
                   a.version,a.created_at,a.updated_at,
                   CASE WHEN a.status IN ('DRAFT','SUPPLEMENT_REQUIRED') THEN a.draft_data
                        ELSE (SELECT submitted.data FROM application_submissions submitted
                              WHERE submitted.app_id=a.id ORDER BY submitted.round_no DESC LIMIT 1)
                   END AS draft_data,
                   p.code AS procedure_code,p.name AS procedure_name,
                   s.revision_no,s.schema_json,s.source_ref,
                   (SELECT max(round_no) FROM application_submissions WHERE app_id=a.id) AS latest_round
            FROM applications a JOIN form_schemas s ON s.id=a.schema_id
            JOIN procedures p ON p.id=s.procedure_id
            """;

    private final JdbcClient db;
    private final ObjectMapper json;

    public ApplicationRepository(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public Optional<UUID> lockProcedure(String code) {
        return db.sql("SELECT public.lock_form_procedure(?)").param(code).query(UUID.class).optional();
    }

    public Optional<PublishedSchema> published(UUID procedureId) {
        return db.sql("""
                SELECT id,revision_no,schema_json FROM form_schemas
                WHERE procedure_id=? AND state='PUBLISHED'
                """).param(procedureId).query((rs, n) -> new PublishedSchema(
                rs.getObject("id", UUID.class), rs.getInt("revision_no"), parse(rs.getString("schema_json")))).optional();
    }

    public void insert(UUID id, String code, UUID owner, UUID schemaId) {
        db.sql("""
                INSERT INTO applications(id,code,owner_id,schema_id,status,draft_data)
                VALUES (?,?,?,?,'DRAFT','{}'::jsonb)
                """).params(id, code, owner, schemaId).update();
    }

    public void insertCreateHistory(UUID id, UUID owner) {
        db.sql("""
                INSERT INTO application_status_history(app_id,actor_id,action,to_status,app_version)
                VALUES (?,?,'CREATE','DRAFT',0)
                """).params(id, owner).update();
    }

    public Optional<Detail> find(UUID owner, UUID id) {
        return db.sql(SELECT + " WHERE a.id=? AND a.owner_id=?")
                .params(id, owner).query((rs, n) -> detail(rs)).optional()
                .map(detail -> detail.withFiles(attachedFiles(detail))
                        .withDocuments(documentConfiguration(detail.schemaId())));
    }

    private JsonNode documentConfiguration(UUID schemaId) {
        return db.sql("""
                SELECT COALESCE(jsonb_agg(jsonb_build_object(
                    'id',d.id,'label',d.label,'mode',d.mode,'conditionJson',d.condition_json,
                    'minFiles',d.min_files,'maxFiles',d.max_files,'maxFileSize',d.max_file_size,
                    'allowedFormats',d.allowed_formats,'sourceRef',d.source_ref)
                    ORDER BY d.label,d.id),'[]'::jsonb)::text AS documents
                FROM procedure_documents d WHERE d.schema_id=?
                """).param(schemaId).query((rs, n) -> parse(rs.getString("documents"))).single();
    }

    public Optional<Detail> lock(UUID owner, UUID id) {
        return db.sql(SELECT + " WHERE a.id=? AND a.owner_id=? FOR UPDATE OF a")
                .params(id, owner).query((rs, n) -> detail(rs)).optional();
    }

    public List<DocumentRule> documentRules(UUID schemaId) {
        return db.sql("""
                SELECT id,max_files,max_file_size,allowed_formats FROM procedure_documents
                WHERE schema_id=?
                """).param(schemaId).query((rs, n) -> new DocumentRule(
                rs.getObject("id", UUID.class), rs.getInt("max_files"), rs.getLong("max_file_size"),
                Arrays.asList((String[]) rs.getArray("allowed_formats").getArray()))).list();
    }

    public record SubmissionRule(UUID id, String mode, JsonNode condition, int minFiles) {}

    public List<SubmissionRule> submissionRules(UUID schemaId) {
        return db.sql("""
                SELECT id,mode,condition_json::text AS condition_json,min_files
                FROM procedure_documents WHERE schema_id=? ORDER BY id
                """).param(schemaId).query((rs, n) -> new SubmissionRule(
                rs.getObject("id", UUID.class), rs.getString("mode"),
                parse(rs.getString("condition_json")), rs.getInt("min_files"))).list();
    }

    public List<DraftLink> draftLinks(UUID appId) {
        return db.sql("""
                SELECT document_id,file_id FROM draft_attachments
                WHERE app_id=? ORDER BY file_id
                """).param(appId).query((rs, n) -> new DraftLink(
                rs.getObject("document_id", UUID.class), rs.getObject("file_id", UUID.class))).list();
    }

    public void insertSubmission(UUID id, UUID appId, JsonNode data, UUID actor) {
        db.sql("""
                INSERT INTO application_submissions(id,app_id,round_no,data,submitted_by)
                VALUES (?,?,1,?::jsonb,?)
                """).params(id, appId, data.toString(), actor).update();
    }

    public void insertResubmission(UUID id, UUID appId, int round, JsonNode data, UUID actor) {
        db.sql("""
                INSERT INTO application_submissions(id,app_id,round_no,data,submitted_by)
                VALUES (?,?,?,?::jsonb,?)
                """).params(id, appId, round, data.toString(), actor).update();
    }

    public void snapshotFiles(UUID submissionId, UUID appId) {
        db.sql("""
                INSERT INTO attachments(submission_id,app_id,schema_id,document_id,file_id)
                SELECT ?,app_id,schema_id,document_id,file_id
                FROM draft_attachments WHERE app_id=?
                """).params(submissionId, appId).update();
    }

    public void clearDraftFiles(UUID appId) {
        db.sql("DELETE FROM draft_attachments WHERE app_id=?").param(appId).update();
    }

    public int markSubmitted(UUID owner, UUID appId, long version, String enterpriseName) {
        return db.sql("""
                UPDATE applications SET status='SUBMITTED',draft_data=NULL,enterprise_name=?,
                    version=version+1,updated_at=clock_timestamp()
                WHERE id=? AND owner_id=? AND status='DRAFT' AND version=?
                """).params(enterpriseName, appId, owner, version).update();
    }

    public void insertSubmitHistory(UUID appId, UUID submissionId, UUID actor, long version) {
        db.sql("""
                INSERT INTO application_status_history
                    (app_id,submission_id,actor_id,action,from_status,to_status,app_version)
                VALUES (?,?,?,'SUBMIT','DRAFT','SUBMITTED',?)
                """).params(appId, submissionId, actor, version).update();
    }

    public int markResubmitted(UUID owner, UUID appId, long version, String enterpriseName) {
        return db.sql("""
                UPDATE applications SET status='RESUBMITTED',draft_data=NULL,enterprise_name=?,
                    version=version+1,updated_at=clock_timestamp()
                WHERE id=? AND owner_id=? AND status='SUPPLEMENT_REQUIRED' AND version=?
                """).params(enterpriseName, appId, owner, version).update();
    }

    public void insertResubmitHistory(UUID appId, UUID submissionId, UUID actor, long version) {
        db.sql("""
                INSERT INTO application_status_history
                    (app_id,submission_id,actor_id,action,from_status,to_status,app_version)
                VALUES (?,?,?,'RESUBMIT','SUPPLEMENT_REQUIRED','RESUBMITTED',?)
                """).params(appId, submissionId, actor, version).update();
    }

    public List<HistoryEntry> history(UUID owner, UUID appId) {
        return db.sql("""
                SELECT h.submission_id,h.action,h.from_status::text AS from_status,
                    h.to_status::text AS to_status,h.reason,h.occurred_at,h.app_version
                FROM applications a JOIN application_status_history h ON h.app_id=a.id
                WHERE a.id=? AND a.owner_id=? ORDER BY h.app_version
                """).params(appId, owner).query((rs, n) -> new HistoryEntry(
                rs.getObject("submission_id", UUID.class), rs.getString("action"),
                rs.getString("from_status"), rs.getString("to_status"), rs.getString("reason"),
                rs.getTimestamp("occurred_at").toInstant(), rs.getLong("app_version"))).list();
    }

    public Optional<StoredFile> lockFile(UUID appId, UUID fileId) {
        return db.sql("""
                SELECT id,app_id,state,media_type,size_bytes,purge_at,deleted_at
                FROM stored_files WHERE id=? AND app_id=? FOR UPDATE
                """).params(fileId, appId).query((rs, n) -> new StoredFile(
                rs.getObject("id", UUID.class), rs.getObject("app_id", UUID.class),
                rs.getString("state"), timestamp(rs, "purge_at"), timestamp(rs, "deleted_at"),
                rs.getString("media_type"), rs.getLong("size_bytes"))).optional();
    }

    public void replaceDraftFiles(UUID appId, UUID schemaId, List<DraftLink> files) {
        db.sql("DELETE FROM draft_attachments WHERE app_id=?").param(appId).update();
        for (DraftLink file : files)
            db.sql("""
                    INSERT INTO draft_attachments(app_id,schema_id,document_id,file_id)
                    VALUES (?,?,?,?)
                    """).params(appId, schemaId, file.documentId(), file.fileId()).update();
    }

    private List<AttachedFile> attachedFiles(Detail detail) {
        boolean draft = "DRAFT".equals(detail.status()) || "SUPPLEMENT_REQUIRED".equals(detail.status());
        String query = draft ? """
                SELECT d.document_id,d.file_id,f.original_name,f.media_type,f.size_bytes,f.sha256
                FROM draft_attachments d JOIN stored_files f ON f.id=d.file_id
                WHERE d.app_id=? ORDER BY d.document_id,d.file_id
                """ : """
                SELECT a.document_id,a.file_id,f.original_name,f.media_type,f.size_bytes,f.sha256
                FROM application_submissions s JOIN attachments a ON a.submission_id=s.id
                JOIN stored_files f ON f.id=a.file_id
                WHERE s.app_id=? AND s.round_no=? ORDER BY a.document_id,a.file_id
                """;
        var spec = db.sql(query).param(detail.id());
        if (!draft) spec = spec.param(detail.latestRound());
        return spec.query((rs, n) -> new AttachedFile(
                rs.getObject("document_id", UUID.class), rs.getObject("file_id", UUID.class),
                rs.getString("original_name"), rs.getString("media_type"),
                rs.getLong("size_bytes"), rs.getString("sha256"))).list();
    }

    private Instant timestamp(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    public List<Summary> list(UUID owner, String status, Instant cursorTime, UUID cursorId, int limit) {
        StringBuilder sql = new StringBuilder(SELECT).append(" WHERE a.owner_id=?");
        List<Object> params = new ArrayList<>(List.of(owner));
        if (status != null) {
            sql.append(" AND a.status::text=?");
            params.add(status);
        }
        if (cursorTime != null) {
            sql.append(" AND (a.updated_at,a.id)<(?,?)");
            params.add(Timestamp.from(cursorTime));
            params.add(cursorId);
        }
        sql.append(" ORDER BY a.updated_at DESC,a.id DESC LIMIT ?");
        params.add(limit);
        return db.sql(sql.toString()).params(params.toArray())
                .query((rs, n) -> summary(rs)).list();
    }

    public int saveDraft(UUID owner, UUID id, long expectedVersion, JsonNode data, String enterpriseName) {
        return db.sql("""
                UPDATE applications SET draft_data=?::jsonb,
                    enterprise_name=CASE WHEN status='DRAFT' THEN ? ELSE enterprise_name END,
                    version=version+1,updated_at=clock_timestamp()
                WHERE id=? AND owner_id=? AND status IN ('DRAFT','SUPPLEMENT_REQUIRED') AND version=?
                """).params(data.toString(), enterpriseName, id, owner, expectedVersion).update();
    }

    private Detail detail(ResultSet rs) throws SQLException {
        return new Detail(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("procedure_code"), rs.getString("procedure_name"),
                rs.getObject("schema_id", UUID.class), rs.getInt("revision_no"),
                rs.getString("enterprise_name"), rs.getString("status"), rs.getLong("version"),
                rs.getObject("latest_round", Integer.class), actions(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                rs.getString("source_ref"), parse(rs.getString("schema_json")),
                parse(rs.getString("draft_data")), List.of(), null);
    }

    private Summary summary(ResultSet rs) throws SQLException {
        return new Summary(rs.getObject("id", UUID.class), rs.getString("code"),
                rs.getString("procedure_code"), rs.getString("procedure_name"),
                rs.getObject("schema_id", UUID.class), rs.getInt("revision_no"),
                rs.getString("enterprise_name"), rs.getString("status"), rs.getLong("version"),
                rs.getObject("latest_round", Integer.class), actions(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private List<String> actions(String status) {
        if ("DRAFT".equals(status)) return List.of("SAVE_DRAFT", "SUBMIT");
        if ("SUPPLEMENT_REQUIRED".equals(status)) return List.of("SAVE_DRAFT", "RESUBMIT");
        return List.of();
    }

    private JsonNode parse(String value) {
        if (value == null) return null;
        try { return json.readTree(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Invalid stored JSON", error); }
    }
}
