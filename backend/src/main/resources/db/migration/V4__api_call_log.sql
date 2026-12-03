CREATE TABLE api_calls (
    id uuid PRIMARY KEY,
    started_at timestamptz NOT NULL DEFAULT now(),
    method varchar(16) NOT NULL,
    path varchar(2048) NOT NULL,
    http_status integer,
    outcome varchar(16) NOT NULL DEFAULT 'RUNNING',
    duration_ms bigint,
    request_body text NOT NULL DEFAULT '',
    response_body text NOT NULL DEFAULT '',
    request_truncated boolean NOT NULL DEFAULT false,
    response_truncated boolean NOT NULL DEFAULT false,
    response_type varchar(160) NOT NULL DEFAULT ''
);
CREATE INDEX api_calls_recent ON api_calls(started_at DESC,id DESC);
CREATE INDEX api_calls_outcome ON api_calls(outcome,started_at DESC,id DESC);
