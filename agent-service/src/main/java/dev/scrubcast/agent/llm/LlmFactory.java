package dev.scrubcast.agent.llm;

import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.OutputConfig;
import com.openai.errors.OpenAIServiceException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.model.tool.StructuredOutputChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

// Hands out the configured model, one per purpose so llm_call shows what the money went to
@Component
@EnableConfigurationProperties(LlmProperties.class)
public class LlmFactory {

    private final ChatModel provider;
    private final LlmProperties properties;
    private final LlmCallLog calls;
    private final MeterRegistry metrics;
    private final CircuitBreaker breaker = CircuitBreaker.of("llm", CircuitBreakerConfig.custom()
            .slidingWindowSize(10).minimumNumberOfCalls(5).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(60)).build());
    private final Retry retry = Retry.of("llm", RetryConfig.custom()
            .maxAttempts(3).intervalFunction(IntervalFunction.ofExponentialBackoff(Duration.ofMillis(500), 2))
            .retryOnException(LlmFactory::worthRetrying).build());

    public LlmFactory(ChatModel provider, LlmProperties properties, LlmCallLog calls, MeterRegistry metrics) {
        this.provider = provider;
        this.properties = properties;
        this.calls = calls;
        this.metrics = metrics;
    }

    public ChatModel forPurpose(String purpose) {
        return new TrackedChatModel(provider, purpose, properties, calls, retry, breaker, metrics);
    }

    // Low effort keeps answers cheap. Chat Completions only takes tools from gpt-6-luna with reasoning off
    public ChatOptions.Builder<?> options() {
        return provider instanceof AnthropicChatModel
                ? AnthropicChatOptions.builder().model(properties.model()).effort(OutputConfig.Effort.LOW)
                : OpenAiChatOptions.builder().model(properties.model()).reasoningEffort("none");
    }

    public ChatOptions.Builder<?> jsonOptions(String schema) {
        var options = options();
        ((StructuredOutputChatOptions.Builder<?>) options).outputSchema(schema);
        return options;
    }

    // A bad key or a bad request fails the same way every time
    static boolean worthRetrying(Throwable error) {
        for (var e = error; e != null; e = e.getCause()) {
            int status = 0;
            if (e instanceof AnthropicServiceException a) {
                status = a.statusCode();
            } else if (e instanceof OpenAIServiceException o) {
                status = o.statusCode();
            }
            if (status != 0) {
                return status == 408 || status == 429 || status >= 500;
            }
        }
        return !(error instanceof CallNotPermittedException);
    }
}
