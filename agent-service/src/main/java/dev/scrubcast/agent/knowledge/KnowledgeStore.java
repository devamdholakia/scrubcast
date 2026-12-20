package dev.scrubcast.agent.knowledge;

import dev.scrubcast.agent.llm.TrackedChatModel;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

// Text chunks with local embeddings in Postgres (pgvector)
@Repository
public class KnowledgeStore {

    private final JdbcClient jdbc;
    private final EmbeddingModel embeddings;

    public KnowledgeStore(JdbcClient jdbc, EmbeddingModel embeddings) {
        this.jdbc = jdbc;
        this.embeddings = embeddings;
    }

    public record Chunk(String sourceType, String title, String source, String content) {

        String hash() {
            return TrackedChatModel.sha256(String.join("\n", sourceType, title, source, content));
        }
    }

    public record Hit(String title, String source, String content) {}

    // Makes the stored chunks of one type match the given list, embedding only the new ones
    int sync(String sourceType, List<Chunk> chunks) {
        var stored = jdbc.sql("SELECT content_hash FROM doc_chunk WHERE source_type = :type")
                .param("type", sourceType).query(String.class).set();
        var wanted = chunks.stream().map(Chunk::hash).collect(Collectors.toSet());
        stored.stream().filter(hash -> !wanted.contains(hash)).forEach(hash ->
                jdbc.sql("DELETE FROM doc_chunk WHERE content_hash = :hash").param("hash", hash).update());
        var added = chunks.stream().distinct().filter(c -> !stored.contains(c.hash())).toList();
        added.forEach(this::insert);
        return added.size();
    }

    private void insert(Chunk c) {
        jdbc.sql("""
                INSERT INTO doc_chunk (source_type, title, source, content, content_hash, embedding)
                VALUES (:type, :title, :source, :content, :hash, :embedding::vector) ON CONFLICT DO NOTHING""")
                .param("type", c.sourceType()).param("title", c.title()).param("source", c.source())
                .param("content", c.content()).param("hash", c.hash())
                .param("embedding", vector(c.title() + ". " + c.content())).update();
    }

    public List<Hit> search(String query, int limit) {
        return jdbc.sql("""
                SELECT title, source, content FROM doc_chunk
                ORDER BY embedding <=> :query::vector LIMIT :limit""")
                .param("query", vector(query)).param("limit", limit).query(Hit.class).list();
    }

    private String vector(String text) {
        return Arrays.toString(embeddings.embed(text));
    }
}
