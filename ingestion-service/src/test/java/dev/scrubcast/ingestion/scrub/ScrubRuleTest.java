package dev.scrubcast.ingestion.scrub;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.ingestion.scrub.ScrubRule.Snapshot;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ScrubRuleTest {

    private static final Instant NET = Instant.parse("2026-12-19T08:53:00Z");

    @Test
    void netMovedADayLaterRightBeforeLaunchIsAScrub() {
        var move = ScrubRule.check(
                new Snapshot(NET.minusSeconds(7200), "Go", NET, "MIN"),
                new Snapshot(NET.minusSeconds(600), "Go", NET.plusSeconds(86400 - 1860), "MIN"));

        assertThat(move).hasValueSatisfying(m -> {
            assertThat(m.oldNet()).isEqualTo(NET);
            assertThat(m.hoursBeforeOldNet()).isEqualTo(0.17);
            assertThat(m.delayHours()).isEqualTo(23.48);
        });
    }

    @Test
    void scrubNoticedAfterTheOldNetStillCounts() {
        var move = ScrubRule.check(
                new Snapshot(NET.minusSeconds(600), "Go", NET, "MIN"),
                new Snapshot(NET.plusSeconds(3600), "Go", NET.plusSeconds(86400), "MIN"));

        assertThat(move).hasValueSatisfying(m -> assertThat(m.hoursBeforeOldNet()).isEqualTo(-1.0));
    }

    @Test
    void slideOfMinutesInsideTheWindowIsNotAScrub() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "Go", NET, "MIN"),
                new Snapshot(NET.minusSeconds(600), "Hold", NET.plusSeconds(1800), "MIN"))).isEmpty();
    }

    @Test
    void moveSeenDaysAheadIsAReschedule() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(4 * 86400), "Go", NET, "MIN"),
                new Snapshot(NET.minusSeconds(3 * 86400), "Go", NET.plusSeconds(86400), "MIN"))).isEmpty();
    }

    @Test
    void placeholderDatesAreIgnored() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "TBD", NET, "M"),
                new Snapshot(NET.minusSeconds(600), "TBD", NET.plusSeconds(86400), "M"))).isEmpty();
    }

    @Test
    void finishedLaunchesAndEarlierNetsAreIgnored() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(600), "Success", NET, "SEC"),
                new Snapshot(NET.plusSeconds(600), "Success", NET.plusSeconds(7200), "SEC"))).isEmpty();
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "Go", NET, "MIN"),
                new Snapshot(NET.minusSeconds(600), "Go", NET.minusSeconds(7200), "MIN"))).isEmpty();
    }
}
