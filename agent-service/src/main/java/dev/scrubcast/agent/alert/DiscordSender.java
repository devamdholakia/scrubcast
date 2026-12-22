package dev.scrubcast.agent.alert;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

// Posts alerts to a Discord channel webhook. Without a webhook they only go to the log
@Component
public class DiscordSender {

    private static final Logger log = LoggerFactory.getLogger(DiscordSender.class);
    // Discord rejects content over 2000 characters
    private static final int MAX_LENGTH = 1900;

    public enum Result { SENT, LOGGED, FAILED }

    private final String webhookUrl;
    private final RestClient http;

    public DiscordSender(@Value("${scrubcast.alerts.discord-webhook-url:}") String webhookUrl) {
        this.webhookUrl = webhookUrl;
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public Result send(String message) {
        if (webhookUrl.isBlank()) {
            log.info("Alert, Discord not configured:\n{}", message);
            return Result.LOGGED;
        }
        var text = message.length() > MAX_LENGTH ? message.substring(0, MAX_LENGTH) + "..." : message;
        // One retry, a webhook that fails twice in a row is down
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                http.post().uri(webhookUrl).contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("username", "Scrubcast", "content", text)).retrieve().toBodilessEntity();
                return Result.SENT;
            } catch (RestClientException e) {
                log.warn("Discord alert failed on try {}: {}", attempt, e.getMessage());
            }
        }
        return Result.FAILED;
    }
}
