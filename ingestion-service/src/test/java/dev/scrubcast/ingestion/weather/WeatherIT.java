package dev.scrubcast.ingestion.weather;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.IntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

// Stub Open-Meteo (real response saved 2026-12-18) -> poller -> weather-obs -> consumer -> weather_obs
class WeatherIT extends IntegrationTest {

    @Autowired WeatherPoller poller;
    @Autowired WeatherObsConsumer consumer;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired ObjectMapper json;

    @BeforeEach
    void reset() throws IOException {
        jdbc.sql("TRUNCATE weather_obs").update();
        redis.delete(redis.keys("scrubcast:*"));
        while (consumer.drain(0) > 0) {
            // empty the queue left over from other tests
        }
        OPEN_METEO.respond(200, fixture());
        DISCORD.respond(204, "");
    }

    @Test
    void pollStoresEveryForecastHour() {
        assertThat(poller.poll()).isTrue();
        drainAll();

        assertThat(count()).isEqualTo(48);
        var first = jdbc.sql("""
                SELECT forecast_for, temp_f::text, cloud_cover_pct, wind_mph::text, gust_mph::text, location
                FROM weather_obs ORDER BY forecast_for LIMIT 1
                """)
                .query((rs, n) -> rs.getTimestamp(1).toInstant() + "," + rs.getString(2) + "," + rs.getInt(3) + ","
                        + rs.getString(4) + "," + rs.getString(5) + "," + rs.getString(6))
                .single();
        assertThat(first).isEqualTo("2026-12-18T00:00:00Z,64.5,100,6.8,13.0,cape");
        assertThat(OPEN_METEO.received()).hasSize(1);
    }

    @Test
    void redeliveredMessageAddsNoRows() throws Exception {
        poller.poll();
        drainAll();
        var polledAt = jdbc.sql("SELECT observed_at FROM weather_obs LIMIT 1").query(Timestamp.class).single();

        var again = """
                {"polledAt":"%s","location":"cape","source":"open-meteo","body":%s}
                """.formatted(polledAt.toInstant(), fixture());
        consumer.store(json.readTree(again));

        assertThat(count()).isEqualTo(48);
    }

    @Test
    void failedPollAlertsOnce() {
        OPEN_METEO.respond(500, "{\"error\":true}");

        assertThat(poller.poll()).isFalse();
        assertThat(poller.poll()).isFalse();

        assertThat(DISCORD.received()).singleElement().asString().contains("Open-Meteo poll failed");
    }

    private static String fixture() throws IOException {
        try (var in = WeatherIT.class.getResourceAsStream("/open-meteo-forecast.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void drainAll() {
        while (consumer.drain(1) > 0) {
            // keep reading until a receive comes back empty
        }
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM weather_obs").query(Long.class).single();
    }
}
