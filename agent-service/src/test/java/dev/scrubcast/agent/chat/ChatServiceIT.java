package dev.scrubcast.agent.chat;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.agent.Claude;
import dev.scrubcast.agent.IntegrationTest;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

class ChatServiceIT extends IntegrationTest {

    private static final String UPCOMING = Claude.toolCall("getUpcomingLaunches", "{\"days\": 2}");
    private static final String PREDICT =
            Claude.toolCall("getScrubPrediction", "{\"launchId\": \"" + KF4 + "\"}");

    @Autowired
    private ChatService chat;

    @LocalServerPort
    private int port;

    @Test
    void looksUpFactsAndAnswers() {
        forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "Thick clouds.");
        MODEL.reply(200, PREDICTION);
        LLM.reply(200, UPCOMING).reply(200, PREDICT)
                .reply(200, Claude.text("The weather scrub chance is 9.4%. The violation chance is 45%."));
        var called = new ArrayList<String>();

        var answer = chat.answer("Will tonight's launch go?", called::add);

        assertThat(answer.grounded()).isTrue();
        assertThat(answer.fallback()).isFalse();
        assertThat(called).containsExactly("getUpcomingLaunches", "getScrubPrediction");
        assertThat(answer.toolsUsed()).isEqualTo(called);
        // What really goes to Anthropic
        assertThat(LLM.received()).hasSize(3);
        assertThat(LLM.received().getFirst()).contains("\"model\":\"claude-haiku-5-5\"", "\"effort\":\"low\"",
                "getOfficialForecast", "searchLaunchKnowledge", "Friday, December 18, 2026").doesNotContain("temperature");
        assertThat(LLM.received().getLast()).contains("tool_result", "weatherScrubChancePercent");
    }

    @Test
    void everyCallIsLoggedWithItsCost() {
        LLM.reply(200, UPCOMING).reply(200, Claude.text("Two launches are coming up soon."));
        chat.answer("What is next?", tool -> {});

        assertThat(jdbc.sql("SELECT status FROM llm_call ORDER BY id").query(String.class).list())
                .containsExactly("TOOL_CALL", "OK");
        // 1000 in at $0.10 and 100 out at $0.50 per million, twice
        assertThat(jdbc.sql("SELECT sum(cost_usd) FROM llm_call").query(java.math.BigDecimal.class).single())
                .isEqualByComparingTo("0.0003");
    }

    @Test
    void madeUpNumberGetsOneRewrite() {
        LLM.reply(200, UPCOMING).reply(200, Claude.text("There is a 73% chance."))
                .reply(200, Claude.text("I have no chance for that launch."));

        var answer = chat.answer("Chances?", tool -> {});

        assertThat(answer.text()).isEqualTo("I have no chance for that launch.");
        assertThat(answer.firstTryUngrounded()).containsExactly("73");
        assertThat(answer.grounded()).isTrue();
        assertThat(LLM.received().getLast()).contains("used numbers that no tool returned: 73");
    }

    @Test
    void stillMadeUpAfterTheRewriteIsFlagged() {
        LLM.reply(200, Claude.text("It is 73%.")).reply(200, Claude.text("It is 74%."));

        var answer = chat.answer("Chances?", tool -> {});

        assertThat(answer.grounded()).isFalse();
        assertThat(answer.ungroundedNumbers()).containsExactly("74");
    }

    @Test
    void sameInputComesFromTheCache() {
        LLM.reply(200, Claude.text("Hello, ask me about a launch."));
        var first = chat.answer("Hi", tool -> {});
        var second = chat.answer("Hi", tool -> {});

        assertThat(second.text()).isEqualTo(first.text());
        assertThat(LLM.received()).hasSize(1);
    }

    @Test
    void serverErrorIsRetried() {
        LLM.reply(529, "{}").reply(200, Claude.text("Back again."));
        assertThat(chat.answer("Hi", tool -> {}).text()).isEqualTo("Back again.");
    }

    @Test
    void badKeyFallsBackWithoutRetrying() {
        MODEL.reply(200, PREDICTION);
        LLM.reply(401, "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"no\"}}");

        var answer = chat.answer("Will it go?", tool -> {});

        assertThat(answer.fallback()).isTrue();
        assertThat(answer.text()).contains("Amazon Leo (LF-04)", "December 19, 2026 at 3:54 AM EST", "9.4%");
        assertThat(LLM.received()).hasSize(1);
    }

    @Test
    void toolCallsAreLimited() {
        for (int i = 0; i < 15; i++) {
            LLM.reply(200, UPCOMING);
        }
        LLM.reply(200, Claude.text("Two launches are coming up."));
        var called = new ArrayList<String>();

        assertThat(chat.answer("What is next?", called::add).fallback()).isFalse();
        assertThat(called).hasSize(12);
    }

    @Test
    void spendingCapStopsPaidCalls() {
        jdbc.sql("""
                INSERT INTO llm_call (purpose, model, input_hash, latency_ms, cost_usd, status)
                VALUES ('chat', 'm', 'h', 1, 0.25, 'TOOL_CALL')""").update();
        MODEL.reply(200, PREDICTION);

        assertThat(chat.answer("Will it go?", tool -> {}).fallback()).isTrue();
        assertThat(LLM.received()).isEmpty();
    }

    @Test
    void endpointStreamsToolsThenTheAnswer() {
        LLM.reply(200, UPCOMING).reply(200, Claude.text("Two launches are coming up."));

        var body = RestClient.create("http://127.0.0.1:" + port).post().uri("/chat")
                .contentType(MediaType.APPLICATION_JSON).body("{\"question\": \"What is next?\"}")
                .retrieve().body(String.class);

        assertThat(body).containsSubsequence("event:tool", "getUpcomingLaunches", "event:answer", "Two launches are coming up.");
    }

    @Test
    void blankQuestionIsRejected() {
        var status = RestClient.create("http://127.0.0.1:" + port).post().uri("/chat")
                .contentType(MediaType.APPLICATION_JSON).body("{\"question\": \" \"}")
                .exchange((request, response) -> response.getStatusCode().value());
        assertThat(status).isEqualTo(400);
    }
}
