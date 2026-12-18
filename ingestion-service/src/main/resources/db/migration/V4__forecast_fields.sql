-- Fields the PDF parser fills in. The launch day gets columns, both days stay complete in parsed
ALTER TABLE weather_forecast
    ADD COLUMN mission               text,
    ADD COLUMN issued_at             timestamptz,
    ADD COLUMN valid_start           timestamptz,
    ADD COLUMN valid_end             timestamptz,
    ADD COLUMN backup_valid_start    timestamptz,
    ADD COLUMN backup_valid_end      timestamptz,
    ADD COLUMN pov_primary           integer,
    ADD COLUMN pov_24h               integer,
    ADD COLUMN primary_concerns      text[],
    ADD COLUMN concerns_24h          text[],
    ADD COLUMN liftoff_wind_dir      integer,
    ADD COLUMN liftoff_wind_min_mph  integer,
    ADD COLUMN liftoff_wind_max_mph  integer,
    ADD COLUMN cloud_layers          jsonb,
    ADD COLUMN booster_recovery_risk text,
    ADD COLUMN solar_activity        text,
    ADD COLUMN discussion            text,
    ADD COLUMN parsed                jsonb,
    ADD COLUMN parse_missing         text[],
    ADD COLUMN parse_error           text,
    ADD COLUMN parsed_at             timestamptz;

ALTER TABLE weather_forecast
    ADD CONSTRAINT weather_forecast_parse_status_check
    CHECK (parse_status IN ('PENDING', 'OK', 'PARTIAL', 'FAILED'));
