package dev.scrubcast.ingestion.launch;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PollCadenceTest {

    private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");

    @Test
    void pollsHourlyWithNoActiveLaunch() {
        assertThat(PollCadence.intervalFor(NOW, Optional.empty())).isEqualTo(PollCadence.NORMAL);
    }

    @Test
    void pollsHourlyWhenLaunchIsDaysAway() {
        assertThat(intervalAt(Duration.ofDays(3))).isEqualTo(PollCadence.NORMAL);
    }

    @Test
    void speedsUpInsideOneDay() {
        assertThat(intervalAt(Duration.ofHours(24))).isEqualTo(PollCadence.WITHIN_DAY);
        assertThat(intervalAt(Duration.ofHours(3))).isEqualTo(PollCadence.WITHIN_DAY);
    }

    @Test
    void fastestInsideTwoHours() {
        assertThat(intervalAt(Duration.ofHours(2))).isEqualTo(PollCadence.WITHIN_TWO_HOURS);
        assertThat(intervalAt(Duration.ofMinutes(10))).isEqualTo(PollCadence.WITHIN_TWO_HOURS);
    }

    @Test
    void staysFastWhenNetHasPassedButLaunchIsPending() {
        assertThat(intervalAt(Duration.ofMinutes(-30))).isEqualTo(PollCadence.WITHIN_TWO_HOURS);
    }

    @Test
    void fastestCadenceFitsTheFreeRateLimit() {
        long pollsPerHour = Duration.ofHours(1).dividedBy(PollCadence.WITHIN_TWO_HOURS);
        assertThat(pollsPerHour).isLessThanOrEqualTo(15);
    }

    private static Duration intervalAt(Duration untilNet) {
        return PollCadence.intervalFor(NOW, Optional.of(NOW.plus(untilNet)));
    }
}
