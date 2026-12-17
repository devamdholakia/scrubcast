-- One row per archived 45th WS forecast PDF. The PDF itself lives in S3 under its sha256
-- The parser (Phase 1b) adds the forecast fields and fills them in later
CREATE TABLE weather_forecast (
    id           bigserial PRIMARY KEY,
    pdf_sha256   char(64)    NOT NULL UNIQUE,
    pdf_s3_key   text        NOT NULL,
    file_name    text        NOT NULL,
    source       text        NOT NULL,
    source_url   text,
    archived_at  timestamptz NOT NULL,
    recorded_at  timestamptz NOT NULL DEFAULT now(),
    launch_id    uuid REFERENCES launch (id),
    parse_status text        NOT NULL DEFAULT 'PENDING'
);
