package dev.scrubcast.ingestion.launch;

public record ParsedLaunch(LaunchInfo info, LaunchState state, String contentHash, String rawJson) {
}
