package dev.scrubcast.agent.alert;

import dev.scrubcast.agent.launch.CapeTime;
import dev.scrubcast.agent.launch.LaunchQueries;
import dev.scrubcast.agent.launch.LaunchQueries.LaunchRow;
import dev.scrubcast.agent.launch.LaunchTools;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Once a minute: new official forecasts, scrubs, and big moves in our weather scrub chance become Discord alerts
@Component
public class AlertJob {

    private static final Logger log = LoggerFactory.getLogger(AlertJob.class);
    // Older events were missed while the service was off, alerting them now would only be noise
    private static final Duration FRESH = Duration.ofDays(1);

    private final JdbcClient jdbc;
    private final LaunchQueries launches;
    private final LaunchTools tools;
    private final AlertWriter writer;
    private final DiscordSender discord;
    private final MeterRegistry metrics;
    private final Clock clock;
    private final BigDecimal oddsPoints;
    private final int lookAheadDays;

    public AlertJob(JdbcClient jdbc, LaunchQueries launches, LaunchTools tools, AlertWriter writer,
            DiscordSender discord, MeterRegistry metrics, Clock clock,
            @Value("${scrubcast.alerts.odds-points:15}") BigDecimal oddsPoints,
            @Value("${scrubcast.alerts.look-ahead-days:7}") int lookAheadDays) {
        this.jdbc = jdbc;
        this.launches = launches;
        this.tools = tools;
        this.writer = writer;
        this.discord = discord;
        this.metrics = metrics;
        this.clock = clock;
        this.oddsPoints = oddsPoints;
        this.lookAheadDays = lookAheadDays;
    }

    record ForecastEvent(long id, UUID launchId, int pov, Integer previousPov, Integer pov24h, String concerns,
            String discussion, OffsetDateTime parsedAt) {}

    record ScrubEvent(long id, UUID launchId, OffsetDateTime oldNet, OffsetDateTime newNet, String cause,
            OffsetDateTime detectedAt) {}

    @Scheduled(fixedDelayString = "${scrubcast.jobs.alerts}", initialDelay = 20_000)
    public void run() {
        var now = OffsetDateTime.now(clock);
        // Forecasts first, so the scrub chance they move is already the new baseline for the odds check
        forecasts(now).forEach(e -> forecastAlert(e, now));
        scrubs(now).forEach(e -> scrubAlert(e, now));
        launches.upcoming(now, now.plusDays(lookAheadDays)).stream()
                .filter(LaunchRow::inFlorida).forEach(l -> oddsCheck(l, now));
    }

    private List<ForecastEvent> forecasts(OffsetDateTime now) {
        return jdbc.sql("""
                SELECT f.id, f.launch_id, f.pov_primary AS pov, p.pov_primary AS previous_pov, f.pov_24h AS pov24h,
                       array_to_string(f.primary_concerns, ', ') AS concerns, f.discussion, f.parsed_at
                FROM weather_forecast f
                LEFT JOIN LATERAL (SELECT pov_primary FROM weather_forecast
                                   WHERE launch_id = f.launch_id AND issued_at < f.issued_at
                                     AND pov_primary IS NOT NULL ORDER BY issued_at DESC LIMIT 1) p ON true
                WHERE f.launch_id IS NOT NULL AND f.pov_primary IS NOT NULL AND f.parse_status IN ('OK', 'PARTIAL')
                  AND f.pov_primary IS DISTINCT FROM p.pov_primary AND f.parsed_at > :since
                  AND NOT EXISTS (SELECT 1 FROM launch_alert a WHERE a.dedupe_key = 'forecast:' || f.id)
                ORDER BY f.issued_at""")
                .param("since", now.minus(FRESH)).query(ForecastEvent.class).list();
    }

    private List<ScrubEvent> scrubs(OffsetDateTime now) {
        return jdbc.sql("""
                SELECT s.id, s.launch_id, s.old_net, s.new_net, s.cause, s.detected_at
                FROM scrub_event s
                WHERE s.detected_at > :since
                  AND NOT EXISTS (SELECT 1 FROM launch_alert a WHERE a.dedupe_key = 'scrub:' || s.id)
                ORDER BY s.id""")
                .param("since", now.minus(FRESH)).query(ScrubEvent.class).list();
    }

    private void forecastAlert(ForecastEvent e, OffsetDateTime now) {
        var launch = launches.launch(e.launchId()).orElse(null);
        if (launch == null || launch.net() == null || launch.net().isBefore(now)) {
            return;
        }
        var ours = ourChance(launch);
        var headline = title(launch) + "\nNew official forecast: " + e.pov() + "% chance of violating launch weather rules"
                + (e.previousPov() == null ? ", the first one for this launch." : " (was " + e.previousPov() + "%).")
                + (ours == null ? "" : " Our weather scrub chance: " + ours.toPlainString() + "%.");
        var facts = "Main concerns: " + e.concerns() + "\nBackup day violation chance: " + e.pov24h() + "%"
                + "\nForecaster's discussion: " + e.discussion();
        alert(launch.id(), "FORECAST", "forecast:" + e.id(), e.parsedAt(), ours, writer.write(headline, facts), now);
    }

    private void scrubAlert(ScrubEvent e, OffsetDateTime now) {
        var launch = launches.launch(e.launchId()).orElse(null);
        if (launch == null) {
            return;
        }
        var cause = e.cause() == null || "UNKNOWN".equals(e.cause()) ? "not known yet" : e.cause().toLowerCase();
        var headline = "**" + launch.name() + "** was scrubbed. It moved from " + CapeTime.format(e.oldNet()) + " to "
                + CapeTime.format(e.newNet()) + ". Cause: " + cause + ".";
        alert(launch.id(), "SCRUB", "scrub:" + e.id(), e.detectedAt(), null,
                writer.write(headline, "Site: " + launch.site() + "\nRocket: " + launch.rocket()), now);
    }

    private void oddsCheck(LaunchRow launch, OffsetDateTime now) {
        var prediction = tools.getScrubPrediction(launch.id().toString());
        var ours = prediction.weatherScrubChancePercent();
        if (ours == null) {
            return;
        }
        var last = jdbc.sql("""
                SELECT weather_scrub_pct FROM launch_alert
                WHERE launch_id = :id AND weather_scrub_pct IS NOT NULL ORDER BY id DESC LIMIT 1""")
                .param("id", launch.id()).query(BigDecimal.class).optional();
        if (last.isEmpty()) {
            // The first value seen is where moves are measured from, not news by itself
            claim(launch.id(), "BASELINE", "odds:" + launch.id() + ":baseline", now, ours, "BASELINE");
            return;
        }
        if (ours.subtract(last.get()).abs().compareTo(oddsPoints) < 0) {
            return;
        }
        var count = jdbc.sql("SELECT count(*) FROM launch_alert WHERE launch_id = :id")
                .param("id", launch.id()).query(Long.class).single();
        var official = prediction.officialViolationChancePercent();
        var headline = title(launch) + "\nOur weather scrub chance moved from " + last.get().toPlainString() + "% to "
                + ours.toPlainString() + "%." + (official == null ? "" : " Official violation chance: " + official + "%.");
        alert(launch.id(), "ODDS", "odds:" + launch.id() + ":" + count, now, ours, writer.write(headline, ""), now);
    }

    private BigDecimal ourChance(LaunchRow launch) {
        return tools.getScrubPrediction(launch.id().toString()).weatherScrubChancePercent();
    }

    private static String title(LaunchRow launch) {
        return "**" + launch.name() + "**, " + CapeTime.planned(launch.net(), launch.netPrecision());
    }

    private void alert(UUID launchId, String kind, String key, OffsetDateTime eventAt, BigDecimal ours, String message,
            OffsetDateTime now) {
        // Claimed before sending, so a crash in between can't send the same alert twice
        if (!claim(launchId, kind, key, eventAt, ours, "FAILED")) {
            return;
        }
        var result = discord.send(message);
        var sentAt = result == DiscordSender.Result.FAILED ? null : OffsetDateTime.now(clock);
        jdbc.sql("UPDATE launch_alert SET status = :status, sent_at = :sent, message = :message WHERE dedupe_key = :key")
                .param("status", result.name()).param("sent", sentAt).param("message", message).param("key", key)
                .update();
        if (sentAt != null) {
            metrics.timer("scrubcast.alert.latency", "kind", kind).record(Duration.between(eventAt, sentAt));
        }
        log.info("Alert {} {}", key, result);
    }

    // An alert starts as FAILED and becomes SENT or LOGGED once Discord answers
    private boolean claim(UUID launchId, String kind, String key, OffsetDateTime eventAt, BigDecimal ours,
            String status) {
        return jdbc.sql("""
                INSERT INTO launch_alert (launch_id, kind, dedupe_key, event_at, status, weather_scrub_pct)
                VALUES (:launch, :kind, :key, :eventAt, :status, :ours) ON CONFLICT (dedupe_key) DO NOTHING""")
                .param("launch", launchId).param("kind", kind).param("key", key).param("eventAt", eventAt)
                .param("status", status).param("ours", ours).update() == 1;
    }
}
