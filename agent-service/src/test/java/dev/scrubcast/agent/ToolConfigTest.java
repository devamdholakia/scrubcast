package dev.scrubcast.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class ToolConfigTest {

    @Test
    void fixedTimeFreezesTheClock() {
        assertThat(new ToolConfig().clock("2026-12-18T20:00:00Z").instant())
                .isEqualTo(Instant.parse("2026-12-18T20:00:00Z"));
    }

    @Test
    void noFixedTimeMeansTheRealClock() {
        var before = Instant.now();
        assertThat(new ToolConfig().clock("").instant()).isAfterOrEqualTo(before);
    }
}
