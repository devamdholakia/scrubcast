package dev.scrubcast.ingestion;

import java.util.Map;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

// Shared containers, started once for the whole test run so the Spring context can be reused
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "scrubcast.scheduling.enabled=false",
            "resilience4j.retry.instances.ll2.max-attempts=1",
            "resilience4j.circuitbreaker.instances.ll2.minimum-number-of-calls=1000",
            "resilience4j.ratelimiter.instances.ll2.limit-for-period=1000",
            "resilience4j.retry.instances.openmeteo.max-attempts=1",
            "resilience4j.retry.instances.discord.max-attempts=1",
            "resilience4j.retry.instances.s3.max-attempts=1",
            "resilience4j.circuitbreaker.instances.openmeteo.minimum-number-of-calls=1000",
            "resilience4j.circuitbreaker.instances.discord.minimum-number-of-calls=1000"
        })
public abstract class IntegrationTest {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg16").asCompatibleSubstituteFor("postgres"));
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    static final LocalStackContainer LOCALSTACK = new LocalStackContainer(
            DockerImageName.parse("localstack/localstack:4.14.0"))
            .withServices(LocalStackContainer.Service.SQS, LocalStackContainer.Service.S3);

    protected static final Ll2Stub LL2 = new Ll2Stub();
    protected static final HttpStub OPEN_METEO = new HttpStub("/v1/forecast");
    protected static final HttpStub DISCORD = new HttpStub("/webhook");
    protected static final String BUCKET = "scrubcast-raw-test";

    static {
        POSTGRES.start();
        REDIS.start();
        LOCALSTACK.start();
        // The SDK's default chain reads these, same as env vars in prod
        System.setProperty("aws.accessKeyId", LOCALSTACK.getAccessKey());
        System.setProperty("aws.secretAccessKey", LOCALSTACK.getSecretKey());
        createQueues();
        createBucket();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("scrubcast.aws.endpoint", () -> LOCALSTACK.getEndpoint().toString());
        registry.add("scrubcast.aws.region", LOCALSTACK::getRegion);
        registry.add("scrubcast.ll2.base-url", LL2::baseUrl);
        registry.add("scrubcast.weather.base-url", OPEN_METEO::baseUrl);
        registry.add("scrubcast.alerts.discord-webhook-url", DISCORD::url);
        registry.add("scrubcast.aws.raw-bucket", () -> BUCKET);
    }

    // Mirrors infra/localstack/init-aws.sh, but with one receive before the DLQ so tests run fast
    private static void createQueues() {
        try (var sqs = SqsClient.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .build()) {
            for (var queue : new String[] {"launch-updates", "forecast-pdfs", "weather-obs"}) {
                var dlqUrl = sqs.createQueue(r -> r.queueName(queue + "-dlq")).queueUrl();
                var dlqArn = sqs.getQueueAttributes(r -> r.queueUrl(dlqUrl).attributeNames(QueueAttributeName.QUEUE_ARN))
                        .attributes().get(QueueAttributeName.QUEUE_ARN);
                var redrive = "{\"deadLetterTargetArn\":\"%s\",\"maxReceiveCount\":\"1\"}".formatted(dlqArn);
                sqs.createQueue(r -> r.queueName(queue).attributes(Map.of(
                        QueueAttributeName.REDRIVE_POLICY, redrive,
                        QueueAttributeName.VISIBILITY_TIMEOUT, "1")));
            }
        }
    }

    private static void createBucket() {
        try (var s3 = s3()) {
            s3.createBucket(r -> r.bucket(BUCKET));
        }
    }

    protected static S3Client s3() {
        return S3Client.builder()
                .endpointOverride(LOCALSTACK.getEndpoint())
                .forcePathStyle(true)
                .region(Region.of(LOCALSTACK.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(LOCALSTACK.getAccessKey(), LOCALSTACK.getSecretKey())))
                .build();
    }
}
