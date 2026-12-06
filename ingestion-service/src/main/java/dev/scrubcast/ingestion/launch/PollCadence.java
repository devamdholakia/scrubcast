package dev.scrubcast.ingestion.launch;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

// How often to poll LL2, based on the next active launch
// The fastest step fits LL2's free limit of 15 requests per hour
public final class PollCadence {

    public static final Duration NORMAL = Duration.ofMinutes(60);
    public static final Duration WITHIN_DAY = Duration.ofMinutes(10);
    public static final Duration WITHIN_TWO_HOURS = Duration.ofMinutes(5);

    private PollCadence() {
    }

    public static Duration intervalFor(Instant now, Optional<Instant> nextNet) {
        if (nextNet.isEmpty()) {
            return NORMAL;
        }
        // Negative when the NET has passed but the launch is still pending, which counts as close
        var untilNet = Duration.between(now, nextNet.get());
        if (untilNet.compareTo(Duration.ofHours(2)) <= 0) {
            return WITHIN_TWO_HOURS;
        }
        if (untilNet.compareTo(Duration.ofHours(24)) <= 0) {
            return WITHIN_DAY;
        }
        return NORMAL;
    }
}
