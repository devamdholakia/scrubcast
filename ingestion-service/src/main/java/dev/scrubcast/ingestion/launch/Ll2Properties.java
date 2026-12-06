package dev.scrubcast.ingestion.launch;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("scrubcast.ll2")
public record Ll2Properties(String baseUrl, String locationIds, int horizonDays, String userAgent) {
}
