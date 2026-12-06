package dev.scrubcast.ingestion.metrics;

import dev.scrubcast.ingestion.queue.QueueClient;
import dev.scrubcast.ingestion.queue.QueueProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Publishes SQS depth for every queue, DLQs included, once a minute
@Component
public class QueueDepthMonitor {

    private static final Logger log = LoggerFactory.getLogger(QueueDepthMonitor.class);

    private final QueueClient queue;
    private final QueueProperties queues;
    private final IngestionMetrics metrics;

    public QueueDepthMonitor(QueueClient queue, QueueProperties queues, IngestionMetrics metrics) {
        this.queue = queue;
        this.queues = queues;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 5_000)
    public void refresh() {
        for (var name : queues.monitored()) {
            try {
                metrics.queueDepth(name, queue.depth(name));
            } catch (Exception e) {
                log.warn("Could not read depth of queue {}: {}", name, e.toString());
            }
        }
    }
}
