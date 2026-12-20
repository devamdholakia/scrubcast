package dev.scrubcast.agent;

import tools.jackson.databind.json.JsonMapper;

// Replies in the shape of the Anthropic Messages API, 1000 tokens in and 100 out
public final class Claude {

    private static final JsonMapper JSON = new JsonMapper();

    private Claude() {}

    public static String text(String text) {
        return message("""
                {"type": "text", "text": %s}""".formatted(JSON.writeValueAsString(text)), "end_turn");
    }

    public static String toolCall(String name, String input) {
        return message("""
                {"type": "tool_use", "id": "toolu_1", "name": "%s", "input": %s}""".formatted(name, input), "tool_use");
    }

    private static String message(String content, String stopReason) {
        return """
                {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-haiku-5-5",
                 "content": [%s], "stop_reason": "%s", "stop_sequence": null,
                 "usage": {"input_tokens": 1000, "output_tokens": 100}}""".formatted(content, stopReason);
    }
}
