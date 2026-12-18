-- Hourly model forecasts for a launch site, one row per poll and forecast hour
CREATE TABLE weather_obs (
    id              bigserial    PRIMARY KEY,
    source          text         NOT NULL,
    location        text         NOT NULL,
    observed_at     timestamptz  NOT NULL,
    forecast_for    timestamptz  NOT NULL,
    temp_f          numeric(5,1),
    cloud_cover_pct integer,
    precip_prob     integer,
    cape            numeric(7,1),
    wind_mph        numeric(5,1),
    gust_mph        numeric(5,1),
    raw             jsonb        NOT NULL,
    UNIQUE (source, location, observed_at, forecast_for)
);

CREATE INDEX weather_obs_location_for_idx ON weather_obs (location, forecast_for);
