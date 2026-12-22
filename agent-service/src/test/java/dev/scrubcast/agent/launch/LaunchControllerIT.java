package dev.scrubcast.agent.launch;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.agent.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.web.client.RestClient;

class LaunchControllerIT extends IntegrationTest {

    @LocalServerPort
    private int port;

    private String get(String path) {
        return RestClient.create("http://localhost:" + port).get().uri(path).retrieve().body(String.class);
    }

    @Test
    void floridaLaunchShowsBothChances() {
        forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "Thick clouds.");
        MODEL.reply(200, PREDICTION);

        var json = get("/api/launches?days=7");

        assertThat(json).contains("\"officialViolationPercent\":45", "\"weatherScrubPercent\":9.4",
                "\"forecastSource\":\"45th Weather Squadron, KF-4 L-1.pdf\"", "Cumulus Cloud Rule");
        // Vandenberg is listed without any chance
        assertThat(json).contains("Starlink 17-1", "\"florida\":false", "Our model covers Florida launches only");
    }

    @Test
    void sentAlertsAreListedNewestFirst() {
        jdbc.sql("""
                INSERT INTO launch_alert (launch_id, kind, dedupe_key, event_at, sent_at, status, message) VALUES
                  (:id::uuid, 'FORECAST', 'forecast:1', '2026-12-17T16:00:00Z', '2026-12-17T16:01:00Z', 'SENT', 'Older'),
                  (:id::uuid, 'FORECAST', 'forecast:2', '2026-12-18T14:00:00Z', '2026-12-18T14:01:00Z', 'LOGGED', 'Newer'),
                  (:id::uuid, 'BASELINE', 'odds:x', '2026-12-18T14:00:00Z', null, 'BASELINE', null)""")
                .param("id", KF4).update();

        var json = get("/api/alerts");

        assertThat(json.indexOf("Newer")).isLessThan(json.indexOf("Older"));
        assertThat(json).doesNotContain("BASELINE");
    }
}
