package dev.scrubcast.agent;

import dev.scrubcast.agent.knowledge.KnowledgeTools;
import dev.scrubcast.agent.launch.LaunchTools;
import java.time.Clock;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// The chat agent and the MCP server both use this one set of tools
@Configuration
public class ToolConfig {

    @Bean
    ToolCallbackProvider scrubcastTools(LaunchTools launches, KnowledgeTools knowledge) {
        return MethodToolCallbackProvider.builder().toolObjects(launches, knowledge).build();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
