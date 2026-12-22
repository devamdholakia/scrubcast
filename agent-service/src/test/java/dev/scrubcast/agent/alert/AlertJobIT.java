package dev.scrubcast.agent.alert;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.agent.Claude;
import dev.scrubcast.agent.HttpStub;
import dev.scrubcast.agent.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class AlertJobIT extends IntegrationTest {

    private static final HttpStub DISCORD = new HttpStub();

    @Autowired
    private AlertJob job;

    @DynamicPropertySource
    static void discord(DynamicPropertyRegistry registry) {
        registry.add("scrubcast.alerts.discord-webhook-url", () -> DISCORD.baseUrl() + "/webhook");
    }

    @BeforeEach
    void quiet() {
        DISCORD.reset();
    }

    @Test
    void newOfficialForecastAlertsOnce() {
        parsedForecast("KF-4 L-2.pdf", "2026-12-17T16:00:00Z", 30);
        parsedForecast("KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45);
        MODEL.reply(200, PREDICTION).reply(200, PREDICTION).reply(200, PREDICTION).reply(200, PREDICTION);
        LLM.reply(200, Claude.text("Clouds from a low offshore are the main worry."))
                .reply(200, Claude.text("Clouds from a low offshore are the main worry."));
        DISCORD.reply(200, "{}").reply(200, "{}");

        job.run();
        job.run();

        assertThat(DISCORD.received()).hasSize(2);
        assertThat(DISCORD.received().getFirst()).contains("30% chance", "the first one for this launch");
        assertThat(DISCORD.received().getLast()).contains("Amazon Leo", "45% chance", "(was 30%)",
                "Our weather scrub chance: 9.4%", "Clouds from a low offshore");
        assertThat(jdbc.sql("SELECT status FROM launch_alert ORDER BY id").query(String.class).list())
                .containsExactly("SENT", "SENT");
    }

    @Test
    void sameChanceAgainIsNotNews() {
        parsedForecast("KF-4 L-2.pdf", "2026-12-17T16:00:00Z", 45);
        parsedForecast("KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45);
        MODEL.reply(200, PREDICTION).reply(200, PREDICTION);
        LLM.reply(200, Claude.text("Clouds are the main worry."));
        DISCORD.reply(200, "{}");

        job.run();

        assertThat(DISCORD.received()).hasSize(1);
    }

    @Test
    void explanationWithAMadeUpNumberIsLeftOut() {
        parsedForecast("KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45);
        MODEL.reply(200, PREDICTION).reply(200, PREDICTION);
        LLM.reply(200, Claude.text("Clouds up to 9000 feet are the worry."));
        DISCORD.reply(200, "{}");

        job.run();

        assertThat(DISCORD.received().getFirst()).contains("45% chance").doesNotContain("9000");
    }

    @Test
    void scrubIsAlerted() {
        jdbc.sql("""
                INSERT INTO scrub_event (launch_id, detected_at, old_net, new_net, hours_before_old_net, delay_hours, cause)
                VALUES (:id::uuid, '2026-12-18T19:30:00Z', '2026-12-18T21:00:00Z', '2026-12-19T08:54:00Z', 1.5, 12, 'TECHNICAL')""")
                .param("id", KF4).update();
        MODEL.reply(200, PREDICTION);
        LLM.reply(200, Claude.text("The team found a problem with the rocket."));
        DISCORD.reply(200, "{}");

        job.run();

        assertThat(DISCORD.received()).singleElement().asString().contains("was scrubbed", "Cause: technical");
        assertThat(jdbc.sql("SELECT kind FROM launch_alert ORDER BY id").query(String.class).list())
                .containsExactly("SCRUB", "BASELINE");
    }

    @Test
    void bigMoveInOurChanceIsAlerted() {
        MODEL.reply(200, PREDICTION);
        job.run();
        assertThat(DISCORD.received()).isEmpty();

        MODEL.reply(200, PREDICTION.replace("0.0944", "0.30"));
        LLM.reply(200, Claude.text("The weather outlook got worse."));
        DISCORD.reply(200, "{}");
        job.run();

        assertThat(DISCORD.received()).singleElement().asString().contains("moved from 9.4% to 30.0%");
    }

    @Test
    void smallMoveIsNotNews() {
        MODEL.reply(200, PREDICTION);
        job.run();
        MODEL.reply(200, PREDICTION.replace("0.0944", "0.20"));
        job.run();

        assertThat(DISCORD.received()).isEmpty();
    }

    private void parsedForecast(String file, String issued, int pov) {
        long id = forecast(KF4, file, issued, pov, "Thick clouds from a low offshore.");
        jdbc.sql("UPDATE weather_forecast SET parsed_at = '2026-12-18T19:00:00Z' WHERE id = :id").param("id", id).update();
    }
}
