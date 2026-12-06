package dev.scrubcast.ingestion.launch;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LaunchRepository {

    // A launch this long past its NET without a final status still counts as close
    private static final Duration PENDING_GRACE = Duration.ofHours(6);

    private final JdbcClient jdbc;

    public LaunchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // Also locks the launch row, so concurrent consumers of the same launch take turns
    public void upsert(LaunchInfo launch) {
        jdbc.sql("""
                INSERT INTO launch (id, name, provider, rocket, rocket_family, pad, location_id, mission_type, orbit)
                VALUES (:id, :name, :provider, :rocket, :rocketFamily, :pad, :locationId, :missionType, :orbit)
                ON CONFLICT (id) DO UPDATE SET
                    name = EXCLUDED.name, provider = EXCLUDED.provider, rocket = EXCLUDED.rocket,
                    rocket_family = EXCLUDED.rocket_family, pad = EXCLUDED.pad,
                    location_id = EXCLUDED.location_id, mission_type = EXCLUDED.mission_type,
                    orbit = EXCLUDED.orbit, updated_at = now()
                """)
                .paramSource(launch)
                .update();
    }

    public Optional<String> latestHash(UUID launchId) {
        return jdbc.sql("""
                SELECT content_hash FROM launch_snapshot
                WHERE launch_id = :id ORDER BY polled_at DESC, id DESC LIMIT 1
                """)
                .param("id", launchId)
                .query(String.class)
                .optional();
    }

    public void insertSnapshot(ParsedLaunch launch, Instant polledAt) {
        var state = launch.state();
        jdbc.sql("""
                INSERT INTO launch_snapshot (launch_id, polled_at, status, net, net_precision, window_start,
                    window_end, fail_reason, probability, weather_concerns, content_hash, raw_json)
                VALUES (:launchId, :polledAt, :status, :net, :netPrecision, :windowStart,
                    :windowEnd, :failReason, :probability, :weatherConcerns, :hash, CAST(:raw AS jsonb))
                """)
                .param("launchId", launch.info().id())
                .param("polledAt", ts(polledAt))
                .param("status", state.status())
                .param("net", ts(state.net()))
                .param("netPrecision", state.netPrecision())
                .param("windowStart", ts(state.windowStart()))
                .param("windowEnd", ts(state.windowEnd()))
                .param("failReason", state.failReason())
                .param("probability", state.probability())
                .param("weatherConcerns", state.weatherConcerns())
                .param("hash", launch.contentHash())
                .param("raw", launch.rawJson())
                .update();
    }

    // Earliest NET among launches that haven't flown yet and have a real time, not a placeholder
    public Optional<Instant> nextActiveNet(Instant now) {
        return jdbc.sql("""
                SELECT net FROM (
                    SELECT DISTINCT ON (launch_id) net, net_precision, status
                    FROM launch_snapshot
                    ORDER BY launch_id, polled_at DESC, id DESC
                ) latest
                WHERE net > :after
                  AND net_precision IN ('SEC', 'MIN', 'HR')
                  AND status NOT IN ('Success', 'Failure', 'Partial Failure')
                ORDER BY net
                LIMIT 1
                """)
                .param("after", ts(now.minus(PENDING_GRACE)))
                .query(Timestamp.class)
                .optional()
                .map(Timestamp::toInstant);
    }

    private static Timestamp ts(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}
