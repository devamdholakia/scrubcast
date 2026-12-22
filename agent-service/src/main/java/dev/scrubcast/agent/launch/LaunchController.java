package dev.scrubcast.agent.launch;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// What the web page shows: upcoming launches with the official chance next to ours, and recent alerts
@RestController
public class LaunchController {

    private final LaunchTools tools;
    private final LaunchQueries launches;
    private final JdbcClient jdbc;
    private final Clock clock;

    public LaunchController(LaunchTools tools, LaunchQueries launches, JdbcClient jdbc, Clock clock) {
        this.tools = tools;
        this.launches = launches;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Card(String launchId, String name, String rocket, String pad, String site, String liftoff,
            String status, boolean florida, Integer officialViolationPercent, Integer officialBackupDayPercent,
            List<String> concerns, String forecastSource, String forecastIssued, BigDecimal weatherScrubPercent,
            String basedOn, String note) {}

    public record Alert(String launchName, String kind, String sentAt, String message) {}

    @GetMapping("/api/launches")
    public List<Card> upcoming(@RequestParam(defaultValue = "14") int days) {
        return tools.getUpcomingLaunches(days).launches().stream().map(this::card).toList();
    }

    @GetMapping("/api/alerts")
    public List<Alert> alerts(@RequestParam(defaultValue = "10") int limit) {
        return jdbc.sql("""
                SELECT l.name, a.kind, a.sent_at, a.message FROM launch_alert a JOIN launch l ON l.id = a.launch_id
                WHERE a.status IN ('SENT', 'LOGGED') AND a.sent_at > :since ORDER BY a.sent_at DESC LIMIT :limit""")
                .param("since", OffsetDateTime.now(clock).minusDays(14)).param("limit", Math.clamp(limit, 1, 50))
                .query((rs, n) -> new Alert(rs.getString(1), rs.getString(2),
                        CapeTime.format(rs.getObject(3, OffsetDateTime.class)), rs.getString(4)))
                .list();
    }

    private Card card(LaunchTools.Upcoming l) {
        var row = launches.launch(UUID.fromString(l.launchId())).orElseThrow();
        if (!row.inFlorida()) {
            return new Card(l.launchId(), l.name(), l.rocket(), l.pad(), l.site(), l.liftoff(), l.status(), false,
                    null, null, null, null, null, null, null, "Our model covers Florida launches only");
        }
        var forecast = tools.getOfficialForecast(l.launchId());
        var prediction = tools.getScrubPrediction(l.launchId());
        return new Card(l.launchId(), l.name(), l.rocket(), l.pad(), l.site(), l.liftoff(), l.status(), true,
                forecast.violationChancePercent(), forecast.nextDayViolationChancePercent(), forecast.primaryConcerns(),
                forecast.source(), forecast.issued(),
                prediction.weatherScrubChancePercent(), prediction.basedOn(), prediction.note());
    }
}
