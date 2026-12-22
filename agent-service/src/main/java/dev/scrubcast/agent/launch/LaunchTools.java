package dev.scrubcast.agent.launch;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonRawValue;
import dev.scrubcast.agent.launch.LaunchQueries.AttemptRow;
import dev.scrubcast.agent.launch.LaunchQueries.LaunchRow;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

// What the agent and MCP clients can look up. Results carry finished numbers, so the LLM never has to calculate
@Component
public class LaunchTools {

    private static final Pattern PAD_NUMBER = Pattern.compile("(\\d+[A-Za-z]?)\\s*$");

    private final LaunchQueries launches;
    private final ScrubModelClient model;
    private final Clock clock;

    public LaunchTools(LaunchQueries launches, ScrubModelClient model, Clock clock) {
        this.launches = launches;
        this.model = model;
        this.clock = clock;
    }

    public record Upcoming(String launchId, String name, String rocket, String pad, String site, String liftoff,
            String status) {}

    public record UpcomingList(String now, int days, List<Upcoming> launches) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Details(String launchId, String name, String provider, String rocket, String pad, String site,
            String status, String liftoff, String windowStart, String windowEnd,
            String weatherConcerns, String mission, List<Scrub> scrubsSeen, String lastChecked) {}

    public record Scrub(String plannedLiftoff, String movedTo, String cause) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Forecast(String launchName, String source, String issued, String validFrom, String validUntil,
            Integer violationChancePercent, Integer nextDayViolationChancePercent, List<String> primaryConcerns,
            String liftoffWindMph, String boosterRecoveryRisk, String discussion,
            @JsonRawValue String discussionSummary, Integer previousViolationChancePercent, String note) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Prediction(String launchName, BigDecimal weatherScrubChancePercent, String basedOn,
            Integer officialViolationChancePercent, BigDecimal noWeatherScrubByNextDayPercent,
            BigDecimal otherScrubRatePercent, String otherScrubRateBasis, String modelVersion, String note) {}

    public record Attempt(String name, String rocket, String pad, String when, String outcome,
            Integer officialViolationChancePercent) {}

    public record History(String filter, int attempts, int launchesFlown, int weatherScrubs, int otherScrubs,
            int scrubsWithUnknownReason, int delaysOfADayOrSo, BigDecimal weatherScrubPercentOfAttempts,
            List<Attempt> recentAttempts, String note) {}

    @Tool(description = "Lists upcoming US rocket launches in the next days, soonest first, with the launchId the other "
            + "tools need. Start here when the user names a launch or says tonight, tomorrow or next.")
    public UpcomingList getUpcomingLaunches(@ToolParam(description = "How many days ahead, 1 to 30") int days) {
        int range = Math.clamp(days, 1, 30);
        var now = OffsetDateTime.now(clock);
        return new UpcomingList(CapeTime.format(now), range, launches.upcoming(now, now.plusDays(range)).stream()
                .map(l -> new Upcoming(l.id().toString(), l.name(), l.rocket(), l.pad(), l.site(),
                        CapeTime.planned(l.net(), l.netPrecision()), l.status()))
                .toList());
    }

    @Tool(description = "Gets one launch: status, liftoff time, window, mission and any scrubs this project has seen.")
    public Details getLaunch(@ToolParam(description = "launchId from getUpcomingLaunches") String launchId) {
        var l = find(launchId);
        var scrubs = launches.scrubs(l.id()).stream()
                .map(s -> new Scrub(CapeTime.format(s.oldNet()), CapeTime.format(s.newNet()), s.cause())).toList();
        return new Details(launchId, l.name(), l.provider(), l.rocket(), l.pad(), l.site(), l.status(),
                CapeTime.planned(l.net(), l.netPrecision()), CapeTime.planned(l.windowStart(), l.netPrecision()),
                CapeTime.planned(l.windowEnd(), l.netPrecision()), l.weatherConcerns(), l.mission(), scrubs, CapeTime.format(l.polledAt()));
    }

    @Tool(description = "Gets the newest official 45th Weather Squadron forecast for a Florida launch: chance of violating "
            + "launch weather rules, main concerns, winds and the forecaster's discussion. Use it to explain why.")
    public Forecast getOfficialForecast(@ToolParam(description = "launchId from getUpcomingLaunches") String launchId) {
        var l = find(launchId);
        var forecasts = launches.forecasts(l.id());
        if (forecasts.isEmpty()) {
            var violation = launches.goPercentBeforeLiftoff(l.id()).map(go -> 100 - go).orElse(null);
            return new Forecast(l.name(), violation == null ? null : "Launch Library 2", null, null, null, violation, null,
                    null, null, null, null, null, null, violation == null
                            ? "No official forecast is archived for this launch yet. They usually come out in the last few days."
                            : "The forecast PDF is not archived. Only the chance relayed by Launch Library 2 is known.");
        }
        var f = forecasts.getFirst();
        var previous = forecasts.size() > 1 ? forecasts.get(1).povPrimary() : null;
        var winds = f.liftoffWindMaxMph() == null ? null : f.liftoffWindMinMph() + " to " + f.liftoffWindMaxMph();
        return new Forecast(l.name(), "45th Weather Squadron, " + f.fileName(), CapeTime.format(f.issuedAt()),
                CapeTime.format(f.validStart()), CapeTime.format(f.validEnd()), f.povPrimary(), f.pov24h(),
                f.primaryConcerns(), winds, f.boosterRecoveryRisk(), f.discussion(), f.insight(), previous, null);
    }

    @Tool(description = "Gets this project's chance that launch site weather scrubs a Florida launch. Also how often this "
            + "rocket is scrubbed for other reasons. Use it when asked whether a launch will go.")
    public Prediction getScrubPrediction(@ToolParam(description = "launchId from getUpcomingLaunches") String launchId) {
        var l = find(launchId);
        if (!l.inFlorida()) {
            return unavailable(l, "The model only covers Cape Canaveral and Kennedy Space Center.");
        }
        var forecasts = launches.forecasts(l.id());
        Integer violation = forecasts.isEmpty() ? null : forecasts.getFirst().povPrimary();
        Integer backup = forecasts.isEmpty() ? null : forecasts.getFirst().pov24h();
        if (violation == null) {
            violation = launches.goPercentBeforeLiftoff(l.id()).map(go -> 100 - go).orElse(null);
            backup = null;
        }
        try {
            var p = model.predict(l.id(), l.rocket(), violation, backup);
            var other = p.other_scrub_rate();
            return new Prediction(l.name(), percent(p.p_weather_scrub()), violation == null
                    ? "past weather scrub rate, because there is no official forecast yet"
                    : "official forecast, recalibrated on past Florida launches", violation,
                    belowCertain(p.p_no_weather_scrub_by_backup()),
                    percent(other.rate()), other.scrubs() + " of " + other.attempts() + " past attempts, "
                            + ("all".equals(other.rocket_family()) ? "all Florida rockets" : other.rocket_family()),
                    p.model_version(), "Covers launch site weather only, not technical problems or booster recovery weather. "
                            + "The next day number treats both days as independent, so it is likely too hopeful.");
        } catch (RestClientException e) {
            return unavailable(l, "The prediction service is not answering right now.");
        }
    }

    @Tool(description = "Past Florida launch attempts since 2022 with scrub counts, for one rocket, one pad, one mission "
            + "or everything. Each attempt has its official violation chance. Call it once per pad or rocket to compare them.")
    public History getLaunchHistory(
            @ToolParam(required = false, description = "Rocket, such as Falcon 9 or Atlas V") String rocket,
            @ToolParam(required = false, description = "Pad, such as SLC-40 or LC-39A") String pad,
            @ToolParam(required = false, description = "Words from the mission name, such as Cygnus NG-25 or CHORUS") String mission,
            @ToolParam(required = false, description = "How many recent attempts to list, up to 20") Integer limit) {
        var rocketFilter = blankToNull(rocket);
        var padFilter = padNumber(blankToNull(pad));
        var missionFilter = blankToNull(mission);
        var c = launches.historyCounts(rocketFilter, padFilter, missionFilter);
        // Same definition as the model's dataset: unknown reasons and delays don't count as attempts
        int attempts = c.flown() + c.weatherScrubs() + c.otherScrubs();
        var recent = launches.recentAttempts(rocketFilter, padFilter, missionFilter, limit == null ? 5 : Math.clamp(limit, 1, 20));
        return new History((rocketFilter == null ? "all rockets" : rocketFilter) + ", " + (blankToNull(pad) == null ? "all pads" : pad)
                + (missionFilter == null ? "" : ", mission " + missionFilter),
                attempts, c.flown(), c.weatherScrubs(), c.otherScrubs(), c.unknownScrubs(), c.delays(),
                attempts == 0 ? null : percent((double) c.weatherScrubs() / attempts),
                recent.stream().map(LaunchTools::attempt).toList(),
                "Florida only, since 2022, from Launch Library 2 comments. Some scrubs are missing there. "
                        + "attempts counts launches flown plus scrubs with a known reason, the base of the percentage.");
    }

    private static Attempt attempt(AttemptRow a) {
        var outcome = switch (a.kind()) {
            case "flown" -> "launched";
            case "slip" -> "delayed a day or so, reason: " + a.reason().replace('_', ' ');
            default -> "scrubbed, reason: " + a.reason().replace('_', ' ');
        };
        return new Attempt(a.name(), a.rocket(), a.pad(), CapeTime.format(a.at()), outcome, a.povPct());
    }

    private LaunchRow find(String launchId) {
        try {
            return launches.launch(UUID.fromString(launchId.trim())).orElseThrow();
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(
                    "No launch has that launchId. Call getUpcomingLaunches to find the right one.");
        }
    }

    private static Prediction unavailable(LaunchRow l, String note) {
        return new Prediction(l.name(), null, null, null, null, null, null, null, note);
    }

    private static BigDecimal percent(double share) {
        return BigDecimal.valueOf(share * 100).setScale(1, RoundingMode.HALF_UP);
    }

    // Rounded down, so a very likely launch never shows as 100%
    private static BigDecimal belowCertain(Double share) {
        return share == null ? null : BigDecimal.valueOf(share * 100).setScale(1, RoundingMode.DOWN);
    }

    // LL2 writes Space Launch Complex 40, people write SLC-40 or pad 40
    static String padNumber(String pad) {
        if (pad == null) {
            return null;
        }
        var match = PAD_NUMBER.matcher(pad);
        return match.find() ? match.group(1) : pad.replaceAll("[^A-Za-z0-9 ]", "");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
