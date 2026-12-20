package dev.scrubcast.agent.chat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;

// Keeps what each tool returned during one question, for the grounding check
class ToolRecorder {

    record Used(String tool, String result) {}

    private final List<Used> used = new CopyOnWriteArrayList<>();
    private final Consumer<String> onCall;

    ToolRecorder(Consumer<String> onCall) {
        this.onCall = onCall;
    }

    List<String> toolNames() {
        return used.stream().map(Used::tool).distinct().toList();
    }

    List<String> results() {
        return used.stream().map(Used::result).toList();
    }

    ToolCallback wrap(ToolCallback tool) {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return tool.getToolDefinition();
            }

            @Override
            public ToolMetadata getToolMetadata() {
                return tool.getToolMetadata();
            }

            @Override
            public String call(String arguments) {
                return call(arguments, null);
            }

            @Override
            public String call(String arguments, ToolContext context) {
                var name = tool.getToolDefinition().name();
                onCall.accept(name);
                var result = context == null ? tool.call(arguments) : tool.call(arguments, context);
                used.add(new Used(name, result));
                return result;
            }
        };
    }
}
