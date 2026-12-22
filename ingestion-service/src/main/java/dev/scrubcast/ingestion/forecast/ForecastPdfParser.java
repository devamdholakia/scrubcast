package dev.scrubcast.ingestion.forecast;

import dev.scrubcast.ingestion.forecast.ParsedForecast.CloudLayer;
import dev.scrubcast.ingestion.forecast.ParsedForecast.Day;
import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

// Reads the one page 45th WS launch forecast, in the 2026 layout and the 2022 to 2023 one. Layout notes in docs/SOURCES.md
@Component
public class ForecastPdfParser {

    private static final String SECTION = "Probability of Violating Weather Constraints";
    // 2026 forecasts write 17-Dec-26, older ones 4 Oct 2022
    private static final String DATE_TEXT = "(\\d{1,2}-[A-Za-z]{3}-\\d{2}|\\d{1,2} [A-Za-z]{3} \\d{4})";
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d-MMM-yy", Locale.ENGLISH);
    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final String DASH = "\\s*[\\u2013\\u2014-]\\s*";
    private static final double MPH_PER_KNOT = 1.15078;

    private static final Pattern MISSION = Pattern.compile("Mission:\\s*(.+)");
    private static final Pattern ISSUED = Pattern.compile("Issued:\\s*" + DATE_TEXT + "\\s*/\\s*(\\d{4})L\\s*\\((\\d{4})Z\\)");
    private static final Pattern WINDOW = Pattern.compile(
            DATE_TEXT + "\\s*/\\s*(\\d{4})" + DASH + "\\d{4}L\\s*\\((\\d{4})" + DASH + "(\\d{4})Z\\)");
    private static final Pattern DISCUSSION = Pattern.compile("Forecast Discussion:\\s*(.*?)\\s*" + SECTION, Pattern.DOTALL);
    // "<10%" in older forecasts is a bound, not a value
    private static final Pattern POV = Pattern.compile("(<\\s*)?(\\d{1,3})\\s*%\\s*Primary Concerns:\\s*([^\\n]*)");
    private static final Pattern VISIBILITY = Pattern.compile("Weather/Visibility:\\s*(.+?)\\s+Clouds");
    // Older forecasts have them on two lines
    private static final Pattern WEATHER_ONLY = Pattern.compile("(?m)^Weather:\\s*(.+?)\\s+(?:Clouds|Upper-Level)");
    private static final Pattern VISIBILITY_ONLY = Pattern.compile("(?m)^Visibility:\\s*(\\S+\\s+mi(?:les)?\\.?)");
    private static final Pattern DELAY_LABEL = Pattern.compile("(\\d+)-Hour Delay");
    private static final Pattern TEMP = Pattern.compile("Temp/Humidity:\\s*(-?\\d+)\\s*\\W?F\\s*/\\s*(\\d+)%");
    // Measured at 200 ft for Falcon 9 and 132 ft for SLS. SLS forecasts give knots
    private static final Pattern WIND = Pattern.compile(
            "Liftoff Winds \\(\\d+.?\\):\\s*(\\d{1,3})\\W?\\s+(\\d+)" + DASH + "(\\d+)\\s*(mph|knots|kts|kt)");
    private static final Pattern CLOUD = Pattern.compile(
            "\\b([A-Z][a-z]+)\\s+(Few|Isolated|Scattered|Broken|Overcast)\\s+([\\d,]+)\\s+([\\d,]+)");
    private static final Pattern RECOVERY = Pattern.compile("Booster Recovery Weather:\\s*(\\S+)");
    private static final Pattern SOLAR = Pattern.compile("Solar Activity:\\s*(\\S+)");
    private static final Pattern NEXT = Pattern.compile("Next Forecast Will Be Issued\\s+([^\\n]+)");

    public ParsedForecast parse(byte[] pdf) throws IOException {
        try (var doc = Loader.loadPDF(pdf)) {
            var stripper = new PDFTextStripper();
            // Position order keeps each table row on one line
            stripper.setSortByPosition(true);
            return parseText(stripper.getText(doc));
        }
    }

    public ParsedForecast parseText(String raw) {
        var text = raw.replace("\r", "");
        var missing = new ArrayList<String>();

        var mission = group(MISSION, text, 1);
        var issuedAt = issuedAt(text);
        var windows = new ArrayList<Instant[]>();
        var windowMatch = WINDOW.matcher(text);
        while (windowMatch.find() && windows.size() < 2) {
            windows.add(window(windowMatch));
        }
        var discussion = group(DISCUSSION, text, 1);

        var sections = text.split(Pattern.quote(SECTION));
        var launchDay = sections.length > 1 ? day(sections[1], "launch day", missing) : null;
        var delaySection = delaySection(text, sections);
        var delayDay = delaySection == null ? null : day(delaySection, "24h delay", missing);

        require(mission, "mission", missing);
        require(issuedAt, "issued", missing);
        require(windows.isEmpty() ? null : windows, "valid window", missing);
        require(windows.size() > 1 ? windows : null, "backup window", missing);
        require(discussion, "discussion", missing);
        require(launchDay, "launch day section", missing);
        require(delayDay, "24h delay section", missing);

        return new ParsedForecast(
                mission == null ? null : mission.strip(),
                issuedAt,
                windows.isEmpty() ? null : windows.get(0)[0],
                windows.isEmpty() ? null : windows.get(0)[1],
                windows.size() > 1 ? windows.get(1)[0] : null,
                windows.size() > 1 ? windows.get(1)[1] : null,
                discussion == null ? null : discussion.replaceAll("\\s+", " ").strip(),
                launchDay,
                delayDay,
                group(NEXT, text, 1) == null ? null : group(NEXT, text, 1).strip(),
                List.copyOf(missing));
    }

    private static Day day(String section, String label, List<String> missing) {
        var pov = POV.matcher(section);
        var hasPov = pov.find();
        var temp = TEMP.matcher(section);
        var hasTemp = temp.find();
        var wind = WIND.matcher(section);
        var hasWind = wind.find();

        var clouds = new ArrayList<CloudLayer>();
        var cloud = CLOUD.matcher(section);
        while (cloud.find()) {
            clouds.add(new CloudLayer(cloud.group(1), cloud.group(2), number(cloud.group(3)), number(cloud.group(4))));
        }

        var day = new Day(
                hasPov ? Integer.valueOf(pov.group(2)) : null,
                hasPov ? concerns(pov.group(3)) : null,
                weatherVisibility(section),
                hasTemp ? Integer.valueOf(temp.group(1)) : null,
                hasTemp ? Integer.valueOf(temp.group(2)) : null,
                hasWind ? Integer.valueOf(wind.group(1)) : null,
                hasWind ? mph(wind.group(2), wind.group(4)) : null,
                hasWind ? mph(wind.group(3), wind.group(4)) : null,
                List.copyOf(clouds),
                group(RECOVERY, section, 1),
                group(SOLAR, section, 1));

        require(day.pov(), label + " PoV", missing);
        if (hasPov && pov.group(1) != null) {
            // Stored as the bound, and the forecast is PARTIAL so nobody reads it as exact
            missing.add(label + " PoV exact value (forecast says below " + day.pov() + "%)");
        }
        require(day.weatherVisibility(), label + " weather", missing);
        require(day.tempF(), label + " temp", missing);
        require(day.liftoffWindDir(), label + " liftoff wind", missing);
        require(day.boosterRecovery(), label + " booster recovery", missing);
        require(day.solarActivity(), label + " solar activity", missing);
        return day;
    }

    // Delay sections follow launch day, shortest delay first. Their sideways labels come out at the end of the
    // text, so the 24 hour one is found by rank. SLS forecasts may only have a 72 hour delay
    private static String delaySection(String text, String[] sections) {
        var label = DELAY_LABEL.matcher(text);
        var hours = new TreeSet<Integer>();
        while (label.find()) {
            hours.add(Integer.valueOf(label.group(1)));
        }
        if (hours.isEmpty()) {
            return sections.length > 2 ? sections[2] : null;
        }
        int index = 2 + new ArrayList<>(hours).indexOf(24);
        return index >= 2 && index < sections.length ? sections[index] : null;
    }

    private static String weatherVisibility(String section) {
        var combined = group(VISIBILITY, section, 1);
        if (combined != null) {
            return combined;
        }
        var weather = group(WEATHER_ONLY, section, 1);
        var visibility = group(VISIBILITY_ONLY, section, 1);
        return weather == null || visibility == null ? null : weather + " / " + visibility;
    }

    private static Integer mph(String value, String unit) {
        var speed = Integer.parseInt(value);
        return unit.equals("mph") ? speed : (int) Math.round(speed * MPH_PER_KNOT);
    }

    // Concerns are comma separated. "None" means no concerns, not a missing field
    private static List<String> concerns(String line) {
        var cleaned = line.strip();
        if (cleaned.isEmpty() || cleaned.equalsIgnoreCase("none")) {
            return List.of();
        }
        return Arrays.stream(cleaned.split("\\s*,\\s*")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static Instant issuedAt(String text) {
        var m = ISSUED.matcher(text);
        if (!m.find()) {
            return null;
        }
        return zulu(date(m.group(1)), m.group(2), m.group(3));
    }

    private static LocalDate date(String text) {
        return LocalDate.parse(text, text.contains("-") ? SHORT_DATE : LONG_DATE);
    }

    // The date printed is the local date. The Z time can fall on the next day
    private static Instant[] window(Matcher m) {
        var start = zulu(date(m.group(1)), m.group(2), m.group(3));
        var end = start.atZone(ZoneOffset.UTC).toLocalDate().atTime(hhmm(m.group(4))).toInstant(ZoneOffset.UTC);
        if (end.isBefore(start)) {
            end = end.plusSeconds(86400);
        }
        return new Instant[] {start, end};
    }

    private static Instant zulu(LocalDate localDate, String localTime, String zuluTime) {
        var z = hhmm(zuluTime);
        var date = z.isBefore(hhmm(localTime)) ? localDate.plusDays(1) : localDate;
        return date.atTime(z).toInstant(ZoneOffset.UTC);
    }

    private static LocalTime hhmm(String value) {
        return LocalTime.of(Integer.parseInt(value.substring(0, 2)) % 24, Integer.parseInt(value.substring(2)));
    }

    private static Integer number(String value) {
        return Integer.valueOf(value.replace(",", ""));
    }

    private static String group(Pattern pattern, String text, int group) {
        var m = pattern.matcher(text);
        return m.find() ? m.group(group).strip() : null;
    }

    private static void require(Object value, String field, List<String> missing) {
        if (value == null) {
            missing.add(field);
        }
    }
}
