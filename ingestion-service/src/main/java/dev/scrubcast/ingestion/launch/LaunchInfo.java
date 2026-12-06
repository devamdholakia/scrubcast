package dev.scrubcast.ingestion.launch;

import java.util.UUID;

// The slow-changing description of a launch
public record LaunchInfo(
        UUID id,
        String name,
        String provider,
        String rocket,
        String rocketFamily,
        String pad,
        Integer locationId,
        String missionType,
        String orbit) {
}
