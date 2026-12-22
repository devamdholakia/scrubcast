package dev.scrubcast.agent.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class GroundingCheckTest {

    private static List<String> check(String answer, String... results) {
        return GroundingCheck.ungrounded(answer, "Will it go within 48 hours?", List.of(results));
    }

    @Test
    void numbersFromToolsPass() {
        assertThat(check("Falcon 9 has a 45% violation chance at 3:54 AM.",
                "{\"name\":\"Falcon 9\",\"violation\":45,\"at\":\"3:54 AM\"}")).isEmpty();
    }

    @Test
    void madeUpNumbersAreFound() {
        assertThat(check("There is a 30% chance, down from 45%.", "{\"violation\":45}")).containsExactly("30");
    }

    @Test
    void roundingIsFineButOnlyCorrectRounding() {
        assertThat(check("About 9%.", "9.4")).isEmpty();
        assertThat(check("About 10%.", "9.4")).containsExactly("10");
        assertThat(check("Exactly 9.45%.", "9.4")).containsExactly("9.45");
    }

    @Test
    void thousandsSeparatorsMatchPlainNumbers() {
        assertThat(check("Over 1,500 volts.", "1500")).isEmpty();
        assertThat(check("Over 4,500 feet.", "4,500 feet")).isEmpty();
    }

    @Test
    void numbersFromTheQuestionPass() {
        assertThat(check("I can't see 48 hours ahead.")).isEmpty();
    }

    @Test
    void digitsInsideIdsAndLinksDontCount() {
        assertThat(check("It is 77%.", "{\"launchId\":\"77777777-7777-4777-8777-777777777777\"}")).containsExactly("77");
        assertThat(check("It is 2021.", "https://nasa.gov/2021/sheet.pdf")).containsExactly("2021");
    }

    @Test
    void squadronNameAndListMarkersAreNotNumbers() {
        assertThat(check("1. The 45th Weather Squadron has no forecast.")).isEmpty();
    }

    @Test
    void rocketNamesAreNotNumbers() {
        assertThat(check("Falcon 9 Block 5 rules apply.")).isEmpty();
        // Only the name, a number after it is still checked
        assertThat(check("Falcon 9 has 7 engines.")).containsExactly("7");
    }
}
