package dev.scrubcast.agent.launch;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

// Every time the agent sees is already in Florida time, so it never converts time zones itself
public final class CapeTime {

    private static final ZoneId ZONE = ZoneId.of("America/New_York");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy", Locale.US);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US);
    private static final DateTimeFormatter FULL =
            DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy 'at' h:mm a z", Locale.US);

    private CapeTime() {}

    public static String format(OffsetDateTime time) {
        return time == null ? null : time.atZoneSameInstant(ZONE).format(FULL);
    }

    // LL2 fills in a placeholder time when only the day, month or quarter is known, so don't pass it on as real
    public static String planned(OffsetDateTime net, String precision) {
        if (net == null) {
            return "not set";
        }
        return switch (precision == null ? "" : precision) {
            case "SEC", "MIN", "HR" -> format(net);
            // Placeholders are midnight UTC, Florida time would show the day before
            case "DAY" -> net.withOffsetSameInstant(ZoneOffset.UTC).format(DAY) + ", time not set";
            case "M" -> "no earlier than " + net.withOffsetSameInstant(ZoneOffset.UTC).format(MONTH) + ", day not set";
            default -> "date not set";
        };
    }

    public static String day(OffsetDateTime time) {
        return time.atZoneSameInstant(ZONE).format(DAY);
    }
}
