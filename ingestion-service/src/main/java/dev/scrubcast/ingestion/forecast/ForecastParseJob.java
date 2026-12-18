package dev.scrubcast.ingestion.forecast;

import dev.scrubcast.ingestion.alert.Alerter;
import dev.scrubcast.ingestion.archive.RawArchive;
import dev.scrubcast.ingestion.forecast.ParsedForecast.Status;
import dev.scrubcast.ingestion.metrics.IngestionMetrics;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Parses every PENDING forecast PDF. Set a row back to PENDING to reparse it from the raw archive
@Component
public class ForecastParseJob {

    private static final Logger log = LoggerFactory.getLogger(ForecastParseJob.class);
    private static final int BATCH = 20;

    private final ForecastRepository repository;
    private final RawArchive archive;
    private final ForecastPdfParser parser;
    private final IngestionMetrics metrics;
    private final Alerter alerter;

    public ForecastParseJob(ForecastRepository repository, RawArchive archive, ForecastPdfParser parser,
            IngestionMetrics metrics, Alerter alerter) {
        this.repository = repository;
        this.archive = archive;
        this.parser = parser;
        this.metrics = metrics;
        this.alerter = alerter;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 20_000)
    @SchedulerLock(name = "forecastParseJob", lockAtMostFor = "10m")
    public void tick() {
        parsePending();
    }

    // Returns how many rows got a final status
    public int parsePending() {
        var done = 0;
        for (var row : repository.pending(BATCH)) {
            byte[] pdf;
            try {
                pdf = archive.get(row.s3Key());
            } catch (Exception e) {
                // Stays PENDING and is tried again next minute
                log.warn("Could not fetch {} from S3: {}", row.s3Key(), e.toString());
                alerter.send("forecast-fetch-" + row.sha256(), "Could not fetch forecast PDF %s from S3: %s"
                        .formatted(row.fileName(), e.getMessage()));
                continue;
            }
            parse(row, pdf);
            done++;
        }
        return done;
    }

    private void parse(ForecastRepository.PendingPdf row, byte[] pdf) {
        ParsedForecast parsed = null;
        String error = null;
        try {
            parsed = parser.parse(pdf);
        } catch (Exception e) {
            error = e.toString();
        }
        var status = parsed == null ? Status.FAILED : parsed.status();
        Optional<UUID> launch = parsed == null || parsed.validStart() == null
                ? Optional.empty()
                : repository.matchFloridaLaunch(parsed.validStart(), parsed.validEnd());

        repository.saveParse(row.id(), status, parsed, launch.orElse(null), error);
        metrics.forecastParsed(status.name());
        log.info("Parsed forecast {} as {}, launch {}", row.fileName(), status, launch.orElse(null));

        if (status != Status.OK) {
            var detail = parsed == null ? error : "missing " + String.join(", ", parsed.missing());
            alerter.send("forecast-parse-" + row.sha256(), "Forecast PDF %s parsed as %s (%s). The raw PDF is kept in S3"
                    .formatted(row.fileName(), status, detail));
        }
    }
}
