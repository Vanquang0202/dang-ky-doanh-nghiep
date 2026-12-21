package vn.dkdn.officer.forms.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import vn.dkdn.officer.forms.dto.Forms.*;
import vn.dkdn.officer.forms.exception.FormException;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Repository
public class FormRepository {
    private final JdbcClient db;
    private final ObjectMapper mapper;

    public FormRepository(JdbcClient db, ObjectMapper mapper) {
        this.db = db;
        this.mapper = mapper;
    }

    public List<CatalogItem> procedures() {
        return db.sql("SELECT id,code,name FROM procedures WHERE active ORDER BY code")
                .query(CatalogItem.class).list();
    }

    public List<CatalogItem> types() {
        return db.sql("SELECT id,code,name FROM document_types ORDER BY code").query(CatalogItem.class).list();
    }

    public UUID procedure(String code, boolean lock) {
        String sql = lock ? "SELECT public.lock_form_procedure(?)"
                : "SELECT id FROM procedures WHERE active AND code=?";
        return db.sql(sql).param(code).query(UUID.class).optional().orElseThrow(FormException::missing);
    }

    public List<Revision> revisions(UUID procedureId, Integer cursor, int limit) {
        return db.sql("""
                SELECT id,revision_no,state,version FROM form_schemas
                WHERE procedure_id=? AND revision_no < ? ORDER BY revision_no DESC LIMIT ?
                """).params(procedureId, cursor == null ? Long.MAX_VALUE : cursor.longValue(), limit)
                .query(Revision.class).list();
    }

    public Revision current(UUID procedure) {
        return db.sql("""
                SELECT id,revision_no,state,version FROM form_schemas
                WHERE procedure_id=? AND state='PUBLISHED'
                """).param(procedure).query(Revision.class).optional().orElse(null);
    }

    public UUID lockForPublication(UUID id) {
        UUID procedure = db.sql("""
                SELECT public.lock_form_procedure(p.code)
                FROM procedures p JOIN form_schemas s ON p.id=s.procedure_id
                WHERE s.id=? AND p.active
                """).param(id).query(UUID.class).optional().orElseThrow(FormException::missing);
        db.sql("""
                SELECT id FROM form_schemas WHERE procedure_id=? AND (id=? OR state='PUBLISHED')
                ORDER BY id FOR UPDATE
                """).params(procedure, id).query(UUID.class).list();
        return procedure;
    }

    public int retire(Revision current) {
        return db.sql("""
                UPDATE form_schemas SET state='RETIRED', retired_at=clock_timestamp(), version=version+1
                WHERE id=? AND state='PUBLISHED' AND version=?
                """).params(current.id(), current.version()).update();
    }

    public int publish(Detail draft, UUID user) {
        return db.sql("""
                UPDATE form_schemas SET state='PUBLISHED', published_at=clock_timestamp(),
                    published_by=?, version=version+1
                WHERE id=? AND state='DRAFT' AND version=?
                """).params(user, draft.id(), draft.version()).update();
    }

    public Detail find(UUID id, boolean lock) {
        var row = db.sql("""
                SELECT id,procedure_id,revision_no,state,version,schema_json,source_ref
                FROM form_schemas WHERE id=?
                """ + (lock ? " FOR UPDATE" : "")).param(id).query().listOfRows().stream()
                .findFirst().orElseThrow(FormException::missing);
        return new Detail(id, (UUID) row.get("procedure_id"), (int) row.get("revision_no"),
                (String) row.get("state"), (long) row.get("version"), json(row.get("schema_json")),
                documents(id), row.get("source_ref").toString());
    }

    private JsonNode json(Object value) {
        if (value == null) return null;
        try {
            return mapper.readTree(value.toString());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid stored JSON", ex);
        }
    }

    private List<Document> documents(UUID id) {
        return db.sql("""
                SELECT type_id,label,mode,condition_json,min_files,max_files,max_file_size,allowed_formats,source_ref
                FROM procedure_documents WHERE schema_id=? ORDER BY type_id
                """).param(id).query((rs, n) -> new Document(rs.getObject("type_id", UUID.class),
                rs.getString("label"), rs.getString("mode"), json(rs.getString("condition_json")),
                rs.getInt("min_files"), rs.getInt("max_files"), rs.getLong("max_file_size"),
                Arrays.asList((String[]) rs.getArray("allowed_formats").getArray()), rs.getString("source_ref"))).list();
    }

    public UUID insert(UUID procedureId, UUID creator, Draft draft) {
        return db.sql("""
                INSERT INTO form_schemas(procedure_id,revision_no,created_by,schema_json,source_ref)
                SELECT ?,coalesce(max(revision_no),0)+1,?,?::jsonb,? FROM form_schemas WHERE procedure_id=?
                RETURNING id
                """).params(procedureId, creator, draft.schemaJson().toString(), draft.sourceRef(), procedureId)
                .query(UUID.class).single();
    }

    public int update(UUID id, long version, Draft draft) {
        return db.sql("""
                UPDATE form_schemas SET schema_json=?::jsonb,source_ref=?,version=version+1
                WHERE id=? AND version=? AND state='DRAFT'
                """).params(draft.schemaJson().toString(), draft.sourceRef(), id, version).update();
    }

    public void replaceDocuments(UUID id, List<Document> documents) {
        db.sql("DELETE FROM procedure_documents WHERE schema_id=?").param(id).update();
        for (Document doc : documents) {
            db.sql("""
                    INSERT INTO procedure_documents(schema_id,type_id,label,mode,condition_json,
                        min_files,max_files,max_file_size,allowed_formats,source_ref)
                    VALUES (?,?,?,?,?::jsonb,?,?,?,string_to_array(?,','),?)
                    """).params(id, doc.typeId(), doc.label(), doc.mode(),
                    doc.mode().equals("CONDITIONAL") ? doc.conditionJson().toString() : null,
                    doc.minFiles(), doc.maxFiles(), doc.maxFileSize(), String.join(",", doc.allowedFormats()),
                    doc.sourceRef()).update();
        }
    }
}
