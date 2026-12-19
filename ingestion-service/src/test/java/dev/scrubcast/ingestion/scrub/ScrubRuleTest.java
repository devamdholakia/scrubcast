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
                new Snapshot(NET.minusSeconds(7200), "Go", NET, "MIN", NET),
                new Snapshot(NET.minusSeconds(600), "Go", NET.plusSeconds(86400 - 1860), "MIN", NET));

        assertThat(move).hasValueSatisfying(m -> {
            assertThat(m.oldNet()).isEqualTo(NET);
            assertThat(m.hoursBeforeOldNet()).isEqualTo(0.17);
            assertThat(m.delayHours()).isEqualTo(23.48);
        });
    }

    @Test
    void scrubNoticedAfterTheOldNetStillCounts() {
        var move = ScrubRule.check(
                new Snapshot(NET.minusSeconds(600), "Go", NET, "MIN", NET),
                new Snapshot(NET.plusSeconds(3600), "Go", NET.plusSeconds(86400), "MIN", NET));

        assertThat(move).hasValueSatisfying(m -> assertThat(m.hoursBeforeOldNet()).isEqualTo(-1.0));
    }

    @Test
    void slideOfMinutesInsideTheWindowIsNotAScrub() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "Go", NET, "MIN", NET),
                new Snapshot(NET.minusSeconds(600), "Hold", NET.plusSeconds(1800), "MIN", NET))).isEmpty();
    }

    // Polls, NETs and window recorded on the box on 2026-12-19. It flew at 11:18
    @Test
    void kf4SlippingInsideItsWindowIsNotAScrub() {
        var end = Instant.parse("2026-12-19T11:18:00Z");
        var polls = new String[][] {
            {"2026-12-19T07:28:52Z", "2026-12-19T08:54:00Z"},
            {"2026-12-19T08:19:32Z", "2026-12-19T09:19:00Z"},
            {"2026-12-19T08:44:47Z", "2026-12-19T10:52:00Z"},
            {"2026-12-19T10:18:44Z", "2026-12-19T11:18:00Z"}};

        for (var i = 1; i < polls.length; i++) {
            assertThat(ScrubRule.check(
                    new Snapshot(Instant.parse(polls[i - 1][0]), "Go", Instant.parse(polls[i - 1][1]), "MIN", end),
                    new Snapshot(Instant.parse(polls[i][0]), "Go", Instant.parse(polls[i][1]), "MIN", end))).isEmpty();
        }
    }

    @Test
    void movePastTheWindowIsAScrubAndAMissingWindowFallsBackToTheDelay() {
        var later = new Snapshot(NET.minusSeconds(600), "Go", NET.plusSeconds(86400), "MIN", null);

        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "Go", NET, "MIN", NET.plusSeconds(8700)), later)).isPresent();
        assertThat(ScrubRule.check(new Snapshot(NET.minusSeconds(3600), "Go", NET, "MIN", null), later)).isPresent();
    }

    @Test
    void moveSeenDaysAheadIsAReschedule() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(4 * 86400), "Go", NET, "MIN", NET),
                new Snapshot(NET.minusSeconds(3 * 86400), "Go", NET.plusSeconds(86400), "MIN", NET))).isEmpty();
    }

    @Test
    void placeholderDatesAreIgnored() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "TBD", NET, "M", NET),
                new Snapshot(NET.minusSeconds(600), "TBD", NET.plusSeconds(86400), "M", NET))).isEmpty();
    }

    @Test
    void finishedLaunchesAndEarlierNetsAreIgnored() {
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(600), "Success", NET, "SEC", NET),
                new Snapshot(NET.plusSeconds(600), "Success", NET.plusSeconds(7200), "SEC", NET))).isEmpty();
        assertThat(ScrubRule.check(
                new Snapshot(NET.minusSeconds(3600), "Go", NET, "MIN", NET),
                new Snapshot(NET.minusSeconds(600), "Go", NET.minusSeconds(7200), "MIN", NET))).isEmpty();
    }
}
