-- Already there when infra/postgres/init.sql ran, needed on any other database
CREATE EXTENSION IF NOT EXISTS vector;

-- Tables for the agent service. The ingestion service owns every migration

-- Past Florida attempts from the Phase 2 dataset, loaded with python -m dataset.load
CREATE TABLE launch_attempt (
    launch_id     uuid        NOT NULL,
    at            timestamptz NOT NULL,
    name          text        NOT NULL,
    site          text        NOT NULL,
    pad           text        NOT NULL,
    provider      text        NOT NULL,
    rocket        text        NOT NULL,
    kind          text        NOT NULL CHECK (kind IN ('flown', 'scrub', 'slip')),
    reason        text        NOT NULL,
    reason_source text        NOT NULL,
    pov_pct       integer,
    PRIMARY KEY (launch_id, at)
);

-- What the LLM read out of a forecast discussion
CREATE TABLE forecast_insight (
    forecast_id bigint      PRIMARY KEY REFERENCES weather_forecast (id),
    created_at  timestamptz NOT NULL DEFAULT now(),
    model       text        NOT NULL,
    status      text        NOT NULL CHECK (status IN ('OK', 'FAILED')),
    insight     jsonb
);

-- One row per LLM call, also the response cache
CREATE TABLE llm_call (
    id            bigserial      PRIMARY KEY,
    created_at    timestamptz    NOT NULL DEFAULT now(),
    purpose       text           NOT NULL,
    model         text           NOT NULL,
    input_hash    char(64)       NOT NULL,
    latency_ms    integer        NOT NULL,
    input_tokens  integer        NOT NULL DEFAULT 0,
    output_tokens integer        NOT NULL DEFAULT 0,
    cost_usd      numeric(12, 8) NOT NULL DEFAULT 0,
    status        text           NOT NULL CHECK (status IN ('OK', 'TOOL_CALL', 'CACHED', 'ERROR')),
    -- Only for OK rows, the text a repeat of the same input gets back
    response      text
);
CREATE INDEX llm_call_cache_idx ON llm_call (input_hash) WHERE status = 'OK';
CREATE INDEX llm_call_created_idx ON llm_call (created_at);

-- Searchable text for the agent. 384 is the size of all-MiniLM-L6-v2 embeddings
CREATE TABLE doc_chunk (
    id          bigserial    PRIMARY KEY,
    source_type text         NOT NULL CHECK (source_type IN ('RULE', 'FORECAST', 'LAUNCH')),
    title       text         NOT NULL,
    source      text         NOT NULL,
    content     text         NOT NULL,
    content_hash char(64)    NOT NULL UNIQUE,
    embedding   vector(384)  NOT NULL
);
