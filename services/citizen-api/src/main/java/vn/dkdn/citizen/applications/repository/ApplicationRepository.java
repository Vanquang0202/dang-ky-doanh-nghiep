package vn.dkdn.citizen.applications.repository;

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
import vn.dkdn.citizen.applications.dto.Applications.Detail;
import vn.dkdn.citizen.applications.dto.Applications.Summary;

@Repository
public class ApplicationRepository {
    public record PublishedSchema(UUID id, int revisionNo, JsonNode schemaJson) {}

    private static final String SELECT = """
            SELECT a.id,a.code,a.schema_id,a.enterprise_name,a.status::text AS status,
                   a.version,a.created_at,a.updated_at,a.draft_data,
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
                .params(id, owner).query((rs, n) -> detail(rs)).optional();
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
                UPDATE applications SET draft_data=?::jsonb,enterprise_name=?,
                    version=version+1,updated_at=clock_timestamp()
                WHERE id=? AND owner_id=? AND status='DRAFT' AND version=?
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
                parse(rs.getString("draft_data")), List.of());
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
        return "DRAFT".equals(status) ? List.of("SAVE_DRAFT") : List.of();
    }

    private JsonNode parse(String value) {
        if (value == null) return null;
        try { return json.readTree(value); }
        catch (JsonProcessingException error) { throw new IllegalStateException("Invalid stored JSON", error); }
    }
}
