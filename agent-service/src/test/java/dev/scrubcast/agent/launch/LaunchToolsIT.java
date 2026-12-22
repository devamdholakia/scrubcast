package dev.scrubcast.agent.launch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.scrubcast.agent.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class LaunchToolsIT extends IntegrationTest {

    @Autowired
    private LaunchTools tools;

    @Test
    void upcomingUsesTheNewestScheduleInFloridaTime() {
        snapshot(KF4, "2026-12-19T09:30:00Z", "2026-12-18T19:30:00Z", "Cape Canaveral SFS, FL, USA", null);

        assertThat(tools.getUpcomingLaunches(1).launches()).singleElement().satisfies(l -> {
            assertThat(l.launchId()).isEqualTo(KF4);
            assertThat(l.liftoff()).isEqualTo("Saturday, December 19, 2026 at 4:30 AM EST");
        });
        assertThat(tools.getUpcomingLaunches(2).launches()).hasSize(2);
    }

    @Test
    void placeholderDatesAreNotShownAsTimes() {
        var midnight = java.time.OffsetDateTime.parse("2026-12-31T00:00:00Z");
        assertThat(CapeTime.planned(midnight, "MIN")).isEqualTo("Wednesday, December 30, 2026 at 7:00 PM EST");
        assertThat(CapeTime.planned(midnight, "DAY")).isEqualTo("Thursday, December 31, 2026, time not set");
        assertThat(CapeTime.planned(midnight, "M")).isEqualTo("no earlier than December 2026, day not set");
        assertThat(CapeTime.planned(midnight, "Q4")).isEqualTo("date not set");
        assertThat(CapeTime.planned(null, null)).isEqualTo("not set");
    }

    @Test
    void launchShowsMissionAndScrubs() {
        jdbc.sql("""
                INSERT INTO scrub_event (launch_id, detected_at, old_net, new_net, hours_before_old_net, delay_hours, cause)
                VALUES (:id::uuid, now(), '2026-12-17T08:54:00Z', '2026-12-19T08:54:00Z', 1, 48, 'WEATHER')""")
                .param("id", KF4).update();

        var launch = tools.getLaunch(KF4);

        assertThat(launch.mission()).isEqualTo("A batch of internet satellites.");
        assertThat(launch.scrubsSeen()).extracting(LaunchTools.Scrub::cause).containsExactly("WEATHER");
    }

    @Test
    void unknownLaunchTellsTheModelWhatToDo() {
        assertThatThrownBy(() -> tools.getLaunch("KF-4")).hasMessageContaining("getUpcomingLaunches");
        assertThatThrownBy(() -> tools.getLaunch("33333333-3333-4333-8333-333333333333"))
                .hasMessageContaining("getUpcomingLaunches");
    }

    @Test
    void newestForecastComesWithThePreviousChance() {
        forecast(KF4, "KF-4 L-2.pdf", "2026-12-17T14:00:00Z", 60, "Old discussion.");
        forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "New discussion.");

        var forecast = tools.getOfficialForecast(KF4);

        assertThat(forecast.violationChancePercent()).isEqualTo(45);
        assertThat(forecast.previousViolationChancePercent()).isEqualTo(60);
        assertThat(forecast.discussion()).isEqualTo("New discussion.");
        assertThat(forecast.liftoffWindMph()).isEqualTo("10 to 15");
        assertThat(forecast.source()).contains("45th Weather Squadron", "KF-4 L-1.pdf");
    }

    @Test
    void withoutAPdfItUsesTheRelayedChanceFromBeforeLiftoff() {
        assertThat(tools.getOfficialForecast(KF4).note()).contains("No official forecast");

        snapshot(KF4, "2026-12-19T08:54:00Z", "2026-12-18T19:30:00Z", "Cape Canaveral SFS, FL, USA", 55);
        // Filled in after liftoff, so it must not count
        snapshot(KF4, "2026-12-19T08:54:00Z", "2026-12-19T12:00:00Z", "Cape Canaveral SFS, FL, USA", 70);

        var forecast = tools.getOfficialForecast(KF4);
        assertThat(forecast.violationChancePercent()).isEqualTo(45);
        assertThat(forecast.source()).isEqualTo("Launch Library 2");
    }

    @Test
    void predictionSendsTheForecastToTheModelService() {
        forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "Clouds.");
        MODEL.reply(200, PREDICTION);

        var prediction = tools.getScrubPrediction(KF4);

        assertThat(prediction.weatherScrubChancePercent()).isEqualByComparingTo("9.4");
        // 0.9999 must not turn into 100%
        assertThat(prediction.noWeatherScrubByNextDayPercent()).isEqualByComparingTo("99.9");
        assertThat(prediction.otherScrubRateBasis()).isEqualTo("14 of 395 past attempts, Falcon 9");
        assertThat(MODEL.received().getFirst()).contains("\"pov_pct\":45", "\"backup_pov_pct\":10");
    }

    @Test
    void predictionSaysWhyItIsMissing() {
        assertThat(tools.getScrubPrediction(VANDENBERG).note()).contains("only covers Cape Canaveral");
        MODEL.reply(500, "{}");
        assertThat(tools.getScrubPrediction(KF4).note()).contains("not answering");
    }

    @Test
    void historyCountsByPadAndRocket() {
        attempt("2026-01-01", "Space Launch Complex 40", "Falcon 9", "flown", "flown");
        attempt("2026-01-02", "Space Launch Complex 40", "Falcon 9", "scrub", "launch_weather");
        attempt("2026-01-03", "Space Launch Complex 40", "Falcon 9", "scrub", "unknown");
        attempt("2026-01-04", "Space Launch Complex 40", "Falcon 9", "slip", "launch_weather");
        attempt("2026-01-05", "Launch Complex 39A", "Falcon Heavy", "scrub", "other");

        var pad40 = tools.getLaunchHistory(null, "SLC-40", null, 2);
        // Flown plus weather scrub, the unknown scrub and the delay don't count
        assertThat(pad40.attempts()).isEqualTo(2);
        assertThat(pad40.launchesFlown()).isEqualTo(1);
        assertThat(pad40.weatherScrubs()).isEqualTo(1);
        assertThat(pad40.scrubsWithUnknownReason()).isEqualTo(1);
        assertThat(pad40.delaysOfADayOrSo()).isEqualTo(1);
        assertThat(pad40.weatherScrubPercentOfAttempts()).isEqualByComparingTo("50.0");
        assertThat(pad40.recentAttempts()).hasSize(2);

        assertThat(tools.getLaunchHistory("falcon heavy", "LC-39A", null, null).otherScrubs()).isEqualTo(1);
        assertThat(tools.getLaunchHistory("Atlas V", null, null, null).weatherScrubPercentOfAttempts()).isNull();
    }

    @Test
    void historyFindsAMissionByItsWords() {
        attempt("2026-11-29", "Space Launch Complex 40", "Falcon 9", "flown", "flown",
                "Falcon 9 Block 5 | Cygnus CRS-2 NG-25 (S.S. James Lovell)");
        attempt("2026-12-04", "Space Launch Complex 40", "Falcon 9", "flown", "flown", "Falcon 9 Block 5 | CHORUS");

        var ng25 = tools.getLaunchHistory(null, null, "cygnus  NG-25", null);
        assertThat(ng25.recentAttempts()).extracting(LaunchTools.Attempt::name).singleElement().asString().contains("NG-25");
        assertThat(ng25.filter()).endsWith("mission cygnus  NG-25");
        assertThat(tools.getLaunchHistory(null, null, "Cygnus NG-26", null).attempts()).isZero();
    }

    private void attempt(String day, String pad, String rocket, String kind, String reason) {
        attempt(day, pad, rocket, kind, reason, "Test");
    }

    private void attempt(String day, String pad, String rocket, String kind, String reason, String name) {
        jdbc.sql("""
                INSERT INTO launch_attempt (launch_id, at, name, site, pad, provider, rocket, kind, reason, reason_source)
                VALUES (gen_random_uuid(), :day::timestamptz, :name, 'Cape', :pad, 'SpaceX', :rocket, :kind, :reason, 'test')""")
                .param("day", day).param("pad", pad).param("rocket", rocket).param("kind", kind).param("reason", reason)
                .param("name", name).update();
    }
}
