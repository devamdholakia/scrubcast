package dev.scrubcast.ingestion.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.ingestion.IntegrationTest;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.core.sync.RequestBody;

// S3 (LocalStack) -> ForecastParseJob -> weather_forecast, using the real KF-4 PDF
class ForecastParseIT extends IntegrationTest {

    private static final UUID KF4 = UUID.fromString("00000000-0000-0000-0000-0000000000f4");
    private static final String PDF = "/forecasts/Falcon 9 KF-4 L-2 Forecast - 19 Dec Launch.pdf";

    @Autowired ForecastParseJob job;
    @Autowired ForecastRepository repository;
    @Autowired JdbcClient jdbc;
    @Autowired StringRedisTemplate redis;

    @BeforeEach
    void reset() {
        jdbc.sql("TRUNCATE launch_alert, scrub_event, forecast_insight, weather_forecast, launch_snapshot, launch").update();
        redis.delete(redis.keys("scrubcast:*"));
        DISCORD.respond(204, "");
        launchAtCape(KF4, "Falcon 9 Block 5 | Amazon Leo (LF-04)", Instant.parse("2026-12-19T08:53:00Z"));
    }

    @Test
    void realPdfParsesOkAndLinksToItsLaunch() throws IOException {
        var sha = archive(read(PDF));

        assertThat(job.parsePending()).isEqualTo(1);

        var row = jdbc.sql("""
                SELECT parse_status, pov_primary, pov_24h, array_to_string(primary_concerns, '|'), launch_id,
                    liftoff_wind_max_mph, valid_start, cloud_layers->0->>'type'
                FROM weather_forecast WHERE pdf_sha256 = :sha
                """)
                .param("sha", sha)
                .query((rs, n) -> rs.getString(1) + "," + rs.getInt(2) + "," + rs.getInt(3) + "," + rs.getString(4)
                        + "," + rs.getObject(5) + "," + rs.getInt(6) + "," + rs.getTimestamp(7).toInstant() + "," + rs.getString(8))
                .single();
        assertThat(row).isEqualTo("OK,45,10,Thick Cloud Layers Rule|Cumulus Cloud Rule," + KF4
                + ",22,2026-12-19T08:49:00Z,Cumulus");
        assertThat(DISCORD.received()).isEmpty();
    }

    @Test
    void notAPdfIsMarkedFailedAndAlerts() {
        archive("this is not a pdf".getBytes());

        job.parsePending();

        assertThat(jdbc.sql("SELECT parse_status FROM weather_forecast").query(String.class).single()).isEqualTo("FAILED");
        assertThat(DISCORD.received()).singleElement().asString().contains("FAILED");
    }

    @Test
    void missingS3ObjectStaysPendingForTheNextRun() {
        record("ab".repeat(32));

        assertThat(job.parsePending()).isZero();
        assertThat(jdbc.sql("SELECT parse_status FROM weather_forecast").query(String.class).single()).isEqualTo("PENDING");
    }

    @Test
    void twoLaunchesInTheWindowMeansNoLink() {
        launchAtCape(UUID.randomUUID(), "Another launch", Instant.parse("2026-12-19T10:00:00Z"));

        assertThat(repository.matchFloridaLaunch(Instant.parse("2026-12-19T08:49:00Z"), Instant.parse("2026-12-19T11:33:00Z")))
                .isEmpty();
    }

    private String archive(byte[] pdf) {
        var sha = sha256(pdf);
        try (var s3 = s3()) {
            s3.putObject(r -> r.bucket(BUCKET).key(ForecastPdfMessage.expectedKey(sha)), RequestBody.fromBytes(pdf));
        }
        record(sha);
        return sha;
    }

    private void record(String sha) {
        repository.recordPdf(new ForecastPdfMessage(sha, ForecastPdfMessage.expectedKey(sha), "test.pdf", "manual",
                Instant.parse("2026-12-17T21:00:00Z")));
    }

    private void launchAtCape(UUID id, String name, Instant net) {
        jdbc.sql("INSERT INTO launch (id, name, location_id) VALUES (:id, :name, 12)")
                .param("id", id).param("name", name).update();
        jdbc.sql("""
                INSERT INTO launch_snapshot (launch_id, polled_at, status, net, net_precision, content_hash, raw_json)
                VALUES (:id, now(), 'Go', :net, 'MIN', 'h', '{}')
                """)
                .param("id", id).param("net", Timestamp.from(net)).update();
    }

    private byte[] read(String resource) throws IOException {
        try (var in = getClass().getResourceAsStream(resource)) {
            return in.readAllBytes();
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
