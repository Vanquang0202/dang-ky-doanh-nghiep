CREATE ROLE citizen_api LOGIN PASSWORD '${citizenpassword}';
CREATE ROLE officer_api LOGIN PASSWORD '${officerpassword}';
GRANT USAGE ON SCHEMA public TO citizen_api, officer_api;
GRANT SELECT ON users, roles, user_roles, procedures, form_schemas, document_types,
    procedure_documents, applications, application_submissions, stored_files,
    attachments, application_status_history, application_results TO citizen_api, officer_api;
GRANT SELECT, INSERT, DELETE ON draft_attachments TO citizen_api;
GRANT INSERT ON applications, application_submissions, stored_files, attachments TO citizen_api;
GRANT INSERT ON application_status_history TO citizen_api, officer_api;
GRANT UPDATE (status, draft_data, updated_at, version, enterprise_name)
    ON applications TO citizen_api;
GRANT UPDATE (state, attempts, next_attempt_at, lease_until, purge_at, deleted_at, version)
    ON stored_files TO citizen_api;
GRANT INSERT, UPDATE, DELETE ON form_schemas, procedure_documents TO officer_api;
GRANT INSERT ON application_results, draft_attachments TO officer_api;
GRANT UPDATE (officer_id, status, draft_data, updated_at, version) ON applications TO officer_api;
GRANT UPDATE (version) ON stored_files TO officer_api;
