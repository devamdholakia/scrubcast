package dev.scrubcast.ingestion.launch;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.github.resilience4j.retry.annotation.Retry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

// Fetches upcoming launches at the tracked sites from Launch Library 2, one request per call
@Component
public class Ll2Client {

    private final RestClient rest;
    private final Ll2Properties props;

    public Ll2Client(RestClient.Builder builder, Ll2Properties props) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.rest = builder
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.USER_AGENT, props.userAgent())
                .build();
        this.props = props;
    }

    // Rate limiter sits inside retry, so every real request uses a permit
    @Retry(name = "ll2")
    @CircuitBreaker(name = "ll2")
    @RateLimiter(name = "ll2")
    public String fetchUpcoming(Instant now) {
        var horizon = now.plus(props.horizonDays(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        return rest.get()
                .uri(uri -> uri.path("/launches/upcoming/")
                        .queryParam("location__ids", props.locationIds())
                        .queryParam("net__lte", horizon.toString())
                        .queryParam("mode", "detailed")
                        .queryParam("ordering", "net")
                        .queryParam("limit", 50)
                        .build())
                .retrieve()
                .body(String.class);
    }
}
