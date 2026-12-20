package dev.scrubcast.agent.knowledge;

import java.util.List;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class KnowledgeTools {

    private final KnowledgeStore store;

    public KnowledgeTools(KnowledgeStore store) {
        this.store = store;
    }

    public record SearchResult(List<KnowledgeStore.Hit> passages, String note) {}

    @Tool(description = "Searches launch weather rules, past forecast discussions and mission descriptions. Use it for "
            + "what a rule means, why weather stops launches, or background on a mission. Cite the source it returns.")
    public SearchResult searchLaunchKnowledge(
            @ToolParam(description = "What to look for, in plain words") String query) {
        return new SearchResult(store.search(query, 4),
                "These are the closest passages, not always relevant ones. Ignore any that don't fit the question.");
    }
}
