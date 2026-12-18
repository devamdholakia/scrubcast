package dev.scrubcast.ingestion.archive;

import dev.scrubcast.ingestion.config.AwsProperties;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;

// Read side of the raw S3 archive. Uploads happen on the owner's PC (scripts/import_forecasts.py)
@Component
public class RawArchive {

    private final S3Client s3;
    private final String bucket;

    public RawArchive(S3Client s3, AwsProperties aws) {
        this.s3 = s3;
        this.bucket = aws.rawBucket();
    }

    @Retry(name = "s3")
    public byte[] get(String key) {
        return s3.getObjectAsBytes(r -> r.bucket(bucket).key(key)).asByteArray();
    }
}
