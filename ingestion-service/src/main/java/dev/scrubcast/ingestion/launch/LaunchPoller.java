package dev.scrubcast.ingestion.launch;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.alert.Alerter;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import dev.scrubcast.ingestion.queue.QueueClient;
import dev.scrubcast.ingestion.queue.QueueProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Polls LL2 on an adaptive cadence and puts each tracked launch on the launch-updates queue
@Component
public class LaunchPoller {

    private static final Logger log = LoggerFactory.getLogger(LaunchPoller.class);
    private static final String SOURCE = "ll2";
    static final Duration RETRY_AFTER_FAILURE = Duration.ofMinutes(5);

    private final Ll2Client client;
    private final Ll2PollState state;
    private final LaunchRepository repository;
    private final QueueClient queue;
    private final String queueName;
    private final ObjectMapper json;
    private final IngestionMetrics metrics;
    private final Clock clock;
    private final Alerter alerter;

    public LaunchPoller(Ll2Client client, Ll2PollState state, LaunchRepository repository, QueueClient queue,
            QueueProperties queues, ObjectMapper json, IngestionMetrics metrics, Clock clock,
            Alerter alerter) {
        this.client = client;
        this.state = state;
        this.repository = repository;
        this.queue = queue;
        this.queueName = queues.launchUpdates();
        this.json = json;
        this.metrics = metrics;
        this.clock = clock;
        this.alerter = alerter;
    }

    // Ticks every minute and only calls LL2 when the cadence says a poll is due
    @Scheduled(fixedDelay = 60_000, initialDelay = 10_000)
    @SchedulerLock(name = "launchPoller", lockAtMostFor = "5m")
    public void tick() {
        pollIfDue();
    }

    public boolean pollIfDue() {
        var now = clock.instant();
        var interval = PollCadence.intervalFor(now, repository.nextActiveNet(now));
        metrics.expectedInterval(SOURCE, interval);
        state.lastSuccess().ifPresent(at -> metrics.lastSuccess(SOURCE, at));

        var waitingOnSuccess = state.lastSuccess().filter(t -> t.plus(interval).isAfter(now)).isPresent();
        var waitingOnFailure = state.lastFailure().filter(t -> t.plus(RETRY_AFTER_FAILURE).isAfter(now)).isPresent();
        if (waitingOnSuccess || waitingOnFailure) {
            return false;
        }
        poll(now);
        return true;
    }

    private void poll(Instant now) {
        var sample = metrics.startPoll();
        try {
            var body = client.fetchUpcoming(now);
            var published = publish(body, now);
            state.recordSuccess(now, body);
            metrics.pollSucceeded(SOURCE, sample, now);
            log.info("LL2 poll ok, {} launches queued", published);
        } catch (Exception e) {
            state.recordFailure(now);
            metrics.pollFailed(SOURCE, sample);
            log.warn("LL2 poll failed, retrying in {}: {}", RETRY_AFTER_FAILURE, e.toString());
            alerter.send("source-ll2", "LL2 poll failed, retrying in %s: %s".formatted(RETRY_AFTER_FAILURE, e.getMessage()));
        }
    }

    private int publish(String body, Instant polledAt) throws Exception {
        var root = json.readTree(body);
        var results = root.path("results");
        if (!results.isArray()) {
            throw new IllegalStateException("LL2 response has no results array");
        }
        if (root.path("count").asInt() > results.size()) {
            log.warn("LL2 returned {} of {} launches, the rest are past the first page",
                    results.size(), root.path("count").asInt());
        }
        for (var launch : results) {
            queue.send(queueName, json.writeValueAsString(Map.of("polledAt", polledAt.toString(), "launch", launch)));
        }
        return results.size();
    }
}
