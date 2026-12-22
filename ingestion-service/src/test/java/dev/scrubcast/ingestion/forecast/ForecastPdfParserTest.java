package dev.scrubcast.ingestion.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.ingestion.forecast.ParsedForecast.CloudLayer;
import dev.scrubcast.ingestion.forecast.ParsedForecast.Status;
import java.io.IOException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

// Real PDFs live in src/test/resources/forecasts. Add every new one here as it is downloaded
class ForecastPdfParserTest {

    private final ForecastPdfParser parser = new ForecastPdfParser();

    @Test
    void kf4LaunchMinus2() throws IOException {
        var f = parse("Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf");

        assertThat(f.status()).isEqualTo(Status.OK);
        assertThat(f.missing()).isEmpty();
        assertThat(f.mission()).isEqualTo("Falcon 9 KF-4");
        assertThat(f.issuedAt()).isEqualTo(Instant.parse("2026-12-17T16:00:00Z"));
        assertThat(f.validStart()).isEqualTo(Instant.parse("2026-12-19T08:49:00Z"));
        assertThat(f.validEnd()).isEqualTo(Instant.parse("2026-12-19T11:33:00Z"));
        assertThat(f.backupValidStart()).isEqualTo(Instant.parse("2026-12-20T08:22:00Z"));
        assertThat(f.backupValidEnd()).isEqualTo(Instant.parse("2026-12-20T11:06:00Z"));
        assertThat(f.discussion()).startsWith("The strong subtropical jet").endsWith("track into the Atlantic.");
        assertThat(f.nextForecast()).isEqualTo("18 December 2026");

        var day = f.launchDay();
        assertThat(day.pov()).isEqualTo(45);
        assertThat(day.concerns()).containsExactly("Thick Cloud Layers Rule", "Cumulus Cloud Rule");
        assertThat(day.weatherVisibility()).isEqualTo("Sct Showers / 7+ mi");
        assertThat(day.tempF()).isEqualTo(61);
        assertThat(day.humidityPct()).isEqualTo(83);
        assertThat(day.liftoffWindDir()).isEqualTo(320);
        assertThat(day.liftoffWindMinMph()).isEqualTo(18);
        assertThat(day.liftoffWindMaxMph()).isEqualTo(22);
        assertThat(day.clouds()).containsExactly(
                new CloudLayer("Cumulus", "Scattered", 2000, 12000),
                new CloudLayer("Altostratus", "Broken", 18000, 23000));
        assertThat(day.boosterRecovery()).isEqualTo("Low-Mod");
        assertThat(day.solarActivity()).isEqualTo("Low");

        var delay = f.delayDay();
        assertThat(delay.pov()).isEqualTo(10);
        assertThat(delay.concerns()).containsExactly("Cumulus Cloud Rule");
        assertThat(delay.liftoffWindDir()).isEqualTo(340);
        assertThat(delay.clouds()).extracting(CloudLayer::type).containsExactly("Cumulus", "Cirrostratus");
        assertThat(delay.boosterRecovery()).isEqualTo("Moderate");
    }

    // Values checked by eye against the PDF on 2026-12-18
    @Test
    void kf4LaunchMinus1() throws IOException {
        var f = parse("Falcon 9 KF-4 L-1 Forecast - 19 Dec Launch.pdf");

        assertThat(f.status()).isEqualTo(Status.OK);
        assertThat(f.issuedAt()).isEqualTo(Instant.parse("2026-12-18T14:00:00Z"));
        assertThat(f.validStart()).isEqualTo(Instant.parse("2026-12-19T08:49:00Z"));
        assertThat(f.nextForecast()).isEqualTo("As Required");
        assertThat(f.discussion()).startsWith("The strong subtropical jet").contains("by late morning on Saturday");
        assertThat(f.launchDay().pov()).isEqualTo(45);
        assertThat(f.launchDay().weatherVisibility()).isEqualTo("Isol Showers / 7+ mi");
        assertThat(f.delayDay().pov()).isEqualTo(5);
        assertThat(f.delayDay().concerns()).containsExactly("Cumulus Cloud Rule");
        assertThat(f.delayDay().liftoffWindDir()).isEqualTo(330);
        assertThat(f.delayDay().liftoffWindMinMph()).isEqualTo(15);
        assertThat(f.delayDay().liftoffWindMaxMph()).isEqualTo(20);
    }

    // 2022 layout from patrick.spaceforce.mil, downloaded by hand. Values checked by eye against the PDF on 2026-12-22
    @Test
    void crew5From2022() throws IOException {
        var f = parse("Falcon 9 NASA Crew-5 L-1 Forecast - 5 Oct Launch.pdf");

        assertThat(f.mission()).isEqualTo("Falcon 9 NASA Crew-5");
        assertThat(f.issuedAt()).isEqualTo(Instant.parse("2022-10-04T12:30:00Z"));
        assertThat(f.validStart()).isEqualTo(Instant.parse("2022-10-05T15:55:00Z"));
        assertThat(f.validEnd()).isEqualTo(Instant.parse("2022-10-05T16:05:00Z"));
        assertThat(f.discussion()).startsWith("Seasonably cool, dry air").endsWith("the same as the primary day.");
        assertThat(f.nextForecast()).isEqualTo("As required");

        // "<10%" is kept as the bound and the forecast is PARTIAL, so it is never read as exactly 10
        var day = f.launchDay();
        assertThat(day.pov()).isEqualTo(10);
        assertThat(day.concerns()).containsExactly("Cumulus Cloud Rule", "Flight Through Precipitation");
        assertThat(day.weatherVisibility()).isEqualTo("None / 7 miles");
        assertThat(day.tempF()).isEqualTo(76);
        assertThat(day.humidityPct()).isEqualTo(60);
        assertThat(day.liftoffWindDir()).isEqualTo(30);
        assertThat(day.liftoffWindMinMph()).isEqualTo(10);
        assertThat(day.liftoffWindMaxMph()).isEqualTo(15);
        assertThat(day.clouds()).containsExactly(new CloudLayer("Cumulus", "Few", 3000, 6000));
        assertThat(day.boosterRecovery()).isEqualTo("Low");

        // The 24 hour delay, not the 48 hour one after it
        var delay = f.delayDay();
        assertThat(delay.liftoffWindDir()).isEqualTo(10);
        assertThat(delay.humidityPct()).isEqualTo(55);
        assertThat(delay.liftoffWindMaxMph()).isEqualTo(12);

        assertThat(f.status()).isEqualTo(Status.PARTIAL);
        assertThat(f.missing()).containsExactlyInAnyOrder("backup window",
                "launch day PoV exact value (forecast says below 10%)", "24h delay PoV exact value (forecast says below 10%)");
    }

    // SLS: winds in knots at 132 ft, no booster to recover, and a 72 hour delay instead of 24
    @Test
    void artemis1From2022() throws IOException {
        var f = parse("SLS Artemis I L-1 Forecast - 16 Nov Launch.pdf");

        assertThat(f.mission()).isEqualTo("Space Launch System - Artemis I");
        assertThat(f.issuedAt()).isEqualTo(Instant.parse("2022-11-15T13:30:00Z"));
        assertThat(f.validStart()).isEqualTo(Instant.parse("2022-11-16T06:04:00Z"));
        assertThat(f.validEnd()).isEqualTo(Instant.parse("2022-11-16T08:04:00Z"));

        var day = f.launchDay();
        assertThat(day.pov()).isEqualTo(10);
        assertThat(day.concerns()).containsExactly("Cumulus Cloud Rule");
        assertThat(day.weatherVisibility()).isEqualTo("None / 7 mi.");
        assertThat(day.tempF()).isEqualTo(70);
        assertThat(day.liftoffWindDir()).isEqualTo(200);
        // 8 to 12 knots
        assertThat(day.liftoffWindMinMph()).isEqualTo(9);
        assertThat(day.liftoffWindMaxMph()).isEqualTo(14);
        assertThat(day.clouds()).containsExactly(
                new CloudLayer("Cumulus", "Scattered", 2000, 4500), new CloudLayer("Cirrus", "Scattered", 12000, 15000));
        assertThat(day.solarActivity()).isEqualTo("Low");

        // The 40% belongs to a 72 hour delay, so it must not land in the 24 hour column
        assertThat(f.delayDay()).isNull();
        assertThat(f.status()).isEqualTo(Status.PARTIAL);
        assertThat(f.missing()).containsExactlyInAnyOrder("backup window", "launch day booster recovery", "24h delay section");
    }

    @Test
    void missingSecondaryFieldsGivePartial() {
        var f = parser.parseText("""
                Mission: Falcon 9 Test
                Issued: 17-Dec-26 / 2100L (0200Z)
                Valid: 19-Dec-26 / 2330 – 0130L (0430 – 0630Z)
                Forecast Discussion: Quiet.
                Probability of Violating Weather Constraints1
                5% Primary Concerns: None
                """);

        assertThat(f.status()).isEqualTo(Status.PARTIAL);
        assertThat(f.launchDay().concerns()).isEmpty();
        assertThat(f.missing()).contains("backup window", "24h delay section", "launch day liftoff wind");
        // Local evening converts to the next UTC day
        assertThat(f.issuedAt()).isEqualTo(Instant.parse("2026-12-18T02:00:00Z"));
        assertThat(f.validStart()).isEqualTo(Instant.parse("2026-12-20T04:30:00Z"));
        assertThat(f.validEnd()).isEqualTo(Instant.parse("2026-12-20T06:30:00Z"));
    }

    @Test
    void pageWithoutAPovFails() {
        var f = parser.parseText("Some other document\nnothing useful");

        assertThat(f.status()).isEqualTo(Status.FAILED);
        assertThat(f.missing()).contains("valid window", "launch day section");
    }

    private ParsedForecast parse(String name) throws IOException {
        try (var in = getClass().getResourceAsStream("/forecasts/" + name)) {
            return parser.parse(in.readAllBytes());
        }
    }
}
