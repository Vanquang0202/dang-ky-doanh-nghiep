CREATE FUNCTION guard_schema() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.state <> 'DRAFT' THEN RAISE EXCEPTION 'Expected DRAFT'; END IF;
        RETURN NEW;
    END IF;
    IF TG_OP = 'DELETE' THEN
        IF OLD.state <> 'DRAFT' THEN RAISE EXCEPTION 'Published schema'; END IF;
        RETURN OLD;
    END IF;
    IF OLD.state = 'DRAFT' AND NEW.state IN ('DRAFT','PUBLISHED') THEN
        RETURN NEW;
    END IF;
    IF OLD.state = 'PUBLISHED' AND NEW.state = 'RETIRED'
        AND to_jsonb(NEW) - ARRAY['state','retired_at','version']
          = to_jsonb(OLD) - ARRAY['state','retired_at','version'] THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Immutable schema';
END $$;
CREATE TRIGGER schema_guard BEFORE INSERT OR UPDATE OR DELETE ON form_schemas
    FOR EACH ROW EXECUTE FUNCTION guard_schema();

CREATE FUNCTION guard_document() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    parent_id uuid;
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.schema_id <> OLD.schema_id THEN
        RAISE EXCEPTION 'Cannot move document configuration';
    END IF;
    parent_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.schema_id ELSE NEW.schema_id END;
    PERFORM 1 FROM form_schemas WHERE id = parent_id AND state = 'DRAFT' FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Expected draft schema'; END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER document_guard BEFORE INSERT OR UPDATE OR DELETE ON procedure_documents
    FOR EACH ROW EXECUTE FUNCTION guard_document();

CREATE FUNCTION guard_application() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.owner_id <> OLD.owner_id OR NEW.schema_id <> OLD.schema_id
        OR (OLD.officer_id IS NOT NULL AND NEW.officer_id IS DISTINCT FROM OLD.officer_id) THEN
        RAISE EXCEPTION 'Immutable application assignment';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER application_guard BEFORE UPDATE ON applications
    FOR EACH ROW EXECUTE FUNCTION guard_application();

CREATE FUNCTION guard_attachment() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM applications WHERE id = NEW.app_id
        AND status IN ('DRAFT','SUPPLEMENT_REQUIRED') FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Application not editable'; END IF;
    IF TG_TABLE_NAME = 'attachments' THEN
        PERFORM 1 FROM application_submissions WHERE id = NEW.submission_id
            AND app_id = NEW.app_id AND xmin = pg_current_xact_id()::xid;
        IF NOT FOUND THEN RAISE EXCEPTION 'Submission already frozen'; END IF;
    END IF;
    PERFORM 1 FROM stored_files WHERE id = NEW.file_id AND app_id = NEW.app_id
        AND state = 'READY' AND purge_at IS NULL FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'File unavailable'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER draft_guard BEFORE INSERT ON draft_attachments
    FOR EACH ROW EXECUTE FUNCTION guard_attachment();
CREATE TRIGGER snapshot_guard BEFORE INSERT ON attachments
    FOR EACH ROW EXECUTE FUNCTION guard_attachment();
