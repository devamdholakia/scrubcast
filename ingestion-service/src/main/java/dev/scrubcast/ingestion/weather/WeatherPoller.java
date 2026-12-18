package dev.scrubcast.ingestion.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.alert.Alerter;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import dev.scrubcast.ingestion.queue.QueueClient;
import dev.scrubcast.ingestion.queue.QueueProperties;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Fetches the Cape forecast every hour and puts the raw response on weather-obs
@Component
public class WeatherPoller {

    static final String SOURCE = "open-meteo";
    private static final Logger log = LoggerFactory.getLogger(WeatherPoller.class);
    private static final Duration INTERVAL = Duration.ofHours(1);

    private final OpenMeteoClient client;
    private final QueueClient queue;
    private final String queueName;
    private final WeatherProperties props;
    private final ObjectMapper json;
    private final IngestionMetrics metrics;
    private final Alerter alerter;
    private final Clock clock;

    public WeatherPoller(OpenMeteoClient client, QueueClient queue, QueueProperties queues, WeatherProperties props,
            ObjectMapper json, IngestionMetrics metrics, Alerter alerter, Clock clock) {
        this.client = client;
        this.queue = queue;
        this.queueName = queues.weatherObs();
        this.props = props;
        this.json = json;
        this.metrics = metrics;
        this.alerter = alerter;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 3_600_000, initialDelay = 30_000)
    @SchedulerLock(name = "weatherPoller", lockAtMostFor = "10m")
    public void tick() {
        poll();
    }

    public boolean poll() {
        var now = clock.instant();
        metrics.expectedInterval(SOURCE, INTERVAL);
        var sample = metrics.startPoll();
        try {
            var body = client.fetchHourly();
            var message = Map.of("polledAt", now.toString(), "location", props.location(),
                    "source", SOURCE, "body", json.readTree(body));
            queue.send(queueName, json.writeValueAsString(message));
            metrics.pollSucceeded(SOURCE, sample, now);
            log.info("Open-Meteo poll ok for {}", props.location());
            return true;
        } catch (Exception e) {
            metrics.pollFailed(SOURCE, sample);
            log.warn("Open-Meteo poll failed: {}", e.toString());
            alerter.send("source-" + SOURCE, "Open-Meteo poll failed: " + e.getMessage());
            return false;
        }
    }
}
