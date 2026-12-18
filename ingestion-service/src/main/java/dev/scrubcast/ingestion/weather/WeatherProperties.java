package dev.scrubcast.ingestion.weather;

import org.springframework.boot.context.properties.ConfigurationProperties;

// One launch site point. The Cape point was checked against the live API, see docs/SOURCES.md
@ConfigurationProperties("scrubcast.weather")
public record WeatherProperties(String baseUrl, String location, double latitude, double longitude,
        int forecastDays, String userAgent) {
}
