package dev.scrubcast.agent.launch;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

// Asks the Python model service for a scrub chance
@Component
public class ScrubModelClient {

    private final RestClient http;

    public ScrubModelClient(@Value("${scrubcast.model-service.base-url}") String baseUrl) {
        // uvicorn doesn't speak the HTTP/2 upgrade the JDK client tries first
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build());
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public record OtherScrubRate(String rocket_family, int attempts, int scrubs, double rate) {}

    public record Prediction(String model_version, double p_weather_scrub, Double p_no_weather_scrub_by_backup,
            OtherScrubRate other_scrub_rate) {}

    public Prediction predict(UUID launchId, String rocket, Integer povPct, Integer backupPovPct) {
        var features = new java.util.HashMap<String, Object>(Map.of("launch_id", launchId.toString()));
        features.put("rocket", rocket);
        features.put("pov_pct", povPct);
        features.put("backup_pov_pct", backupPovPct);
        return http.post().uri("/predict").contentType(MediaType.APPLICATION_JSON).body(features)
                .retrieve().body(Prediction.class);
    }
}
