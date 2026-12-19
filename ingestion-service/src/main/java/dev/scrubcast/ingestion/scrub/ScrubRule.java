package dev.scrubcast.ingestion.scrub;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

// Decides whether two consecutive snapshots of a launch show a scrub
public final class ScrubRule {

    // The bits of a snapshot the rule needs
    public record Snapshot(Instant polledAt, String status, Instant net, String netPrecision, Instant windowEnd) {
    }

    public record Move(Instant detectedAt, Instant oldNet, Instant newNet, double hoursBeforeOldNet, double delayHours) {
    }

    // Small slips are holds, even when the window is a single instant
    static final Duration MIN_DELAY = Duration.ofHours(1);
    // A move seen days ahead is a reschedule, not a scrub
    static final Duration MAX_LEAD = Duration.ofHours(24);

    private static final Set<String> PRECISE = Set.of("SEC", "MIN", "HR");
    private static final Set<String> FINISHED = Set.of("Success", "Failure", "Partial Failure");

    private ScrubRule() {
    }

    public static Optional<Move> check(Snapshot before, Snapshot after) {
        if (before.net() == null || after.net() == null) {
            return Optional.empty();
        }
        if (!PRECISE.contains(before.netPrecision()) || FINISHED.contains(before.status())) {
            return Optional.empty();
        }
        var delay = Duration.between(before.net(), after.net());
        var lead = Duration.between(after.polledAt(), before.net());
        if (delay.compareTo(MIN_DELAY) < 0 || lead.compareTo(MAX_LEAD) > 0) {
            return Optional.empty();
        }
        // Still inside the old window means the same attempt is running late (KF-4 slipped 2.4 h and flew)
        if (before.windowEnd() != null && !after.net().isAfter(before.windowEnd())) {
            return Optional.empty();
        }
        return Optional.of(new Move(after.polledAt(), before.net(), after.net(), hours(lead), hours(delay)));
    }

    private static double hours(Duration d) {
        return Math.round(d.toSeconds() / 36.0) / 100.0;
    }
}
