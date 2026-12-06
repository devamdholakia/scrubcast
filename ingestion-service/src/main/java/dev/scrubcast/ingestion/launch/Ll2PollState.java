package dev.scrubcast.ingestion.launch;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// Poll times and the last LL2 response, kept in Redis so restarts don't trigger extra requests
@Component
public class Ll2PollState {

    private static final String LAST_SUCCESS = "scrubcast:ll2:last-success";
    private static final String LAST_FAILURE = "scrubcast:ll2:last-failure";
    private static final String LAST_RESPONSE = "scrubcast:ll2:upcoming";
    private static final Duration RESPONSE_TTL = Duration.ofHours(2);

    private final StringRedisTemplate redis;

    public Ll2PollState(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public Optional<Instant> lastSuccess() {
        return read(LAST_SUCCESS);
    }

    public Optional<Instant> lastFailure() {
        return read(LAST_FAILURE);
    }

    public void recordSuccess(Instant at, String body) {
        redis.opsForValue().set(LAST_SUCCESS, at.toString());
        redis.opsForValue().set(LAST_RESPONSE, body, RESPONSE_TTL);
    }

    public void recordFailure(Instant at) {
        redis.opsForValue().set(LAST_FAILURE, at.toString());
    }

    public Optional<String> lastResponse() {
        return Optional.ofNullable(redis.opsForValue().get(LAST_RESPONSE));
    }

    private Optional<Instant> read(String key) {
        return Optional.ofNullable(redis.opsForValue().get(key)).map(Instant::parse);
    }
}
