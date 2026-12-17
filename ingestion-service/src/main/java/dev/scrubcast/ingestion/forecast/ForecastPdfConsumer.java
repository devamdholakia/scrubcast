package dev.scrubcast.ingestion.forecast;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import dev.scrubcast.ingestion.queue.QueueClient;
import dev.scrubcast.ingestion.queue.QueueProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Reads forecast-pdfs and records each archived PDF once. Bad messages land in the DLQ via the redrive policy
@Component
public class ForecastPdfConsumer {

    private static final Logger log = LoggerFactory.getLogger(ForecastPdfConsumer.class);
    private static final int LONG_POLL_SECONDS = 20;

    private final QueueClient queue;
    private final String queueName;
    private final ForecastRepository repository;
    private final ObjectMapper json;
    private final IngestionMetrics metrics;

    public ForecastPdfConsumer(QueueClient queue, QueueProperties queues, ForecastRepository repository,
            ObjectMapper json, IngestionMetrics metrics) {
        this.queue = queue;
        this.queueName = queues.forecastPdfs();
        this.repository = repository;
        this.json = json;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelay = 1000)
    public void run() {
        drain(LONG_POLL_SECONDS);
    }

    public int drain(int waitSeconds) {
        var messages = queue.receive(queueName, 10, waitSeconds);
        for (var message : messages) {
            try {
                var pdf = json.readValue(message.body(), ForecastPdfMessage.class);
                if (repository.recordPdf(pdf)) {
                    metrics.forecastPdfRecorded();
                    log.info("Recorded forecast PDF {} ({})", pdf.fileName(), pdf.sha256());
                } else {
                    log.info("Forecast PDF {} already recorded", pdf.sha256());
                }
                queue.delete(queueName, message);
            } catch (Exception e) {
                metrics.consumerFailure(queueName);
                log.error("Failed to record message {} from {}, leaving it for redelivery",
                        message.messageId(), queueName, e);
            }
        }
        return messages.size();
    }
}
