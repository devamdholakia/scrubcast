package dev.scrubcast.ingestion.alert;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

// Posts one message to a Discord channel webhook
@Component
public class DiscordClient {

    // Discord rejects content over 2000 characters
    private static final int MAX_LENGTH = 1900;

    private final RestClient rest;

    public DiscordClient(RestClient.Builder builder) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.rest = builder.requestFactory(factory).build();
    }

    @Retry(name = "discord")
    @CircuitBreaker(name = "discord")
    public void post(String webhookUrl, String content) {
        var text = content.length() > MAX_LENGTH ? content.substring(0, MAX_LENGTH) + "..." : content;
        rest.post()
                .uri(webhookUrl)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", "Scrubcast", "content", text))
                .retrieve()
                .toBodilessEntity();
    }
}
