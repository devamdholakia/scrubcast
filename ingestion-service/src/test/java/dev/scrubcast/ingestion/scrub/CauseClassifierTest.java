package dev.scrubcast.ingestion.scrub;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CauseClassifierTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Scrubbed due to unfavorable weather. Now targeting Sunday. | WEATHER
            Standing down today because of cumulus clouds at the pad    | WEATHER
            Scrubbed for upper-level winds                              | WEATHER
            Unfavorable booster recovery weather, standing down        | RECOVERY
            Droneship not in position                                   | RECOVERY
            Boat in the hazard area                                     | RANGE
            Fouled range                                                | RANGE
            Abort due to a ground system sensor reading                 | TECHNICAL
            Standing down to replace a valve                            | TECHNICAL
            Now targeting December 20                                   | UNKNOWN
            """)
    void classifiesComments(String comment, ScrubCause expected) {
        assertThat(CauseClassifier.classify(Arrays.asList(comment)).cause()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Wxyz rocket news | UNKNOWN
            Arranged a crew  | UNKNOWN
            """)
    void matchesWholeWordsOnly(String comment, ScrubCause expected) {
        assertThat(CauseClassifier.classify(Arrays.asList(comment)).cause()).isEqualTo(expected);
    }

    @Test
    void newestMatchingTextWinsAndNullsAreSkipped() {
        var result = CauseClassifier.classify(Arrays.asList(null, "Now targeting Sunday", "Weather scrub", "Valve issue"));

        assertThat(result.cause()).isEqualTo(ScrubCause.WEATHER);
        assertThat(result.source()).isEqualTo("Weather scrub");
    }
}
