CREATE DOMAIN nonblank AS text CHECK (btrim(VALUE) <> '');
CREATE TYPE app_status AS ENUM ('DRAFT','SUBMITTED','RECEIVED','UNDER_REVIEW',
    'SUPPLEMENT_REQUIRED','RESUBMITTED','APPROVED','REJECTED');

CREATE TABLE users (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    login nonblank NOT NULL,
    password_hash nonblank NOT NULL,
    full_name nonblank NOT NULL,
    email nonblank,
    phone nonblank,
    active boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now() CHECK (updated_at >= created_at)
);
CREATE UNIQUE INDEX users_login ON users(lower(login));

CREATE TABLE roles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL UNIQUE CHECK (code IN ('CITIZEN','OFFICER','FORM_MANAGER'))
);
CREATE TABLE user_roles (
    user_id uuid REFERENCES users,
    role_id uuid REFERENCES roles,
    PRIMARY KEY (user_id,role_id)
);
CREATE INDEX user_roles_role ON user_roles(role_id);

CREATE TABLE procedures (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code nonblank NOT NULL UNIQUE,
    name nonblank NOT NULL,
    active boolean NOT NULL DEFAULT true
);
CREATE TABLE form_schemas (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    procedure_id uuid NOT NULL REFERENCES procedures,
    revision_no int NOT NULL CHECK (revision_no > 0),
    state text NOT NULL DEFAULT 'DRAFT',
    schema_json jsonb NOT NULL CHECK (jsonb_typeof(schema_json) = 'object'),
    source_ref nonblank NOT NULL,
    created_by uuid NOT NULL REFERENCES users,
    created_at timestamptz NOT NULL DEFAULT now(),
    published_by uuid REFERENCES users,
    published_at timestamptz,
    retired_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (procedure_id,revision_no),
    CHECK (
        (state = 'DRAFT' AND published_by IS NULL AND published_at IS NULL AND retired_at IS NULL)
        OR (published_by IS NOT NULL AND published_at IS NOT NULL AND (
            (state = 'PUBLISHED' AND retired_at IS NULL)
            OR (state = 'RETIRED' AND retired_at IS NOT NULL AND retired_at >= published_at)
        ))
    )
);
CREATE UNIQUE INDEX one_published ON form_schemas(procedure_id) WHERE state = 'PUBLISHED';

CREATE TABLE document_types (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code nonblank NOT NULL UNIQUE,
    name nonblank NOT NULL
);
CREATE TABLE procedure_documents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    schema_id uuid NOT NULL REFERENCES form_schemas,
    type_id uuid NOT NULL REFERENCES document_types,
    label nonblank NOT NULL,
    mode text NOT NULL CHECK (mode IN ('REQUIRED','OPTIONAL','CONDITIONAL')),
    condition_json jsonb,
    min_files int NOT NULL CHECK (min_files >= 0),
    max_files int NOT NULL CHECK (max_files > 0 AND max_files >= min_files),
    max_file_size bigint NOT NULL CHECK (max_file_size > 0),
    allowed_formats text[] NOT NULL CHECK (cardinality(allowed_formats) > 0
        AND array_ndims(allowed_formats) = 1 AND array_position(allowed_formats,NULL) IS NULL
        AND '' <> ALL(allowed_formats)),
    source_ref nonblank NOT NULL,
    UNIQUE (schema_id,type_id),
    UNIQUE (id,schema_id),
    CHECK ((mode = 'OPTIONAL') = (min_files = 0)),
    CHECK ((mode = 'CONDITIONAL') = (condition_json IS NOT NULL)),
    CHECK (jsonb_typeof(condition_json) = 'object')
);
CREATE INDEX documents_type ON procedure_documents(type_id);

CREATE TABLE applications (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code nonblank NOT NULL UNIQUE,
    owner_id uuid NOT NULL REFERENCES users,
    officer_id uuid REFERENCES users,
    schema_id uuid NOT NULL REFERENCES form_schemas,
    enterprise_name nonblank,
    status app_status NOT NULL DEFAULT 'DRAFT',
    draft_data jsonb,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now() CHECK (updated_at >= created_at),
    UNIQUE (id,schema_id),
    CHECK ((officer_id IS NULL) = (status IN ('DRAFT','SUBMITTED'))),
    CHECK ((draft_data IS NOT NULL) = (status IN ('DRAFT','SUPPLEMENT_REQUIRED'))),
    CHECK (jsonb_typeof(draft_data) = 'object')
);
CREATE INDEX apps_name ON applications(lower(enterprise_name) text_pattern_ops);
CREATE INDEX apps_owner ON applications(owner_id,updated_at DESC,id DESC);
CREATE INDEX apps_queue ON applications(status,updated_at,id);
CREATE INDEX apps_officer ON applications(officer_id,status,updated_at,id);
CREATE INDEX apps_schema ON applications(schema_id,status);

CREATE TABLE application_submissions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    app_id uuid NOT NULL REFERENCES applications,
    round_no int NOT NULL CHECK (round_no > 0),
    data jsonb NOT NULL CHECK (jsonb_typeof(data) = 'object'),
    submitted_by uuid NOT NULL REFERENCES users,
    submitted_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (app_id,round_no),
    UNIQUE (id,app_id)
);

CREATE TABLE stored_files (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    app_id uuid NOT NULL REFERENCES applications,
    object_key nonblank NOT NULL UNIQUE,
    original_name nonblank NOT NULL,
    media_type nonblank NOT NULL,
    size_bytes bigint NOT NULL CHECK (size_bytes > 0),
    sha256 text NOT NULL CHECK (sha256 ~ '^[0-9a-fA-F]{64}$'),
    state text NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','READY','FAILED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    attempts int NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    next_attempt_at timestamptz,
    lease_until timestamptz,
    purge_at timestamptz,
    deleted_at timestamptz,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    UNIQUE (id,app_id),
    CHECK (deleted_at IS NULL OR (purge_at IS NOT NULL AND state = 'FAILED'))
);
CREATE INDEX files_app ON stored_files(app_id,state);
CREATE INDEX files_job ON stored_files(next_attempt_at,id)
    WHERE deleted_at IS NULL AND next_attempt_at IS NOT NULL;

CREATE TABLE draft_attachments (
    app_id uuid NOT NULL,
    schema_id uuid NOT NULL,
    document_id uuid NOT NULL,
    file_id uuid NOT NULL,
    PRIMARY KEY (app_id,document_id,file_id),
    FOREIGN KEY (app_id,schema_id) REFERENCES applications(id,schema_id),
    FOREIGN KEY (document_id,schema_id) REFERENCES procedure_documents(id,schema_id),
    FOREIGN KEY (file_id,app_id) REFERENCES stored_files(id,app_id)
);
CREATE INDEX draft_attachments_file ON draft_attachments(file_id);

CREATE TABLE attachments (
    submission_id uuid NOT NULL,
    app_id uuid NOT NULL,
    schema_id uuid NOT NULL,
    document_id uuid NOT NULL,
    file_id uuid NOT NULL,
    PRIMARY KEY (submission_id,document_id,file_id),
    FOREIGN KEY (submission_id,app_id) REFERENCES application_submissions(id,app_id),
    FOREIGN KEY (app_id,schema_id) REFERENCES applications(id,schema_id),
    FOREIGN KEY (document_id,schema_id) REFERENCES procedure_documents(id,schema_id),
    FOREIGN KEY (file_id,app_id) REFERENCES stored_files(id,app_id)
);
CREATE INDEX attachments_file ON attachments(file_id);

CREATE TABLE application_status_history (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    app_id uuid NOT NULL REFERENCES applications,
    submission_id uuid,
    actor_id uuid NOT NULL REFERENCES users,
    action text NOT NULL,
    from_status app_status,
    to_status app_status NOT NULL,
    reason nonblank,
    occurred_at timestamptz NOT NULL DEFAULT now(),
    app_version bigint NOT NULL CHECK (app_version >= 0),
    UNIQUE (app_id,app_version),
    FOREIGN KEY (submission_id,app_id) REFERENCES application_submissions(id,app_id),
    CHECK (action NOT IN ('SUPPLEMENT','REJECT') OR reason IS NOT NULL),
    CHECK (
        (action = 'CREATE' AND app_version = 0 AND from_status IS NULL
            AND submission_id IS NULL AND to_status = 'DRAFT')
        OR (from_status IS NOT NULL AND submission_id IS NOT NULL AND app_version > 0 AND
            (action,from_status,to_status) IN (
                ('SUBMIT','DRAFT','SUBMITTED'),
                ('RECEIVE','SUBMITTED','RECEIVED'),
                ('REVIEW','RECEIVED','UNDER_REVIEW'),
                ('REVIEW','RESUBMITTED','UNDER_REVIEW'),
                ('APPROVE','UNDER_REVIEW','APPROVED'),
                ('REJECT','UNDER_REVIEW','REJECTED'),
                ('SUPPLEMENT','UNDER_REVIEW','SUPPLEMENT_REQUIRED'),
                ('RESUBMIT','SUPPLEMENT_REQUIRED','RESUBMITTED')
            ))
    )
);
CREATE INDEX history_submission ON application_status_history(submission_id);

CREATE TABLE application_results (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    app_id uuid NOT NULL UNIQUE REFERENCES applications,
    submission_id uuid NOT NULL UNIQUE,
    decision app_status NOT NULL CHECK (decision IN ('APPROVED','REJECTED')),
    message nonblank NOT NULL,
    decided_by uuid NOT NULL REFERENCES users,
    decided_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (submission_id,app_id) REFERENCES application_submissions(id,app_id)
);
