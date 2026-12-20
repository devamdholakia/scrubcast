package dev.scrubcast.agent.forecast;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.agent.Claude;
import dev.scrubcast.agent.IntegrationTest;
import dev.scrubcast.agent.launch.LaunchTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ForecastInsightJobIT extends IntegrationTest {

    private static final String GOOD = """
            {"riskFactors": ["thick_clouds"], "timing": "worse_late_in_window", "trend": "better"}""";

    @Autowired
    private ForecastInsightJob job;

    @Autowired
    private LaunchTools tools;

    @BeforeEach
    void archiveForecasts() {
        forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "Clouds {thicken} late.");
    }

    @Test
    void storesValidJsonAndReadsEachForecastOnce() {
        LLM.reply(200, Claude.text(GOOD));
        job.run();
        job.run();

        assertThat(LLM.received()).singleElement().satisfies(request ->
                assertThat(request).contains("json_schema", "Clouds {thicken} late."));
        assertThat(tools.getOfficialForecast(KF4).discussionSummary()).contains("thick_clouds");
    }

    @Test
    void invalidJsonIsRetriedOnceThenMarkedFailed() {
        LLM.reply(200, Claude.text("{\"riskFactors\": [\"meteors\"]}")).reply(200, Claude.text("Sorry!"));
        job.run();
        job.run();

        assertThat(LLM.received()).hasSize(2);
        assertThat(LLM.received().getLast()).contains("Your last reply was not valid");
        assertThat(jdbc.sql("SELECT status FROM forecast_insight").query(String.class).single()).isEqualTo("FAILED");
    }

    @Test
    void staysPendingWhenTheLlmIsDown() {
        LLM.reply(401, "{}");
        job.run();
        assertThat(jdbc.sql("SELECT count(*) FROM forecast_insight").query(Integer.class).single()).isZero();
    }
}
