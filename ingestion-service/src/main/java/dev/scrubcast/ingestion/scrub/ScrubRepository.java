package dev.scrubcast.ingestion.scrub;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ScrubRepository {

    public record Latest(String rawJson, String failReason) {
    }

    private final JdbcClient jdbc;

    public ScrubRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<ScrubRule.Snapshot> snapshots(UUID launchId) {
        return jdbc.sql("""
                SELECT polled_at, status, net, net_precision, window_end FROM launch_snapshot
                WHERE launch_id = :id ORDER BY polled_at, id
                """)
                .param("id", launchId)
                .query((rs, n) -> new ScrubRule.Snapshot(
                        rs.getTimestamp("polled_at").toInstant(),
                        rs.getString("status"),
                        instant(rs.getTimestamp("net")),
                        rs.getString("net_precision"),
                        instant(rs.getTimestamp("window_end"))))
                .list();
    }

    // Drops events the current rule no longer finds. They are derived from snapshots, so nothing is lost
    public int removeExcept(UUID launchId, Set<Instant> oldNets) {
        var removed = 0;
        var stored = jdbc.sql("SELECT old_net FROM scrub_event WHERE launch_id = :id")
                .param("id", launchId)
                .query(Timestamp.class)
                .list();
        for (var oldNet : stored) {
            if (!oldNets.contains(oldNet.toInstant())) {
                removed += jdbc.sql("DELETE FROM scrub_event WHERE launch_id = :id AND old_net = :oldNet")
                        .param("id", launchId)
                        .param("oldNet", oldNet)
                        .update();
            }
        }
        return removed;
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    // The newest snapshot carries every editor comment posted so far
    public Optional<Latest> latest(UUID launchId) {
        return jdbc.sql("""
                SELECT raw_json::text AS raw, fail_reason FROM launch_snapshot
                WHERE launch_id = :id ORDER BY polled_at DESC, id DESC LIMIT 1
                """)
                .param("id", launchId)
                .query((rs, n) -> new Latest(rs.getString("raw"), rs.getString("fail_reason")))
                .optional();
    }

    public List<UUID> launchesWithSeveralSnapshots() {
        return jdbc.sql("SELECT launch_id FROM launch_snapshot GROUP BY launch_id HAVING count(*) > 1")
                .query(UUID.class)
                .list();
    }

    // One row per launch and old NET. A rerun only fills in a cause that was UNKNOWN. True for a new row
    public boolean save(UUID launchId, ScrubRule.Move move, CauseClassifier.Result cause) {
        return jdbc.sql("""
                INSERT INTO scrub_event (launch_id, detected_at, old_net, new_net, hours_before_old_net,
                    delay_hours, cause, cause_source)
                VALUES (:launchId, :detectedAt, :oldNet, :newNet, :hoursBefore, :delay, :cause, :source)
                ON CONFLICT (launch_id, old_net) DO UPDATE
                    SET cause = EXCLUDED.cause, cause_source = EXCLUDED.cause_source
                    WHERE scrub_event.cause = 'UNKNOWN' AND EXCLUDED.cause <> 'UNKNOWN'
                RETURNING (xmax = 0) AS inserted
                """)
                .param("launchId", launchId)
                .param("detectedAt", Timestamp.from(move.detectedAt()))
                .param("oldNet", Timestamp.from(move.oldNet()))
                .param("newNet", Timestamp.from(move.newNet()))
                .param("hoursBefore", BigDecimal.valueOf(move.hoursBeforeOldNet()))
                .param("delay", BigDecimal.valueOf(move.delayHours()))
                .param("cause", cause.cause().name())
                .param("source", cause.source())
                .query(Boolean.class)
                .optional()
                .orElse(false);
    }
}
