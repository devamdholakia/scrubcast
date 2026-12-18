package dev.scrubcast.ingestion.config;

import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

// Credentials come from the default chain: env vars locally, the instance role on AWS
@Configuration
public class AwsConfig {

    @Bean
    SqsClient sqsClient(AwsProperties aws) {
        var builder = SqsClient.builder().region(Region.of(aws.region()));
        if (aws.hasEndpointOverride()) {
            builder.endpointOverride(URI.create(aws.endpoint()));
        }
        return builder.build();
    }

    // Path style only for LocalStack, real S3 uses virtual hosted buckets
    @Bean
    S3Client s3Client(AwsProperties aws) {
        var builder = S3Client.builder().region(Region.of(aws.region()));
        if (aws.hasEndpointOverride()) {
            builder.endpointOverride(URI.create(aws.endpoint())).forcePathStyle(true);
        }
        return builder.build();
    }
}
