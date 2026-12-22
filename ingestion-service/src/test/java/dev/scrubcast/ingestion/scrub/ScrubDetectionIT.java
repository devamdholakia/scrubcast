package dev.scrubcast.ingestion.scrub;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.scrubcast.ingestion.IntegrationTest;
import dev.scrubcast.ingestion.launch.LaunchPoller;
import dev.scrubcast.ingestion.launch.LaunchUpdateConsumer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

// Stub LL2 -> poller -> SQS -> consumer -> snapshots -> scrub_event
class ScrubDetectionIT extends IntegrationTest {

    @Autowired LaunchPoller poller;
    @Autowired LaunchUpdateConsumer consumer;
    @Autowired ScrubDetector detector;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper json;

    private ObjectNode sample;
    private ObjectNode launch;
    private Instant net;

    @BeforeEach
    void reset() throws IOException {
        jdbc.sql("TRUNCATE launch_alert, scrub_event, forecast_insight, weather_forecast, launch_snapshot, launch").update();
        redis.delete(redis.keys("scrubcast:*"));
        while (consumer.drain(0) > 0) {
            // empty the queue left over from other tests
        }
        try (var in = getClass().getResourceAsStream("/ll2/upcoming-detailed.json")) {
            sample = (ObjectNode) json.readTree(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        launch = (ObjectNode) sample.withArray("results").get(0);
        net = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        launch.put("net", net.toString());
        launch.put("window_start", net.toString());
        launch.put("window_end", net.plus(150, ChronoUnit.MINUTES).toString());
        ((ObjectNode) launch.get("net_precision")).put("abbrev", "MIN");
        ((ObjectNode) launch.get("status")).put("abbrev", "Go");
        pollAndStore();
    }

    @Test
    void weatherScrubIsDetectedWithItsCause() {
        launch.put("net", net.plus(1, ChronoUnit.DAYS).toString());
        addComment(9_000_001, "Scrubbed due to weather. Now targeting tomorrow.");
        pollAndStore();

        var row = jdbc.sql("SELECT cause, cause_source, old_net, delay_hours::text FROM scrub_event")
                .query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|"
                        + rs.getTimestamp(3).toInstant() + "|" + rs.getString(4))
                .single();
        assertThat(row).isEqualTo("WEATHER|Scrubbed due to weather. Now targeting tomorrow.|" + net + "|24.00");
    }

    @Test
    void rerunOverAllSnapshotsAddsNothing() {
        launch.put("net", net.plus(1, ChronoUnit.DAYS).toString());
        pollAndStore();

        assertThat(detector.detectAll()).isZero();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void commentPostedAfterTheScrubFillsInTheCause() {
        launch.put("net", net.plus(1, ChronoUnit.DAYS).toString());
        pollAndStore();
        assertThat(cause()).isEqualTo("UNKNOWN");

        addComment(9_000_002, "Stood down because of a ground system valve issue");
        pollAndStore();

        assertThat(cause()).isEqualTo("TECHNICAL");
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void holdOfMinutesIsNotAScrub() {
        launch.put("net", net.plus(20, ChronoUnit.MINUTES).toString());
        pollAndStore();

        assertThat(count()).isZero();
    }

    @Test
    void slipOfHoursInsideTheWindowIsNotAScrub() {
        launch.put("net", net.plus(2, ChronoUnit.HOURS).toString());
        pollAndStore();

        assertThat(count()).isZero();
    }

    @Test
    void rerunRemovesAnEventTheRuleNoLongerFinds() {
        launch.put("net", net.plus(2, ChronoUnit.HOURS).toString());
        pollAndStore();
        jdbc.sql("""
                INSERT INTO scrub_event (launch_id, detected_at, old_net, new_net, hours_before_old_net, delay_hours, cause)
                SELECT id, now(), :net, :net, 1, 2, 'UNKNOWN' FROM launch WHERE id = :id
                """)
                .param("net", Timestamp.from(net))
                .param("id", UUID.fromString(launch.path("id").asText()))
                .update();

        detector.detectAll();

        assertThat(count()).isZero();
    }

    private void addComment(int id, String comment) {
        var update = launch.withArray("updates").insertObject(0);
        update.put("id", id);
        update.put("comment", comment);
        update.put("created_on", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
    }

    private void pollAndStore() {
        LL2.respond(200, sample.toString());
        redis.delete("scrubcast:ll2:last-success");
        poller.pollIfDue();
        while (consumer.drain(1) > 0) {
            // keep reading until a receive comes back empty
        }
    }

    private String cause() {
        return jdbc.sql("SELECT cause FROM scrub_event").query(String.class).single();
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM scrub_event").query(Long.class).single();
    }
}
