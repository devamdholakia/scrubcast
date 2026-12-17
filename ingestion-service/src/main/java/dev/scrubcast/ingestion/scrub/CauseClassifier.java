package dev.scrubcast.ingestion.scrub;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

// Keyword rules over LL2 editor comments and failreason. LL2 2.3.0 has no hold reason field
public final class CauseClassifier {

    public record Result(ScrubCause cause, String source) {
    }

    // Checked in this order: "recovery weather" is a recovery problem, not launch site weather
    private static final Map<ScrubCause, Pattern> RULES = new LinkedHashMap<>();

    static {
        RULES.put(ScrubCause.RECOVERY, words("recovery", "droneship", "drone ship", "sea state", "landing zone"));
        RULES.put(ScrubCause.WEATHER, words("weather", "wx", "winds?", "upper[- ]level", "cumulus", "anvil",
                "lightning", "thunderstorms?", "storms?", "rain", "showers?", "clouds?"));
        RULES.put(ScrubCause.RANGE, words("range", "boats?", "vessels?", "aircraft", "airspace", "hazard area",
                "fouled"));
        RULES.put(ScrubCause.TECHNICAL, words("technical", "sensors?", "valves?", "engines?", "abort", "aborted",
                "ground (?:system|systems|equipment)", "gse", "hydraulic", "leak", "anomaly", "issue", "payload",
                "vehicle", "checkouts?", "data review"));
    }

    private CauseClassifier() {
    }

    // Texts newest first. The first text that matches any rule decides
    public static Result classify(List<String> texts) {
        for (var text : texts) {
            if (text == null || text.isBlank()) {
                continue;
            }
            for (var rule : RULES.entrySet()) {
                if (rule.getValue().matcher(text).find()) {
                    return new Result(rule.getKey(), text.strip());
                }
            }
        }
        return new Result(ScrubCause.UNKNOWN, null);
    }

    private static Pattern words(String... options) {
        return Pattern.compile("\\b(?:" + String.join("|", options) + ")\\b", Pattern.CASE_INSENSITIVE);
    }
}
