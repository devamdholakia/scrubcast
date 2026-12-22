package dev.scrubcast.ingestion.launch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.scrubcast.ingestion.IntegrationTest;
import dev.scrubcast.ingestion.queue.QueueClient;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

// End to end: stub LL2 -> poller -> SQS (LocalStack) -> consumer -> Postgres
class LaunchIngestionIT extends IntegrationTest {

    @Autowired LaunchPoller poller;
    @Autowired LaunchUpdateConsumer consumer;
    @Autowired LaunchRepository repository;
    @Autowired QueueClient queue;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper json;
    @Autowired MeterRegistry registry;

    private ObjectNode sample;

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
        LL2.respond(200, sample.toString());
    }

    @Test
    void pollStoresOneSnapshotPerLaunch() {
        assertThat(poller.pollIfDue()).isTrue();
        drainAll();

        assertThat(count("launch")).isEqualTo(2);
        assertThat(count("launch_snapshot")).isEqualTo(2);
        var status = jdbc.sql("SELECT status FROM launch_snapshot LIMIT 1").query(String.class).single();
        assertThat(status).isEqualTo("TBD");
    }

    @Test
    void unchangedLaunchesDoNotCreateSnapshots() {
        poller.pollIfDue();
        drainAll();

        forceNextPoll();
        poller.pollIfDue();
        drainAll();

        assertThat(count("launch_snapshot")).isEqualTo(2);
    }

    @Test
    void movedNetCreatesANewSnapshot() {
        poller.pollIfDue();
        drainAll();

        ((ObjectNode) sample.withArray("results").get(0)).put("net", "2027-01-05T14:30:00Z");
        LL2.respond(200, sample.toString());
        forceNextPoll();
        poller.pollIfDue();
        drainAll();

        assertThat(count("launch_snapshot")).isEqualTo(3);
    }

    @Test
    void skipsPollUntilCadenceIsDue() {
        poller.pollIfDue();
        var requests = LL2.requests();

        assertThat(poller.pollIfDue()).isFalse();
        assertThat(LL2.requests()).isEqualTo(requests);
    }

    @Test
    void lastSuccessGaugeComesFromRedisWithoutPolling() {
        var earlier = Instant.now().minus(10, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        redis.opsForValue().set("scrubcast:ll2:last-success", earlier.toString());

        assertThat(poller.pollIfDue()).as("not due yet").isFalse();
        var gauge = registry.get("scrubcast.poll.last.success.seconds").tag("source", "ll2").gauge();
        assertThat(gauge.value()).isEqualTo(earlier.getEpochSecond());
    }

    @Test
    void failedPollWaitsBeforeRetrying() {
        LL2.respond(404, "{\"detail\":\"Not found\"}");

        assertThat(poller.pollIfDue()).isTrue();
        assertThat(redis.hasKey("scrubcast:ll2:last-failure")).isTrue();
        assertThat(poller.pollIfDue()).as("inside the failure backoff").isFalse();
    }

    @Test
    void nextActiveNetIgnoresPlaceholdersAndFlownLaunches() {
        var soon = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        var results = sample.withArray("results");
        var first = (ObjectNode) results.get(0);
        first.put("net", soon.toString());
        ((ObjectNode) first.get("net_precision")).put("abbrev", "MIN");
        var second = (ObjectNode) results.get(1);
        second.put("net", soon.minus(30, ChronoUnit.MINUTES).toString());
        ((ObjectNode) second.get("net_precision")).put("abbrev", "MIN");
        ((ObjectNode) second.get("status")).put("abbrev", "Success");
        LL2.respond(200, sample.toString());

        poller.pollIfDue();
        drainAll();

        assertThat(repository.nextActiveNet(Instant.now())).contains(soon);
    }

    @Test
    void badMessageEndsUpInTheDlq() {
        queue.send("launch-updates", "not json");

        consumer.drain(0);
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            consumer.drain(0);
            assertThat(queue.depth("launch-updates-dlq")).isEqualTo(1);
        });
        assertThat(count("launch_snapshot")).isZero();

        purgeDlq();
    }

    private void drainAll() {
        while (consumer.drain(1) > 0) {
            // keep reading until a receive comes back empty
        }
    }

    private void forceNextPoll() {
        redis.delete("scrubcast:ll2:last-success");
    }

    private void purgeDlq() {
        queue.receive("launch-updates-dlq", 10, 0).forEach(m -> queue.delete("launch-updates-dlq", m));
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
