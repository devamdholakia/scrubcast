package dev.scrubcast.agent.llm;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Prices are per million tokens. The daily budget stops paid calls until the next UTC day
@ConfigurationProperties("scrubcast.llm")
public record LlmProperties(boolean enabled, String model, BigDecimal inputPrice, BigDecimal outputPrice,
        BigDecimal dailyBudgetUsd) {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    BigDecimal cost(int inputTokens, int outputTokens) {
        return inputPrice.multiply(BigDecimal.valueOf(inputTokens))
                .add(outputPrice.multiply(BigDecimal.valueOf(outputTokens))).divide(MILLION);
    }
}
