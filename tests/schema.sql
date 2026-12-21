\set ON_ERROR_STOP on
BEGIN;
DO $$
DECLARE
    person uuid;
    form_id uuid;
    doc_id uuid;
    kind uuid;
    app uuid;
    other_app uuid;
    stored uuid;
    submission uuid;
BEGIN
    INSERT INTO users(login,password_hash,full_name) VALUES ('smoke-' || gen_random_uuid(),'dummy','Test')
        RETURNING id INTO person;
    INSERT INTO form_schemas(procedure_id,revision_no,schema_json,source_ref,created_by)
        SELECT id, 2000000000, '{}','TEST', person FROM procedures WHERE code='P04'
        RETURNING id INTO form_id;
    INSERT INTO document_types(code,name) VALUES ('test-' || gen_random_uuid(),'Test') RETURNING id INTO kind;
    INSERT INTO procedure_documents(schema_id,type_id,label,mode,min_files,max_files,max_file_size,allowed_formats,source_ref)
        VALUES (form_id,kind,'Test','REQUIRED',1,2,1024,ARRAY['application/pdf'],'TEST')
        RETURNING id INTO doc_id;
    BEGIN
        UPDATE procedure_documents SET min_files=3 WHERE id=doc_id;
        RAISE EXCEPTION 'Invalid file count accepted';
    EXCEPTION WHEN check_violation THEN RAISE NOTICE 'Rejected min_files > max_files';
    END;
    UPDATE form_schemas SET state='PUBLISHED', published_by=person, published_at=now() WHERE id=form_id;
    BEGIN
        UPDATE procedure_documents SET label='Changed' WHERE id=doc_id;
        RAISE EXCEPTION 'Published document changed';
    EXCEPTION WHEN raise_exception THEN
        IF SQLERRM <> 'Expected draft schema' THEN RAISE; END IF;
        RAISE NOTICE 'Published configuration is immutable';
    END;
    INSERT INTO applications(code,owner_id,schema_id,draft_data)
        VALUES (gen_random_uuid()::text,person,form_id,'{}') RETURNING id INTO app;
    INSERT INTO applications(code,owner_id,schema_id,draft_data)
        VALUES (gen_random_uuid()::text,person,form_id,'{}') RETURNING id INTO other_app;
    INSERT INTO stored_files(app_id,object_key,original_name,media_type,size_bytes,sha256,state)
        VALUES (app,gen_random_uuid()::text,'test.pdf','application/pdf',10,repeat('a',64),'READY')
        RETURNING id INTO stored;
    BEGIN
        INSERT INTO draft_attachments VALUES (other_app,form_id,doc_id,stored);
        RAISE EXCEPTION 'Cross-application attachment accepted';
    EXCEPTION WHEN raise_exception THEN
        IF SQLERRM <> 'File unavailable' THEN RAISE; END IF;
        RAISE NOTICE 'Cross-application attachment blocked';
    END;
    INSERT INTO application_submissions(app_id,round_no,data,submitted_by)
        VALUES (app,1,'{}',person) RETURNING id INTO submission;
    INSERT INTO attachments VALUES (submission,app,form_id,doc_id,stored);
    RAISE NOTICE 'Attachment for current submission accepted';
    IF has_table_privilege('officer_api','attachments','UPDATE')
        OR has_table_privilege('citizen_api','application_submissions','DELETE') THEN
        RAISE EXCEPTION 'Unexpected write privileges';
    END IF;
    RAISE NOTICE 'Checked runtime snapshot privileges';
END $$;
ROLLBACK;
