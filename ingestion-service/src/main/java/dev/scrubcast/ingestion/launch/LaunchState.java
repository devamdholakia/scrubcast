package dev.scrubcast.ingestion.launch;

import java.time.Instant;

// The parts of a launch that change as it gets closer, stored per snapshot
public record LaunchState(
        String status,
        Instant net,
        String netPrecision,
        Instant windowStart,
        Instant windowEnd,
        String failReason,
        Integer probability,
        String weatherConcerns) {
}
