package dev.scrubcast.ingestion.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("scrubcast.aws")
public record AwsProperties(String region, String endpoint, String rawBucket) {

    public boolean hasEndpointOverride() {
        return endpoint != null && !endpoint.isBlank();
    }
}
