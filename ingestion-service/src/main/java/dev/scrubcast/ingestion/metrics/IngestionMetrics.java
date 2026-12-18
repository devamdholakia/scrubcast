package dev.scrubcast.ingestion.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

// All ingestion metrics in one place, scraped by Prometheus at /actuator/prometheus
@Component
public class IngestionMetrics {

    private final MeterRegistry registry;
    private final Map<String, AtomicLong> lastSuccess = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> expectedInterval = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> queueDepth = new ConcurrentHashMap<>();
    private final Counter snapshots;
    private final Counter forecastPdfs;
    private final Counter scrubs;

    public IngestionMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.snapshots = Counter.builder("scrubcast.launch.snapshots.created").register(registry);
        this.forecastPdfs = Counter.builder("scrubcast.forecast.pdfs.recorded").register(registry);
        this.scrubs = Counter.builder("scrubcast.scrub.events.detected").register(registry);
        // Registered at zero up front, or Prometheus misses the first increment
        for (var status : new String[] {"OK", "PARTIAL", "FAILED"}) {
            Counter.builder("scrubcast.forecast.parse").tag("status", status).register(registry);
        }
        for (var outcome : new String[] {"sent", "logged", "failed"}) {
            Counter.builder("scrubcast.alerts").tag("outcome", outcome).register(registry);
        }
        Counter.builder("scrubcast.weather.rows.stored").register(registry);
    }

    public Timer.Sample startPoll() {
        return Timer.start(registry);
    }

    public void pollSucceeded(String source, Timer.Sample sample, Instant at) {
        sample.stop(pollTimer(source, "success"));
        lastSuccess(source, at);
    }

    // Also set on every tick from Redis, so the gauge is right straight after a restart
    public void lastSuccess(String source, Instant at) {
        gauge(lastSuccess, "scrubcast.poll.last.success.seconds", "source", source).set(at.getEpochSecond());
    }

    public void pollFailed(String source, Timer.Sample sample) {
        sample.stop(pollTimer(source, "failure"));
    }

    // Lets Grafana tell a healthy quiet poller from a stuck one
    public void expectedInterval(String source, Duration interval) {
        gauge(expectedInterval, "scrubcast.poll.expected.interval.seconds", "source", source)
                .set(interval.toSeconds());
    }

    public void queueDepth(String queue, long depth) {
        gauge(queueDepth, "scrubcast.queue.depth", "queue", queue).set(depth);
    }

    public void snapshotCreated() {
        snapshots.increment();
    }

    public void forecastPdfRecorded() {
        forecastPdfs.increment();
    }

    public void scrubDetected() {
        scrubs.increment();
    }

    public void forecastParsed(String status) {
        Counter.builder("scrubcast.forecast.parse").tag("status", status).register(registry).increment();
    }

    public void weatherRowsStored(int rows) {
        Counter.builder("scrubcast.weather.rows.stored").register(registry).increment(rows);
    }

    public void alert(String outcome) {
        Counter.builder("scrubcast.alerts").tag("outcome", outcome).register(registry).increment();
    }

    public void consumerFailure(String queue) {
        Counter.builder("scrubcast.queue.consumer.failures").tag("queue", queue).register(registry).increment();
    }

    private Timer pollTimer(String source, String outcome) {
        return Timer.builder("scrubcast.poll.duration")
                .tag("source", source)
                .tag("outcome", outcome)
                .register(registry);
    }

    private AtomicLong gauge(Map<String, AtomicLong> values, String name, String tag, String key) {
        return values.computeIfAbsent(key, k -> {
            var value = new AtomicLong();
            Gauge.builder(name, value, AtomicLong::get).tag(tag, k).register(registry);
            return value;
        });
    }
}
