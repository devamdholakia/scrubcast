package dev.scrubcast.agent.knowledge;

import dev.scrubcast.agent.knowledge.KnowledgeStore.Chunk;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Keeps doc_chunk in step with the rules file, forecast discussions and launch descriptions
@Component
public class KnowledgeIndexer {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexer.class);
    // The embedding model only reads about 256 tokens
    static final int MAX_CHARS = 900;

    private static final String FORECASTS = """
            SELECT coalesce(mission, file_name) || ' forecast' AS title,
                   '45th Weather Squadron, ' || file_name AS source, discussion AS content
            FROM weather_forecast WHERE discussion IS NOT NULL""";
    private static final String LAUNCHES = """
            SELECT l.name AS title, 'Launch Library 2, ' || l.name AS source,
                   s.raw_json #>> '{mission,description}' AS content
            FROM launch l JOIN LATERAL (SELECT raw_json FROM launch_snapshot WHERE launch_id = l.id
                                        ORDER BY polled_at DESC, id DESC LIMIT 1) s ON true
            WHERE s.raw_json #>> '{mission,description}' <> ''""";

    private final JdbcClient jdbc;
    private final KnowledgeStore store;

    public KnowledgeIndexer(JdbcClient jdbc, KnowledgeStore store) {
        this.jdbc = jdbc;
        this.store = store;
    }

    record Document(String title, String source, String content) {}

    @Scheduled(fixedDelayString = "${scrubcast.jobs.knowledge-index}", initialDelay = 5_000)
    public void run() {
        int added = store.sync("RULE", rules()) + store.sync("FORECAST", chunks("FORECAST", FORECASTS))
                + store.sync("LAUNCH", chunks("LAUNCH", LAUNCHES));
        if (added > 0) {
            log.info("Indexed {} new knowledge chunks", added);
        }
    }

    // Blocks in the file look like "## title", "Source: link", then the text
    static List<Chunk> rules() {
        try {
            var file = new ClassPathResource("knowledge/launch-weather-rules.md")
                    .getContentAsString(StandardCharsets.UTF_8).replace("\r\n", "\n");
            return Arrays.stream(file.split("(?m)^## ")).skip(1).map(block -> {
                var lines = block.split("\n", 3);
                return new Chunk("RULE", lines[0].trim(), lines[1].replace("Source: ", "").trim(), lines[2].trim());
            }).toList();
        } catch (IOException e) {
            throw new IllegalStateException("Rules file is missing", e);
        }
    }

    private List<Chunk> chunks(String type, String sql) {
        return jdbc.sql(sql).query(Document.class).list().stream()
                .flatMap(d -> split(d.content()).stream().map(text -> new Chunk(type, d.title(), d.source(), text)))
                .toList();
    }

    // Whole sentences up to the limit
    static List<String> split(String text) {
        var parts = new ArrayList<String>();
        var current = new StringBuilder();
        for (var sentence : text.strip().split("(?<=[.!?])\\s+")) {
            if (!current.isEmpty() && current.length() + sentence.length() + 1 > MAX_CHARS) {
                parts.add(current.toString());
                current.setLength(0);
            }
            current.append(current.isEmpty() ? "" : " ").append(sentence);
        }
        if (!current.isEmpty()) {
            parts.add(current.toString());
        }
        return parts;
    }
}
