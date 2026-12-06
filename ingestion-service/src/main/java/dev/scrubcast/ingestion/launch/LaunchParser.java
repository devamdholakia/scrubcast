package dev.scrubcast.ingestion.launch;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

// Turns one LL2 launch object into our records, field names checked in docs/SOURCES.md
@Component
public class LaunchParser {

    public ParsedLaunch parse(JsonNode launch) {
        var info = new LaunchInfo(
                UUID.fromString(launch.path("id").asText()),
                launch.path("name").asText(),
                text(launch.at("/launch_service_provider/name")),
                text(launch.at("/rocket/configuration/name")),
                text(launch.at("/rocket/configuration/families/0/name")),
                text(launch.at("/pad/name")),
                integer(launch.at("/pad/location/id")),
                text(launch.at("/mission/type")),
                text(launch.at("/mission/orbit/abbrev")));

        var state = new LaunchState(
                text(launch.at("/status/abbrev")),
                instant(launch.path("net")),
                text(launch.at("/net_precision/abbrev")),
                instant(launch.path("window_start")),
                instant(launch.path("window_end")),
                text(launch.path("failreason")),
                integer(launch.path("probability")),
                text(launch.path("weather_concerns")));

        return new ParsedLaunch(info, state, hash(info, state, launch), launch.toString());
    }

    // Only fields that matter for scrubs and causes, so image or stats edits don't create snapshots
    private static String hash(LaunchInfo info, LaunchState state, JsonNode launch) {
        var parts = new ArrayList<String>(List.of(
                String.valueOf(info.name()),
                String.valueOf(info.pad()),
                String.valueOf(state)));
        for (var update : launch.path("updates")) {
            parts.add(update.path("id").asText());
        }
        return sha256(String.join("\n", parts));
    }

    private static String sha256(String value) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String text(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        var value = node.asText();
        return value.isBlank() ? null : value;
    }

    private static Integer integer(JsonNode node) {
        return node.isNumber() ? node.asInt() : null;
    }

    private static Instant instant(JsonNode node) {
        var value = text(node);
        return value == null ? null : Instant.parse(value);
    }
}
