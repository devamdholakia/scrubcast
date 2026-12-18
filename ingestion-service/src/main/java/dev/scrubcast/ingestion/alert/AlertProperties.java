package dev.scrubcast.ingestion.alert;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Empty webhook URL means alerts only go to the log
@ConfigurationProperties("scrubcast.alerts")
public record AlertProperties(String discordWebhookUrl, Duration throttle) {

    public boolean discordEnabled() {
        return discordWebhookUrl != null && !discordWebhookUrl.isBlank();
    }
}
