-- A launch whose NET moved later close to liftoff. Built from snapshots, safe to rebuild any time
CREATE TABLE scrub_event (
    id                   bigserial    PRIMARY KEY,
    launch_id            uuid         NOT NULL REFERENCES launch (id),
    detected_at          timestamptz  NOT NULL,
    old_net              timestamptz  NOT NULL,
    new_net              timestamptz  NOT NULL,
    hours_before_old_net numeric(8,2) NOT NULL,
    delay_hours          numeric(8,2) NOT NULL,
    cause                text         NOT NULL
        CHECK (cause IN ('WEATHER', 'TECHNICAL', 'RANGE', 'RECOVERY', 'UNKNOWN')),
    cause_source         text,
    UNIQUE (launch_id, old_net)
);
