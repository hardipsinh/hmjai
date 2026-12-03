-- Public page content is immutable; review state is versioned independently.
CREATE TABLE web_sources (
 id uuid PRIMARY KEY, canonical_url varchar(2048) NOT NULL UNIQUE,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE web_revisions (
 id uuid PRIMARY KEY, source_id uuid NOT NULL REFERENCES web_sources(id),
 title varchar(500) NOT NULL, content text NOT NULL CHECK(octet_length(content)<=1048576),
 content_hash char(64) NOT NULL, retrieved_at timestamptz NOT NULL,
 status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED','REVOKED','EXPIRED')),
 version bigint NOT NULL DEFAULT 1, expires_at timestamptz NOT NULL DEFAULT now()+interval '7 days',
 search_vector tsvector GENERATED ALWAYS AS (to_tsvector('english',content)) STORED,
 UNIQUE(source_id,content_hash)
);
CREATE INDEX web_revisions_status ON web_revisions(status,retrieved_at DESC);
CREATE INDEX web_revisions_search ON web_revisions USING gin(search_vector);
CREATE TABLE web_revision_origins (
 revision_id uuid NOT NULL REFERENCES web_revisions(id), owner_id uuid NOT NULL REFERENCES app_users(id),
 conversation_id uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(revision_id,owner_id,conversation_id)
);
CREATE INDEX web_origins_context ON web_revision_origins(owner_id,conversation_id,revision_id);
CREATE TABLE web_review_audit (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, revision_id uuid NOT NULL REFERENCES web_revisions(id),
 actor_id uuid NOT NULL REFERENCES app_users(id), action varchar(16) NOT NULL,
 previous_status varchar(16) NOT NULL, status varchar(16) NOT NULL, version bigint NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(revision_id,version)
);
CREATE TRIGGER web_review_audit_immutable BEFORE UPDATE OR DELETE ON web_review_audit
 FOR EACH ROW EXECUTE FUNCTION learning_immutable();
CREATE FUNCTION web_revision_content_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.id<>OLD.id OR NEW.source_id<>OLD.source_id OR NEW.title<>OLD.title OR NEW.content<>OLD.content
 OR NEW.content_hash<>OLD.content_hash OR NEW.retrieved_at<>OLD.retrieved_at THEN
  RAISE EXCEPTION 'Public web revision content is immutable';
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER web_revision_content_immutable BEFORE UPDATE ON web_revisions
 FOR EACH ROW EXECUTE FUNCTION web_revision_content_immutable();
ALTER TABLE knowledge_sources ADD COLUMN web_revision_id uuid UNIQUE REFERENCES web_revisions(id);
CREATE TABLE web_answer_sources (
 request_id uuid NOT NULL, cache_key char(64), revision_id uuid NOT NULL REFERENCES web_revisions(id),
 owner_id uuid NOT NULL REFERENCES app_users(id), conversation_id uuid NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(request_id,revision_id)
);
CREATE INDEX web_answer_sources_cache ON web_answer_sources(cache_key);
CREATE INDEX web_answer_sources_revision ON web_answer_sources(revision_id,cache_key);
CREATE TABLE web_dependency_epoch (id integer PRIMARY KEY CHECK(id=1), version bigint NOT NULL DEFAULT 1);
INSERT INTO web_dependency_epoch(id) VALUES(1);
