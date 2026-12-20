package dev.scrubcast.agent.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import dev.scrubcast.agent.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class KnowledgeIT extends IntegrationTest {

    @Autowired
    private KnowledgeIndexer indexer;

    @Autowired
    private KnowledgeTools tools;

    @Test
    void indexesRulesForecastsAndLaunchesOnce() {
        forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "A front brings thick clouds.");
        indexer.run();
        var ids = ids();
        indexer.run();

        assertThat(ids()).isEqualTo(ids);
        assertThat(jdbc.sql("SELECT DISTINCT source_type FROM doc_chunk ORDER BY 1").query(String.class).list())
                .containsExactly("FORECAST", "LAUNCH", "RULE");
    }

    @Test
    void removesTextThatIsGone() {
        long id = forecast(KF4, "KF-4 L-1.pdf", "2026-12-18T14:00:00Z", 45, "A front brings thick clouds.");
        indexer.run();
        jdbc.sql("DELETE FROM weather_forecast WHERE id = :id").param("id", id).update();
        indexer.run();
        assertThat(jdbc.sql("SELECT count(*) FROM doc_chunk WHERE source_type = 'FORECAST'").query(Integer.class).single()).isZero();
    }

    @Test
    void searchReturnsTheRuleWithItsSource() {
        indexer.run();
        var hits = tools.searchLaunchKnowledge("thunderstorm anvil cloud rule").passages();
        assertThat(hits.getFirst().title()).isEqualTo("Anvil cloud rule");
        assertThat(hits.getFirst().source()).startsWith("https://www.nasa.gov/");
    }

    @Test
    void longTextIsSplitBetweenSentences() {
        var sentence = "This sentence has exactly some words in it. ";
        var parts = KnowledgeIndexer.split(sentence.repeat(50));
        assertThat(parts).hasSizeGreaterThan(1).allSatisfy(part ->
                assertThat(part).hasSizeLessThanOrEqualTo(KnowledgeIndexer.MAX_CHARS).endsWith("."));
    }

    private java.util.List<Long> ids() {
        return jdbc.sql("SELECT id FROM doc_chunk ORDER BY id").query(Long.class).list();
    }
}
