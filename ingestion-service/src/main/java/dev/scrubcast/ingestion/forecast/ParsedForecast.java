package dev.scrubcast.ingestion.forecast;

import java.time.Instant;
import java.util.List;

// Everything read from one 45th WS Launch Mission Execution Forecast. Null means not found
public record ParsedForecast(
        String mission,
        Instant issuedAt,
        Instant validStart,
        Instant validEnd,
        Instant backupValidStart,
        Instant backupValidEnd,
        String discussion,
        Day launchDay,
        Day delayDay,
        String nextForecast,
        List<String> missing) {

    public enum Status { OK, PARTIAL, FAILED }

    public record Day(
            Integer pov,
            List<String> concerns,
            String weatherVisibility,
            Integer tempF,
            Integer humidityPct,
            Integer liftoffWindDir,
            Integer liftoffWindMinMph,
            Integer liftoffWindMaxMph,
            List<CloudLayer> clouds,
            String boosterRecovery,
            String solarActivity) {
    }

    public record CloudLayer(String type, String coverage, Integer baseFt, Integer topsFt) {
    }

    // FAILED without the launch day PoV or window, those are what the model needs
    public Status status() {
        if (launchDay == null || launchDay.pov() == null || validStart == null) {
            return Status.FAILED;
        }
        return missing.isEmpty() ? Status.OK : Status.PARTIAL;
    }
}
