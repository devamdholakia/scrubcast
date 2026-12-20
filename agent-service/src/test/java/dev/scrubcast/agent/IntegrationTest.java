package dev.scrubcast.agent;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

// Real Postgres with the ingestion service's migrations, fake LLM and model service over HTTP
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"scrubcast.scheduling.enabled=false", "scrubcast.llm.enabled=true", "spring.ai.model.embedding=none"})
@Import(IntegrationTest.Fakes.class)
public abstract class IntegrationTest {

    // Friday, December 18, 2026, 3 PM at the Cape
    protected static final Instant NOW = Instant.parse("2026-12-18T20:00:00Z");
    protected static final String KF4 = "11111111-1111-4111-8111-111111111111";
    protected static final String VANDENBERG = "22222222-2222-4222-8222-222222222222";
    protected static final String PREDICTION = """
            {"model_version": "pov-test", "launch_id": "x", "p_weather_scrub": 0.0944,
             "p_no_weather_scrub_by_backup": 0.9999, "based_on": "official_pov", "factors": [],
             "other_scrub_rate": {"rocket_family": "Falcon 9", "attempts": 395, "scrubs": 14, "rate": 0.0354}}""";

    protected static final HttpStub LLM = new HttpStub();
    protected static final HttpStub MODEL = new HttpStub();
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg16").asCompatibleSubstituteFor("postgres"));

    static {
        POSTGRES.start();
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("filesystem:../ingestion-service/src/main/resources/db/migration").load().migrate();
    }

    @Autowired
    protected JdbcClient jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.ai.anthropic.base-url", LLM::baseUrl);
        registry.add("scrubcast.model-service.base-url", MODEL::baseUrl);
    }

    @BeforeEach
    void seed() {
        LLM.reset();
        MODEL.reset();
        jdbc.sql("TRUNCATE launch, launch_snapshot, weather_forecast, scrub_event, launch_attempt, forecast_insight, llm_call, doc_chunk CASCADE").update();
        launch(KF4, "Falcon 9 | Amazon Leo (LF-04)", 12, "Cape Canaveral SFS, FL, USA", "2026-12-19T08:54:00Z");
        launch(VANDENBERG, "Falcon 9 | Starlink 17-1", 11, "Vandenberg SFB, CA, USA", "2026-12-20T08:00:00Z");
    }

    protected void launch(String id, String name, int locationId, String site, String net) {
        jdbc.sql("INSERT INTO launch (id, name, provider, rocket, pad, location_id) VALUES (:id::uuid, :name, 'SpaceX', 'Falcon 9', 'Space Launch Complex 40', :location)")
                .param("id", id).param("name", name).param("location", locationId).update();
        snapshot(id, net, "2026-12-18T19:00:00Z", site, null);
    }

    protected void snapshot(String id, String net, String polledAt, String site, Integer probability) {
        jdbc.sql("""
                INSERT INTO launch_snapshot (launch_id, polled_at, status, net, net_precision, window_start, window_end,
                                             probability, content_hash, raw_json)
                VALUES (:id::uuid, :polled::timestamptz, 'Go', :net::timestamptz, 'MIN', :net::timestamptz,
                        :net::timestamptz + interval '2 hours', :probability, 'h',
                        jsonb_build_object('pad', jsonb_build_object('location', jsonb_build_object('name', :site::text)),
                                           'mission', jsonb_build_object('description', 'A batch of internet satellites.')))""")
                .param("id", id).param("polled", polledAt).param("net", net).param("site", site)
                .param("probability", probability).update();
    }

    protected long forecast(String launchId, String file, String issued, int pov, String discussion) {
        return jdbc.sql("""
                INSERT INTO weather_forecast (pdf_sha256, pdf_s3_key, file_name, source, archived_at, launch_id, parse_status,
                    mission, issued_at, pov_primary, pov_24h, primary_concerns, liftoff_wind_min_mph, liftoff_wind_max_mph, discussion)
                VALUES (md5(:file), 'k', :file, 'manual', now(), :id::uuid, 'OK', 'KF-4', :issued::timestamptz, :pov, 10,
                        ARRAY['Cumulus Cloud Rule'], 10, 15, :discussion) RETURNING id""")
                .param("file", file).param("id", launchId).param("issued", issued).param("pov", pov)
                .param("discussion", discussion).query(Long.class).single();
    }

    @TestConfiguration
    static class Fakes {

        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        // Texts that share words land close together, no 80 MB download
        @Bean
        EmbeddingModel wordCountEmbeddings() {
            return new EmbeddingModel() {
                @Override
                public EmbeddingResponse call(EmbeddingRequest request) {
                    return new EmbeddingResponse(request.getInstructions().stream()
                            .map(text -> new Embedding(words(text), 0)).toList());
                }

                @Override
                public float[] embed(Document document) {
                    return words(document.getText());
                }
            };
        }

        private static float[] words(String text) {
            var vector = new float[384];
            for (var word : List.of(text.toLowerCase().split("\\W+"))) {
                vector[Math.floorMod(word.hashCode(), vector.length)]++;
            }
            return vector;
        }
    }
}
