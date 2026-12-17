package dev.scrubcast.ingestion.forecast;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ForecastPdfMessageTest {

    private static final String SHA = "a".repeat(64);
    private static final Instant AT = Instant.parse("2026-12-17T21:00:00Z");

    @Test
    void acceptsAWellFormedMessage() {
        assertThatNoException().isThrownBy(() -> new ForecastPdfMessage(
                SHA, "raw/forecasts/" + SHA + ".pdf", "Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf", "manual", AT));
    }

    @Test
    void rejectsABadHash() {
        assertThatThrownBy(() -> new ForecastPdfMessage("ABC", "raw/forecasts/ABC.pdf", "f.pdf", "manual", AT))
                .hasMessageContaining("sha256");
    }

    @Test
    void rejectsAKeyThatDoesNotMatchTheHash() {
        assertThatThrownBy(() -> new ForecastPdfMessage(SHA, "raw/forecasts/other.pdf", "f.pdf", "manual", AT))
                .hasMessageContaining("s3Key");
    }

    @Test
    void rejectsAnUnknownSource() {
        assertThatThrownBy(() -> new ForecastPdfMessage(SHA, ForecastPdfMessage.expectedKey(SHA), "f.pdf", "scraper", AT))
                .hasMessageContaining("source");
    }
}
