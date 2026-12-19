package dev.scrubcast.ingestion.scrub;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

// Walks a launch's snapshots in order and records every scrub. Safe to rerun over everything
@Service
public class ScrubDetector {

    private static final Logger log = LoggerFactory.getLogger(ScrubDetector.class);

    // Editor comments about a scrub usually land a little before or after the NET moves
    private static final Duration COMMENTS_BEFORE = Duration.ofHours(6);
    private static final Duration COMMENTS_AFTER = Duration.ofHours(24);

    private final ScrubRepository repository;
    private final ObjectMapper json;
    private final IngestionMetrics metrics;

    public ScrubDetector(ScrubRepository repository, ObjectMapper json, IngestionMetrics metrics) {
        this.repository = repository;
        this.json = json;
        this.metrics = metrics;
    }

    // Rules may have changed since the last run, so rebuild on every start
    @EventListener(ApplicationReadyEvent.class)
    public void rebuildOnStartup() {
        log.info("Scrub detection over stored snapshots found {} new scrubs", detectAll());
    }

    public int detectAll() {
        return repository.launchesWithSeveralSnapshots().stream().mapToInt(this::detect).sum();
    }

    // Returns the number of new scrub events
    public int detect(UUID launchId) {
        var snapshots = repository.snapshots(launchId);
        var created = 0;
        var found = new HashSet<Instant>();
        for (var i = 1; i < snapshots.size(); i++) {
            var before = snapshots.get(i - 1);
            var move = ScrubRule.check(before, snapshots.get(i));
            if (move.isEmpty()) {
                continue;
            }
            found.add(move.get().oldNet());
            var cause = CauseClassifier.classify(texts(launchId, before.polledAt(), move.get().detectedAt()));
            if (repository.save(launchId, move.get(), cause)) {
                created++;
                metrics.scrubDetected();
                log.info("Scrub detected for {}: NET {} -> {}, cause {}", launchId, move.get().oldNet(),
                        move.get().newNet(), cause.cause());
            }
        }
        var removed = repository.removeExcept(launchId, found);
        if (removed > 0) {
            log.info("Removed {} scrub events for {} that the current rule rejects", removed, launchId);
        }
        return created;
    }

    // Comments from around the scrub, newest first, then failreason
    private List<String> texts(UUID launchId, Instant from, Instant detectedAt) {
        var texts = new ArrayList<String>();
        var latest = repository.latest(launchId);
        if (latest.isEmpty()) {
            return texts;
        }
        try {
            var start = from.minus(COMMENTS_BEFORE);
            var end = detectedAt.plus(COMMENTS_AFTER);
            var comments = new ArrayList<Comment>();
            for (var update : json.readTree(latest.get().rawJson()).path("updates")) {
                var created = Instant.parse(update.path("created_on").asText());
                if (!created.isBefore(start) && !created.isAfter(end)) {
                    comments.add(new Comment(created, update.path("comment").asText()));
                }
            }
            comments.sort(Comparator.comparing(Comment::createdOn).reversed());
            comments.forEach(c -> texts.add(c.text()));
        } catch (Exception e) {
            log.warn("Could not read updates for {}: {}", launchId, e.toString());
        }
        texts.add(latest.get().failReason());
        return texts;
    }

    private record Comment(Instant createdOn, String text) {
    }
}
