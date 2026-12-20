package dev.scrubcast.ingestion.forecast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.scrubcast.ingestion.IntegrationTest;
import dev.scrubcast.ingestion.queue.QueueClient;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

// forecast-pdfs (LocalStack) -> consumer -> weather_forecast
class ForecastPdfIT extends IntegrationTest {

    private static final String SHA = "0123456789abcdef".repeat(4);
    private static final String MESSAGE = """
            {"sha256":"%s","s3Key":"raw/forecasts/%s.pdf","fileName":"Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf",
             "source":"manual","archivedAt":"2026-12-17T21:18:00Z"}
            """.formatted(SHA, SHA);

    @Autowired ForecastPdfConsumer consumer;
    @Autowired QueueClient queue;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void reset() {
        jdbc.sql("TRUNCATE forecast_insight, weather_forecast").update();
        while (consumer.drain(0) > 0) {
            // empty anything left by other tests
        }
    }

    @Test
    void recordsAnArchivedPdfAsPending() {
        queue.send("forecast-pdfs", MESSAGE);
        drainAll();

        var row = jdbc.sql("SELECT file_name, source, parse_status, pdf_s3_key FROM weather_forecast")
                .query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|" + rs.getString(4))
                .single();
        assertThat(row).isEqualTo("Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf|manual|PENDING|raw/forecasts/" + SHA + ".pdf");
    }

    @Test
    void sameHashTwiceIsRecordedOnce() {
        queue.send("forecast-pdfs", MESSAGE);
        queue.send("forecast-pdfs", MESSAGE);
        drainAll();

        assertThat(count()).isEqualTo(1);
        assertThat(queue.depth("forecast-pdfs-dlq")).isZero();
    }

    @Test
    void badMessageEndsUpInTheDlq() {
        queue.send("forecast-pdfs", "{\"sha256\":\"nope\"}");

        consumer.drain(0);
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofSeconds(1)).untilAsserted(() -> {
            consumer.drain(0);
            assertThat(queue.depth("forecast-pdfs-dlq")).isEqualTo(1);
        });
        assertThat(count()).isZero();

        queue.receive("forecast-pdfs-dlq", 10, 0).forEach(m -> queue.delete("forecast-pdfs-dlq", m));
    }

    private void drainAll() {
        while (consumer.drain(1) > 0) {
            // keep reading until a receive comes back empty
        }
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM weather_forecast").query(Long.class).single();
    }
}
