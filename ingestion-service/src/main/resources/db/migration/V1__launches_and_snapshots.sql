-- Launches as LL2 describes them, refreshed on every change
CREATE TABLE launch (
    id            uuid PRIMARY KEY,
    name          text        NOT NULL,
    provider      text,
    rocket        text,
    rocket_family text,
    pad           text,
    location_id   integer,
    mission_type  text,
    orbit         text,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

-- One row per observed change to a launch, never updated
CREATE TABLE launch_snapshot (
    id               bigserial PRIMARY KEY,
    launch_id        uuid        NOT NULL REFERENCES launch (id),
    polled_at        timestamptz NOT NULL,
    status           text,
    net              timestamptz,
    net_precision    text,
    window_start     timestamptz,
    window_end       timestamptz,
    fail_reason      text,
    probability      integer,
    weather_concerns text,
    content_hash     text        NOT NULL,
    raw_json         jsonb       NOT NULL
);

CREATE INDEX launch_snapshot_launch_polled_idx ON launch_snapshot (launch_id, polled_at DESC);

-- Standard ShedLock table so scheduled jobs run on one instance at a time
CREATE TABLE shedlock (
    name       varchar(64)  PRIMARY KEY,
    lock_until timestamptz  NOT NULL,
    locked_at  timestamptz  NOT NULL,
    locked_by  varchar(255) NOT NULL
);
