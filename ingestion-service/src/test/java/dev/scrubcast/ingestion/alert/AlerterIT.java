package dev.scrubcast.ingestion.alert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.ingestion.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class AlerterIT extends IntegrationTest {

    @Autowired Alerter alerter;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void reset() {
        redis.delete(redis.keys("scrubcast:*"));
        DISCORD.respond(204, "");
    }

    @Test
    void sameKeyAlertsOncePerWindow() {
        alerter.send("dlq-test", "first");
        alerter.send("dlq-test", "second");
        alerter.send("other-key", "third");

        assertThat(DISCORD.received()).hasSize(2);
        assertThat(DISCORD.received().get(0)).contains("\"content\":\"first\"").contains("Scrubcast");
    }

    @Test
    void discordDownNeverThrows() {
        DISCORD.respond(500, "{}");

        alerter.send("broken", "still fine");

        assertThat(DISCORD.received()).isNotEmpty();
    }
}
