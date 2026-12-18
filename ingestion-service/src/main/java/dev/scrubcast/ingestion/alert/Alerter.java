package dev.scrubcast.ingestion.alert;

import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// Something needs a human. Each key alerts at most once per throttle window, and a failed alert never breaks the caller
@Component
public class Alerter {

    private static final Logger log = LoggerFactory.getLogger(Alerter.class);

    private final AlertProperties props;
    private final DiscordClient discord;
    private final StringRedisTemplate redis;
    private final IngestionMetrics metrics;

    public Alerter(AlertProperties props, DiscordClient discord, StringRedisTemplate redis, IngestionMetrics metrics) {
        this.props = props;
        this.discord = discord;
        this.redis = redis;
        this.metrics = metrics;
    }

    public void send(String key, String message) {
        if (!claim(key)) {
            return;
        }
        if (!props.discordEnabled()) {
            log.warn("Alert ({}), Discord not configured: {}", key, message);
            metrics.alert("logged");
            return;
        }
        try {
            discord.post(props.discordWebhookUrl(), message);
            metrics.alert("sent");
        } catch (Exception e) {
            log.warn("Discord alert {} failed: {}. Message was: {}", key, e.toString(), message);
            metrics.alert("failed");
        }
    }

    // If Redis is down too, alert anyway: a repeat is better than silence
    private boolean claim(String key) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("scrubcast:alert:" + key, "1", props.throttle()));
        } catch (Exception e) {
            return true;
        }
    }
}
