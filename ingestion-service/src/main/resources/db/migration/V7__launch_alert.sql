-- One row per alert the agent decided to send, so the same event never alerts twice
CREATE TABLE launch_alert (
    id                bigserial     PRIMARY KEY,
    launch_id         uuid          NOT NULL REFERENCES launch (id),
    kind              text          NOT NULL CHECK (kind IN ('FORECAST', 'ODDS', 'SCRUB', 'BASELINE')),
    -- forecast:<id>, scrub:<id> or odds:<launch>:<n>
    dedupe_key        text          NOT NULL UNIQUE,
    -- When the event became known here: forecast parsed, scrub detected, odds seen moving
    event_at          timestamptz   NOT NULL,
    sent_at           timestamptz,
    -- BASELINE rows only hold the first scrub chance seen, they are never sent
    status            text          NOT NULL CHECK (status IN ('SENT', 'LOGGED', 'FAILED', 'BASELINE')),
    weather_scrub_pct numeric(5, 1),
    message           text
);
CREATE INDEX launch_alert_launch_idx ON launch_alert (launch_id, id);
