CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE knowledge_sources (
    id uuid PRIMARY KEY,
    url text NOT NULL UNIQUE,
    final_url text NOT NULL,
    title varchar(500) NOT NULL,
    content text NOT NULL,
    content_hash varchar(64) NOT NULL,
    version bigint NOT NULL DEFAULT 1,
    retrieved_at timestamptz NOT NULL,
    embedding_model varchar(100),
    embedding_dimensions integer,
    embedding_status varchar(30) NOT NULL DEFAULT 'PENDING',
    CHECK (embedding_dimensions IS NULL OR embedding_dimensions = 384)
);

CREATE TABLE knowledge_chunks (
    id uuid PRIMARY KEY,
    source_id uuid NOT NULL REFERENCES knowledge_sources(id) ON DELETE CASCADE,
    ordinal integer NOT NULL,
    passage text NOT NULL,
    search_vector tsvector GENERATED ALWAYS AS (to_tsvector('english', passage)) STORED,
    embedding vector(384),
    embedding_model varchar(100),
    embedding_dimensions integer,
    UNIQUE (source_id, ordinal),
    CHECK ((embedding IS NULL AND embedding_model IS NULL AND embedding_dimensions IS NULL)
        OR (embedding IS NOT NULL AND embedding_model = 'bge-small-en-v1.5' AND embedding_dimensions = 384))
);
CREATE INDEX knowledge_chunks_text_idx ON knowledge_chunks USING gin(search_vector);
CREATE INDEX knowledge_chunks_source_idx ON knowledge_chunks(source_id);
CREATE INDEX knowledge_chunks_embedding_idx ON knowledge_chunks USING hnsw (embedding vector_cosine_ops);

CREATE TABLE knowledge_jobs (
    id uuid PRIMARY KEY,
    url text NOT NULL,
    status varchar(30) NOT NULL DEFAULT 'QUEUED',
    attempts integer NOT NULL DEFAULT 0,
    error varchar(1000),
    source_id uuid REFERENCES knowledge_sources(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    lease_token uuid,
    lease_until timestamptz,
    CHECK (status IN ('QUEUED', 'RUNNING', 'RETRY', 'EMBEDDING_PENDING', 'COMPLETE', 'FAILED'))
);
CREATE UNIQUE INDEX knowledge_jobs_active_url_idx ON knowledge_jobs(url)
    WHERE status NOT IN ('COMPLETE','FAILED');
CREATE INDEX knowledge_jobs_claim_idx ON knowledge_jobs(next_attempt_at, created_at)
    WHERE status NOT IN ('COMPLETE','FAILED');
