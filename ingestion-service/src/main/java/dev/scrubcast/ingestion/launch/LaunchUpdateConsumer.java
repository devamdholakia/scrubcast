package dev.scrubcast.ingestion.launch;

import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import dev.scrubcast.ingestion.queue.QueueClient;
import dev.scrubcast.ingestion.queue.QueueProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Reads launch-updates and stores snapshots. A message that keeps failing lands in the DLQ via the redrive policy
@Component
public class LaunchUpdateConsumer {

    private static final Logger log = LoggerFactory.getLogger(LaunchUpdateConsumer.class);
    private static final int LONG_POLL_SECONDS = 20;

    private final QueueClient queue;
    private final String queueName;
    private final LaunchIngester ingester;
    private final IngestionMetrics metrics;

    public LaunchUpdateConsumer(QueueClient queue, QueueProperties queues, LaunchIngester ingester,
            IngestionMetrics metrics) {
        this.queue = queue;
        this.queueName = queues.launchUpdates();
        this.ingester = ingester;
        this.metrics = metrics;
    }

    // No ShedLock here on purpose: SQS already hands each message to one consumer
    @Scheduled(fixedDelay = 1000)
    public void run() {
        drain(LONG_POLL_SECONDS);
    }

    public int drain(int waitSeconds) {
        var messages = queue.receive(queueName, 10, waitSeconds);
        for (var message : messages) {
            try {
                ingester.ingest(message.body());
                queue.delete(queueName, message);
            } catch (Exception e) {
                metrics.consumerFailure(queueName);
                log.error("Failed to ingest message {} from {}, leaving it for redelivery",
                        message.messageId(), queueName, e);
            }
        }
        return messages.size();
    }
}
