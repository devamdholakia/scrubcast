package dev.scrubcast.ingestion.forecast;

import java.time.Instant;
import java.util.Set;
import java.util.regex.Pattern;

// What scripts/import_forecasts.py puts on forecast-pdfs after uploading a PDF to S3
public record ForecastPdfMessage(String sha256, String s3Key, String fileName, String source, Instant archivedAt) {

    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Set<String> SOURCES = Set.of("manual");

    // Anything off here is a bug upstream, so fail and let the message reach the DLQ
    public ForecastPdfMessage {
        if (sha256 == null || !SHA256.matcher(sha256).matches()) {
            throw new IllegalArgumentException("sha256 must be 64 lowercase hex characters");
        }
        if (!expectedKey(sha256).equals(s3Key)) {
            throw new IllegalArgumentException("s3Key must be " + expectedKey(sha256));
        }
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("fileName is required");
        }
        if (!SOURCES.contains(source)) {
            throw new IllegalArgumentException("unknown source: " + source);
        }
        if (archivedAt == null) {
            throw new IllegalArgumentException("archivedAt is required");
        }
    }

    public static String expectedKey(String sha256) {
        return "raw/forecasts/" + sha256 + ".pdf";
    }
}
