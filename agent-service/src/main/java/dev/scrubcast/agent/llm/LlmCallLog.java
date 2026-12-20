package dev.scrubcast.agent.llm;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LlmCallLog {

    private final JdbcClient jdbc;

    public LlmCallLog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Call(String purpose, String model, String inputHash, long latencyMs, int inputTokens,
            int outputTokens, BigDecimal costUsd, String status, String response) {}

    void save(Call call) {
        jdbc.sql("""
                INSERT INTO llm_call (purpose, model, input_hash, latency_ms, input_tokens, output_tokens,
                                      cost_usd, status, response)
                VALUES (:purpose, :model, :inputHash, :latencyMs, :inputTokens, :outputTokens,
                        :costUsd, :status, :response)""")
                .paramSource(call).update();
    }

    Optional<String> cached(String inputHash) {
        return jdbc.sql("SELECT response FROM llm_call WHERE input_hash = :hash AND status = 'OK' ORDER BY id DESC LIMIT 1")
                .param("hash", inputHash).query(String.class).optional();
    }

    BigDecimal spentToday() {
        return jdbc.sql("SELECT coalesce(sum(cost_usd), 0) FROM llm_call WHERE created_at >= date_trunc('day', now(), 'UTC')")
                .query(BigDecimal.class).single();
    }
}
