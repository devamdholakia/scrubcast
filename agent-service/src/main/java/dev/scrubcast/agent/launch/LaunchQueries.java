package dev.scrubcast.agent.launch;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// Read only. The ingestion service writes these tables
@Repository
public class LaunchQueries {

    // The newest snapshot holds the current schedule
    private static final String CURRENT = """
            SELECT l.id, l.name, l.provider, l.rocket, l.pad, l.location_id, s.status, s.net, s.net_precision,
                   s.window_start, s.window_end, s.probability, s.weather_concerns, s.polled_at,
                   s.raw_json #>> '{pad,location,name}' AS site,
                   s.raw_json #>> '{mission,description}' AS mission
            FROM launch l
            JOIN LATERAL (SELECT * FROM launch_snapshot WHERE launch_id = l.id
                          ORDER BY polled_at DESC, id DESC LIMIT 1) s ON true
            """;

    private final JdbcClient jdbc;

    public LaunchQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record LaunchRow(UUID id, String name, String provider, String rocket, String pad, Integer locationId,
            String status, OffsetDateTime net, String netPrecision, OffsetDateTime windowStart,
            OffsetDateTime windowEnd, Integer probability, String weatherConcerns, OffsetDateTime polledAt,
            String site, String mission) {

        public boolean inFlorida() {
            return locationId != null && (locationId == 12 || locationId == 27);
        }
    }

    public record ForecastRow(long id, String fileName, OffsetDateTime issuedAt, OffsetDateTime validStart,
            OffsetDateTime validEnd, Integer povPrimary, Integer pov24h, List<String> primaryConcerns,
            Integer liftoffWindMinMph, Integer liftoffWindMaxMph, String boosterRecoveryRisk, String discussion,
            String insight) {}

    public record ScrubRow(OffsetDateTime oldNet, OffsetDateTime newNet, String cause) {}

    public record AttemptRow(String name, String rocket, String pad, OffsetDateTime at, String kind, String reason,
            Integer povPct) {}

    public record HistoryCounts(int flown, int weatherScrubs, int otherScrubs, int unknownScrubs, int delays) {}

    public List<LaunchRow> upcoming(OffsetDateTime from, OffsetDateTime to) {
        return jdbc.sql(CURRENT + " WHERE s.net BETWEEN :from AND :to ORDER BY s.net LIMIT 25")
                .param("from", from).param("to", to).query(LaunchRow.class).list();
    }

    public Optional<LaunchRow> launch(UUID id) {
        return jdbc.sql(CURRENT + " WHERE l.id = :id").param("id", id).query(LaunchRow.class).optional();
    }

    // Newest first
    public List<ForecastRow> forecasts(UUID launchId) {
        return jdbc.sql("""
                SELECT f.id, f.file_name, f.issued_at, f.valid_start, f.valid_end, f.pov_primary,
                       f.pov_24h AS pov24h, f.primary_concerns, f.liftoff_wind_min_mph, f.liftoff_wind_max_mph,
                       f.booster_recovery_risk, f.discussion, i.insight::text AS insight
                FROM weather_forecast f LEFT JOIN forecast_insight i ON i.forecast_id = f.id AND i.status = 'OK'
                WHERE f.launch_id = :id AND f.parse_status IN ('OK', 'PARTIAL')
                ORDER BY f.issued_at DESC NULLS LAST""")
                .param("id", launchId)
                .query((rs, n) -> new ForecastRow(rs.getLong("id"), rs.getString("file_name"),
                        rs.getObject("issued_at", OffsetDateTime.class), rs.getObject("valid_start", OffsetDateTime.class),
                        rs.getObject("valid_end", OffsetDateTime.class), rs.getObject("pov_primary", Integer.class),
                        rs.getObject("pov24h", Integer.class),
                        rs.getArray("primary_concerns") == null ? List.of()
                                : List.of((String[]) rs.getArray("primary_concerns").getArray()),
                        rs.getObject("liftoff_wind_min_mph", Integer.class),
                        rs.getObject("liftoff_wind_max_mph", Integer.class), rs.getString("booster_recovery_risk"),
                        rs.getString("discussion"), rs.getString("insight")))
                .list();
    }

    public List<ScrubRow> scrubs(UUID launchId) {
        return jdbc.sql("SELECT old_net, new_net, cause FROM scrub_event WHERE launch_id = :id ORDER BY old_net")
                .param("id", launchId).query(ScrubRow.class).list();
    }

    // The last chance of good weather LL2 showed before liftoff, later values can be edited after the fact
    public Optional<Integer> goPercentBeforeLiftoff(UUID launchId) {
        return jdbc.sql("""
                SELECT probability FROM launch_snapshot
                WHERE launch_id = :id AND probability BETWEEN 0 AND 100 AND polled_at < net
                ORDER BY polled_at DESC LIMIT 1""")
                .param("id", launchId).query(Integer.class).optional();
    }

    private static final String HISTORY_FILTER = """
             FROM launch_attempt
             WHERE (:rocket::text IS NULL OR rocket ILIKE '%' || :rocket || '%')
               AND (:pad::text IS NULL OR pad ~* ('(^|[^0-9])' || :pad || '$'))
               -- Every word of the name, so "Cygnus NG-25" finds "Cygnus CRS-2 NG-25"
               AND (:name::text IS NULL OR NOT EXISTS (
                     SELECT 1 FROM regexp_split_to_table(:name, '\\s+') AS word
                     WHERE word <> '' AND launch_attempt.name NOT ILIKE '%' || word || '%'))
            """;

    public HistoryCounts historyCounts(String rocket, String pad, String name) {
        return jdbc.sql("""
                SELECT count(*) FILTER (WHERE kind = 'flown') AS flown,
                       count(*) FILTER (WHERE kind = 'scrub' AND reason = 'launch_weather') AS weather_scrubs,
                       count(*) FILTER (WHERE kind = 'scrub' AND reason NOT IN ('launch_weather', 'unknown')) AS other_scrubs,
                       count(*) FILTER (WHERE kind = 'scrub' AND reason = 'unknown') AS unknown_scrubs,
                       count(*) FILTER (WHERE kind = 'slip') AS delays
                """ + HISTORY_FILTER)
                .param("rocket", rocket).param("pad", pad).param("name", name).query(HistoryCounts.class).single();
    }

    public List<AttemptRow> recentAttempts(String rocket, String pad, String name, int limit) {
        return jdbc.sql("SELECT name, rocket, pad, at, kind, reason, pov_pct " + HISTORY_FILTER
                        + " ORDER BY at DESC LIMIT :limit")
                .param("rocket", rocket).param("pad", pad).param("name", name).param("limit", limit)
                .query(AttemptRow.class).list();
    }
}
