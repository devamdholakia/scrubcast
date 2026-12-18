package dev.scrubcast.ingestion.weather;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

// Hourly forecast for one point from Open-Meteo, free and keyless
@Component
public class OpenMeteoClient {

    static final String HOURLY = "temperature_2m,cloud_cover,precipitation_probability,cape,wind_speed_10m,wind_gusts_10m";

    private final RestClient rest;
    private final WeatherProperties props;

    public OpenMeteoClient(RestClient.Builder builder, WeatherProperties props) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.rest = builder
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.USER_AGENT, props.userAgent())
                .build();
        this.props = props;
    }

    @Retry(name = "openmeteo")
    @CircuitBreaker(name = "openmeteo")
    public String fetchHourly() {
        return rest.get()
                .uri(uri -> uri.path("/v1/forecast")
                        .queryParam("latitude", props.latitude())
                        .queryParam("longitude", props.longitude())
                        .queryParam("hourly", HOURLY)
                        .queryParam("wind_speed_unit", "mph")
                        .queryParam("temperature_unit", "fahrenheit")
                        .queryParam("timezone", "UTC")
                        .queryParam("forecast_days", props.forecastDays())
                        .build())
                .retrieve()
                .body(String.class);
    }
}
