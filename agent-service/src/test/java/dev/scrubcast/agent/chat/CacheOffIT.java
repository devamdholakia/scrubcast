package dev.scrubcast.agent.chat;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.agent.Claude;
import dev.scrubcast.agent.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

// How evals run: every question reaches the LLM, even one asked before
@TestPropertySource(properties = "scrubcast.llm.cache=false")
class CacheOffIT extends IntegrationTest {

    @Autowired
    private ChatService chat;

    @Test
    void sameInputGoesToTheLlmAgain() {
        LLM.reply(200, Claude.text("Hello, ask me about a launch.")).reply(200, Claude.text("Hi again."));
        chat.answer("Hi", tool -> {});

        assertThat(chat.answer("Hi", tool -> {}).text()).isEqualTo("Hi again.");
        assertThat(LLM.received()).hasSize(2);
    }
}
