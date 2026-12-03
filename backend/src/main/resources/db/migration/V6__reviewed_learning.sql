-- Captures are explicit opt-ins. Generation alone never creates a review or approval.
INSERT INTO app_settings(key,value) VALUES ('learning',
 '{"reviewEnabled":true,"captureEnabled":false,"examplesEnabled":false,"exportEnabled":true,"trainingEnabled":false}') ON CONFLICT DO NOTHING;
CREATE TABLE learning_cases (
 id uuid PRIMARY KEY, owner_id uuid NOT NULL REFERENCES app_users(id), request_id uuid NOT NULL UNIQUE,
 conversation_id uuid, cache_key char(64) NOT NULL, snapshot jsonb NOT NULL, output jsonb NOT NULL,
 output_schema jsonb, output_format varchar(8) NOT NULL CHECK(output_format IN ('TEXT','JSON')),
 model_version text NOT NULL, prompt_version text NOT NULL,
 benchmark boolean NOT NULL DEFAULT false, held_out boolean NOT NULL DEFAULT false,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX learning_cases_owner_key ON learning_cases(owner_id,cache_key);
CREATE TABLE learning_reviews (
 id uuid PRIMARY KEY, case_id uuid NOT NULL UNIQUE REFERENCES learning_cases(id), owner_id uuid NOT NULL REFERENCES app_users(id),
 kind varchar(10) NOT NULL CHECK(kind IN ('ACCEPT','CORRECT')), status varchar(10) NOT NULL CHECK(status IN ('PENDING','APPROVED','REJECTED','ARCHIVED')),
 revision bigint NOT NULL DEFAULT 1, output jsonb NOT NULL, comment varchar(4000) NOT NULL DEFAULT '',
 shareable boolean NOT NULL DEFAULT false, exportable boolean NOT NULL DEFAULT false,
 scenario_group varchar(200) NOT NULL, embedding vector(384),
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE learning_review_revisions (
 review_id uuid NOT NULL REFERENCES learning_reviews(id), revision bigint NOT NULL, actor_id uuid NOT NULL REFERENCES app_users(id),
 payload jsonb NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(review_id,revision)
);
CREATE TABLE learning_audit (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, actor_id uuid NOT NULL REFERENCES app_users(id),
 action varchar(80) NOT NULL, entity_id uuid, details jsonb NOT NULL DEFAULT '{}', created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE learning_datasets (
 id uuid PRIMARY KEY, name varchar(120) NOT NULL, status varchar(16) NOT NULL DEFAULT 'QUEUED' CHECK(status IN ('QUEUED','RUNNING','COMPLETE','FAILED','REVOKED')),
 manifest jsonb, artifact_path text, error varchar(1000), created_by uuid NOT NULL REFERENCES app_users(id), created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE learning_dataset_members (
 dataset_id uuid NOT NULL REFERENCES learning_datasets(id), review_id uuid NOT NULL, revision bigint NOT NULL,
 scenario_group varchar(200) NOT NULL, split varchar(10) NOT NULL CHECK(split IN ('train','validation','test')), content_hash char(64) NOT NULL,
 example jsonb NOT NULL, PRIMARY KEY(dataset_id,review_id), UNIQUE(dataset_id,content_hash),
 FOREIGN KEY(review_id,revision) REFERENCES learning_review_revisions(review_id,revision)
);
CREATE TABLE learning_jobs (
 id uuid PRIMARY KEY, type varchar(32) NOT NULL, status varchar(16) NOT NULL DEFAULT 'QUEUED' CHECK(status IN ('QUEUED','RUNNING','RETRY','COMPLETE','FAILED')),
 dataset_id uuid REFERENCES learning_datasets(id), payload jsonb NOT NULL DEFAULT '{}', attempts integer NOT NULL DEFAULT 0,
 lease_token uuid, lease_until timestamptz, next_attempt_at timestamptz NOT NULL DEFAULT now(), error varchar(1000),
 created_at timestamptz NOT NULL DEFAULT now(), updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX learning_jobs_claim ON learning_jobs(next_attempt_at) WHERE status IN ('QUEUED','RUNNING','RETRY');
CREATE TABLE learning_model_releases (
 id uuid PRIMARY KEY, job_id uuid REFERENCES learning_jobs(id), dataset_id uuid REFERENCES learning_datasets(id),
 status varchar(16) NOT NULL DEFAULT 'CANDIDATE' CHECK(status IN ('CANDIDATE','VALIDATED','REJECTED','ACTIVE','ROLLED_BACK')),
 artifact_path text, artifact_sha256 char(64), metadata jsonb NOT NULL DEFAULT '{}', created_at timestamptz NOT NULL DEFAULT now()
);
-- DB protection makes the review history and exported member snapshots append-only.
CREATE FUNCTION learning_immutable() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'Learning history is immutable'; END $$;
CREATE TRIGGER learning_revisions_immutable BEFORE UPDATE OR DELETE ON learning_review_revisions FOR EACH ROW EXECUTE FUNCTION learning_immutable();
CREATE TRIGGER learning_audit_immutable BEFORE UPDATE OR DELETE ON learning_audit FOR EACH ROW EXECUTE FUNCTION learning_immutable();
CREATE TRIGGER learning_members_immutable BEFORE UPDATE OR DELETE ON learning_dataset_members FOR EACH ROW EXECUTE FUNCTION learning_immutable();
