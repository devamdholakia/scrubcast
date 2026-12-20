package dev.scrubcast.agent.llm;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.retry.Retry;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

// Every LLM call goes through here: cache, spending cap, retry, circuit breaker, then a row in llm_call
public class TrackedChatModel implements ChatModel {

    private final ChatModel delegate;
    private final String purpose;
    private final LlmProperties properties;
    private final LlmCallLog calls;
    private final Retry retry;
    private final CircuitBreaker breaker;
    private final MeterRegistry metrics;

    TrackedChatModel(ChatModel delegate, String purpose, LlmProperties properties, LlmCallLog calls, Retry retry,
            CircuitBreaker breaker, MeterRegistry metrics) {
        this.delegate = delegate;
        this.purpose = purpose;
        this.properties = properties;
        this.calls = calls;
        this.retry = retry;
        this.breaker = breaker;
        this.metrics = metrics;
    }

    @Override
    public ChatOptions getOptions() {
        return delegate.getOptions();
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        var hash = hash(prompt);
        var cached = properties.cache() ? calls.cached(hash) : Optional.<String>empty();
        if (cached.isPresent()) {
            record(hash, Duration.ZERO, 0, 0, "CACHED", null);
            return new ChatResponse(List.of(new Generation(new AssistantMessage(cached.get()))));
        }
        if (!properties.enabled()) {
            throw new LlmUnavailableException("The LLM is turned off", null);
        }
        if (calls.spentToday().compareTo(properties.dailyBudgetUsd()) >= 0) {
            throw new LlmUnavailableException("The daily LLM budget is used up", null);
        }
        long start = System.nanoTime();
        ChatResponse response;
        try {
            response = retry.executeSupplier(() -> breaker.executeSupplier(() -> delegate.call(prompt)));
        } catch (RuntimeException e) {
            record(hash, since(start), 0, 0, "ERROR", null);
            throw new LlmUnavailableException("LLM call failed: " + e.getMessage(), e);
        }
        var usage = response.getMetadata().getUsage();
        if (response.hasToolCalls()) {
            // Not cached, the data behind a tool call changes
            record(hash, since(start), usage.getPromptTokens(), usage.getCompletionTokens(), "TOOL_CALL", null);
            return response;
        }
        var text = response.getResult() == null ? null : response.getResult().getOutput().getText();
        if (text == null || text.isBlank()) {
            record(hash, since(start), usage.getPromptTokens(), usage.getCompletionTokens(), "ERROR", null);
            throw new LlmUnavailableException("The LLM returned no text", null);
        }
        record(hash, since(start), usage.getPromptTokens(), usage.getCompletionTokens(), "OK", text);
        return response;
    }

    private static Duration since(long start) {
        return Duration.ofNanos(System.nanoTime() - start);
    }

    private void record(String hash, Duration latency, int input, int output, String status, String response) {
        var cost = properties.cost(input, output);
        calls.save(new LlmCallLog.Call(purpose, properties.model(), hash, latency.toMillis(), input, output, cost,
                status, response));
        metrics.timer("scrubcast.llm.call", "purpose", purpose, "status", status).record(latency);
        metrics.counter("scrubcast.llm.tokens", "purpose", purpose, "type", "input").increment(input);
        metrics.counter("scrubcast.llm.tokens", "purpose", purpose, "type", "output").increment(output);
        metrics.counter("scrubcast.llm.cost.usd", "purpose", purpose).increment(cost.doubleValue());
    }

    private String hash(Prompt prompt) {
        var text = new StringBuilder(properties.model()).append('\n').append(purpose);
        for (Message message : prompt.getInstructions()) {
            text.append('\n').append(message.getMessageType()).append(':').append(message.getText());
            if (message instanceof AssistantMessage assistant) {
                // Call ids are random, names and arguments are what matters
                assistant.getToolCalls().forEach(c -> text.append('\n').append(c.name()).append(c.arguments()));
            } else if (message instanceof ToolResponseMessage tool) {
                tool.getResponses().forEach(r -> text.append('\n').append(r.name()).append(r.responseData()));
            }
        }
        return sha256(text.toString());
    }

    public static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
