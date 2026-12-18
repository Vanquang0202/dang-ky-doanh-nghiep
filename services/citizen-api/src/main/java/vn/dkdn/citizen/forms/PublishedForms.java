package vn.dkdn.citizen.forms;

import com.fasterxml.jackson.databind.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository
class PublishedForms {
    record Procedure(String code,String name) {}
    record Form(Procedure procedure,UUID schemaId,Integer revisionNo,String sourceRef,JsonNode schemaJson,JsonNode documents) {}
    private final JdbcClient db;
    private final ObjectMapper json;
    PublishedForms(JdbcClient db,ObjectMapper json){this.db=db;this.json=json;}
    List<Procedure> list(){return db.sql("select code,name from procedures where active order by code").query(Procedure.class).list();}
    private JsonNode parse(String value) {
        try {return value==null?null:json.readTree(value);}
        catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
    }
    Optional<Form> find(String code){
        return db.sql("""
            select p.code,p.name,s.id,s.revision_no,s.source_ref,s.schema_json,
              (select coalesce(jsonb_agg(jsonb_build_object(
                'id',d.id,'label',d.label,'mode',d.mode,'conditionJson',d.condition_json,
                'minFiles',d.min_files,'maxFiles',d.max_files,'maxFileSize',d.max_file_size,
                'allowedFormats',d.allowed_formats,'sourceRef',d.source_ref) order by d.label,d.id),'[]')
               from procedure_documents d where d.schema_id=s.id) docs
            from procedures p left join form_schemas s on s.procedure_id=p.id and s.state='PUBLISHED'
            where p.code=? and p.active
            """).param(code).query((r,n)->new Form(new Procedure(r.getString("code"),r.getString("name")),
                r.getObject("id",UUID.class),r.getObject("revision_no",Integer.class),r.getString("source_ref"),
                parse(r.getString("schema_json")),parse(r.getString("docs")))).optional();
    }
}
