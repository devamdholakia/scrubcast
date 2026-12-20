package dev.scrubcast.agent;

import dev.scrubcast.agent.knowledge.KnowledgeTools;
import dev.scrubcast.agent.launch.LaunchTools;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// The chat agent and the MCP server both use this one set of tools
@Configuration
public class ToolConfig {

    @Bean
    ToolCallbackProvider scrubcastTools(LaunchTools launches, KnowledgeTools knowledge) {
        return MethodToolCallbackProvider.builder().toolObjects(launches, knowledge).build();
    }

    // Evals freeze the time so "tonight" and "next week" match the frozen data
    @Bean
    Clock clock(@Value("${scrubcast.fixed-time:}") String fixedTime) {
        return fixedTime.isBlank() ? Clock.systemUTC() : Clock.fixed(Instant.parse(fixedTime), ZoneOffset.UTC);
    }
}
