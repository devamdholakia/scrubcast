package dev.scrubcast.ingestion.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import dev.scrubcast.ingestion.queue.QueueClient;
import dev.scrubcast.ingestion.queue.QueueProperties;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// Reads weather-obs and stores one row per forecast hour. The unique key makes redelivery harmless
@Component
public class WeatherObsConsumer {

    private static final Logger log = LoggerFactory.getLogger(WeatherObsConsumer.class);
    private static final int LONG_POLL_SECONDS = 20;

    private final QueueClient queue;
    private final String queueName;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final IngestionMetrics metrics;

    public WeatherObsConsumer(QueueClient queue, QueueProperties queues, JdbcClient jdbc, TransactionTemplate tx,
            ObjectMapper json, IngestionMetrics metrics) {
        this.queue = queue;
        this.queueName = queues.weatherObs();
        this.jdbc = jdbc;
        this.tx = tx;
        this.json = json;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelay = 1000)
    public void run() {
        drain(LONG_POLL_SECONDS);
    }

    public int drain(int waitSeconds) {
        var messages = queue.receive(queueName, 10, waitSeconds);
        for (var message : messages) {
            try {
                var stored = store(json.readTree(message.body()));
                metrics.weatherRowsStored(stored);
                queue.delete(queueName, message);
            } catch (Exception e) {
                metrics.consumerFailure(queueName);
                log.error("Failed to store message {} from {}, leaving it for redelivery",
                        message.messageId(), queueName, e);
            }
        }
        return messages.size();
    }

    // All hours of one poll go in together or not at all
    int store(JsonNode message) {
        var polledAt = Instant.parse(message.path("polledAt").asText());
        var location = message.path("location").asText();
        var source = message.path("source").asText();
        var hourly = message.path("body").path("hourly");
        var times = hourly.path("time");
        if (!times.isArray() || times.isEmpty() || location.isBlank() || source.isBlank()) {
            throw new IllegalArgumentException("weather message has no hourly data");
        }
        var stored = tx.execute(status -> {
            var count = 0;
            for (var i = 0; i < times.size(); i++) {
                count += insert(source, location, polledAt, hourly, i);
            }
            return count;
        });
        return stored == null ? 0 : stored;
    }

    private int insert(String source, String location, Instant polledAt, JsonNode hourly, int i) {
        var forecastFor = LocalDateTime.parse(hourly.path("time").get(i).asText()).toInstant(ZoneOffset.UTC);
        var raw = json.createObjectNode();
        hourly.fieldNames().forEachRemaining(field -> raw.set(field, hourly.path(field).get(i)));
        return jdbc.sql("""
                INSERT INTO weather_obs (source, location, observed_at, forecast_for, temp_f, cloud_cover_pct,
                    precip_prob, cape, wind_mph, gust_mph, raw)
                VALUES (:source, :location, :observedAt, :forecastFor, :temp, :cloud, :precip, :cape, :wind, :gust,
                    CAST(:raw AS jsonb))
                ON CONFLICT (source, location, observed_at, forecast_for) DO NOTHING
                """)
                .param("source", source)
                .param("location", location)
                .param("observedAt", Timestamp.from(polledAt))
                .param("forecastFor", Timestamp.from(forecastFor))
                .param("temp", decimal(hourly, "temperature_2m", i))
                .param("cloud", integer(hourly, "cloud_cover", i))
                .param("precip", integer(hourly, "precipitation_probability", i))
                .param("cape", decimal(hourly, "cape", i))
                .param("wind", decimal(hourly, "wind_speed_10m", i))
                .param("gust", decimal(hourly, "wind_gusts_10m", i))
                .param("raw", raw.toString())
                .update();
    }

    private static BigDecimal decimal(JsonNode hourly, String field, int i) {
        var value = hourly.path(field).path(i);
        return value.isNumber() ? value.decimalValue() : null;
    }

    private static Integer integer(JsonNode hourly, String field, int i) {
        var value = hourly.path(field).path(i);
        return value.isNumber() ? value.asInt() : null;
    }
}
