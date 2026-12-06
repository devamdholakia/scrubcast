package dev.scrubcast.ingestion.launch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

// Uses a real LL2 2.3.0 payload saved in src/test/resources
class LaunchParserTest {

    private final ObjectMapper json = new ObjectMapper();
    private final LaunchParser parser = new LaunchParser();
    private JsonNode launch;

    @BeforeEach
    void loadSample() throws IOException {
        try (var in = getClass().getResourceAsStream("/ll2/upcoming-detailed.json")) {
            launch = json.readTree(in).path("results").get(0);
        }
    }

    @Test
    void readsLaunchInfo() {
        var info = parser.parse(launch).info();

        assertThat(info.id()).isEqualTo(UUID.fromString("cb1762f0-90f4-4902-a5f6-655a7ade25bf"));
        assertThat(info.name()).isEqualTo("Falcon 9 Block 5 | SDA Tranche 2 Tracking Layer B");
        assertThat(info.provider()).isEqualTo("SpaceX");
        assertThat(info.rocket()).isEqualTo("Falcon 9");
        assertThat(info.rocketFamily()).isEqualTo("Falcon");
        assertThat(info.locationId()).isEqualTo(12);
        assertThat(info.orbit()).isEqualTo("PO");
    }

    @Test
    void readsLaunchState() {
        var state = parser.parse(launch).state();

        assertThat(state.status()).isEqualTo("TBD");
        assertThat(state.net()).isEqualTo(Instant.parse("2026-12-31T00:00:00Z"));
        assertThat(state.netPrecision()).isEqualTo("Y");
        assertThat(state.failReason()).as("empty strings become null").isNull();
        assertThat(state.probability()).isNull();
    }

    @Test
    void hashIsStableForTheSamePayload() {
        assertThat(parser.parse(launch).contentHash()).isEqualTo(parser.parse(launch.deepCopy()).contentHash());
    }

    @Test
    void hashChangesWhenNetMoves() {
        var moved = (ObjectNode) launch.deepCopy();
        moved.put("net", "2027-01-02T00:00:00Z");

        assertThat(parser.parse(moved).contentHash()).isNotEqualTo(parser.parse(launch).contentHash());
    }

    @Test
    void hashIgnoresCosmeticFields() {
        var edited = (ObjectNode) launch.deepCopy();
        edited.put("last_updated", "2030-01-01T00:00:00Z");
        edited.putNull("image");

        assertThat(parser.parse(edited).contentHash()).isEqualTo(parser.parse(launch).contentHash());
    }

    @Test
    void hashChangesWhenAnUpdateIsPosted() {
        var updated = (ObjectNode) launch.deepCopy();
        updated.withArray("updates").addObject().put("id", 999999).put("comment", "Standing down today");

        assertThat(parser.parse(updated).contentHash()).isNotEqualTo(parser.parse(launch).contentHash());
    }
}
