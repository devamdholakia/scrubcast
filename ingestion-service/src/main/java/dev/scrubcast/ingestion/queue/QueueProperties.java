package dev.scrubcast.ingestion.queue;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("scrubcast.queues")
public record QueueProperties(String launchUpdates, String forecastPdfs, String weatherObs, List<String> monitored) {
}
