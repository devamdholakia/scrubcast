package dev.scrubcast.ingestion.launch;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import dev.scrubcast.ingestion.scrub.ScrubDetector;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Stores one launch-updates message, safe to run twice for the same message
@Service
public class LaunchIngester {

    private static final Logger log = LoggerFactory.getLogger(LaunchIngester.class);

    private final ObjectMapper json;
    private final LaunchParser parser;
    private final LaunchRepository repository;
    private final IngestionMetrics metrics;
    private final ScrubDetector scrubs;

    public LaunchIngester(ObjectMapper json, LaunchParser parser, LaunchRepository repository,
            IngestionMetrics metrics, ScrubDetector scrubs) {
        this.json = json;
        this.parser = parser;
        this.repository = repository;
        this.metrics = metrics;
        this.scrubs = scrubs;
    }

    // Returns true when a new snapshot was written
    @Transactional
    public boolean ingest(String message) throws JsonProcessingException {
        var node = json.readTree(message);
        var polledAt = Instant.parse(node.path("polledAt").asText());
        var launch = parser.parse(node.path("launch"));

        repository.upsert(launch.info());
        var unchanged = repository.latestHash(launch.info().id())
                .filter(launch.contentHash()::equals)
                .isPresent();
        if (unchanged) {
            return false;
        }

        repository.insertSnapshot(launch, polledAt);
        metrics.snapshotCreated();
        log.info("New snapshot for {} ({}): status={} net={}", launch.info().name(), launch.info().id(),
                launch.state().status(), launch.state().net());
        scrubs.detect(launch.info().id());
        return true;
    }
}
