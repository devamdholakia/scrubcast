package dev.scrubcast.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

// Talks to /mcp the way Claude Desktop does
class McpServerIT extends IntegrationTest {

    @LocalServerPort
    private int port;

    @Test
    void listsAndCallsTheSameTools() {
        var transport = HttpClientStreamableHttpTransport.builder("http://127.0.0.1:" + port).build();
        try (var client = McpClient.sync(transport).build()) {
            client.initialize();

            assertThat(client.listTools().tools()).extracting(McpSchema.Tool::name).containsExactlyInAnyOrder(
                    "getUpcomingLaunches", "getLaunch", "getOfficialForecast", "getScrubPrediction", "getLaunchHistory",
                    "searchLaunchKnowledge");
            var result = client.callTool(new McpSchema.CallToolRequest("getUpcomingLaunches", Map.of("days", 2)));
            assertThat(result.content().toString()).contains("Amazon Leo (LF-04)");
        }
    }
}
