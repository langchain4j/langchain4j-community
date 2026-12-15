package dev.langchain4j.community.store.embedding.duckdb;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithRemovalIT;
import dev.langchain4j.store.embedding.filter.Filter;
import java.util.List;
import org.junit.jupiter.api.Test;

public class DuckDBEmbeddingStoreRemovalIT extends EmbeddingStoreWithRemovalIT {

    EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();

    EmbeddingStore<TextSegment> embeddingStore = DuckDBEmbeddingStore.inMemory();

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return embeddingModel;
    }

    @Test
    void should_match_only_rows_of_one_tenant_when_combining_filters() {

        // given
        DuckDBEmbeddingStore store = storeWithTenantRows();

        // then
        assertThat(searchTexts(
                        store,
                        metadataKey("tenant")
                                .isEqualTo("a")
                                .and(metadataKey("k").isNotEqualTo("x")),
                        0))
                .containsExactlyInAnyOrder("a-y", "a-none");
        assertThat(searchTexts(
                        store,
                        metadataKey("tenant")
                                .isEqualTo("a")
                                .and(metadataKey("k").isNotIn("x")),
                        0))
                .containsExactlyInAnyOrder("a-y", "a-none");
    }

    @Test
    void should_remove_only_rows_of_one_tenant_when_combining_filters() {

        // given
        DuckDBEmbeddingStore store = storeWithTenantRows();

        // when
        store.removeAll(
                metadataKey("tenant").isEqualTo("a").and(metadataKey("k").isNotEqualTo("x")));

        // then
        assertThat(searchTexts(store, null, 0)).containsExactlyInAnyOrder("a-x", "b-x", "b-y", "b-none");

        // when
        store.removeAll(
                metadataKey("tenant").isEqualTo("b").and(metadataKey("k").isNotIn("x")));

        // then
        assertThat(searchTexts(store, null, 0)).containsExactlyInAnyOrder("a-x", "b-x");
    }

    @Test
    void should_apply_min_score_together_with_a_not_equal_filter() {

        // given
        DuckDBEmbeddingStore store = DuckDBEmbeddingStore.inMemory();
        store.add(new Embedding(new float[] {1, 0, 0}), TextSegment.from("close", new Metadata().put("k", "y")));
        store.add(new Embedding(new float[] {-1, 0, 0}), TextSegment.from("far", new Metadata().put("k", "y")));

        // then
        assertThat(searchTexts(store, metadataKey("k").isNotEqualTo("x"), 0.9)).containsExactly("close");
        assertThat(searchTexts(store, metadataKey("k").isNotIn("x"), 0.9)).containsExactly("close");
    }

    private static DuckDBEmbeddingStore storeWithTenantRows() {
        DuckDBEmbeddingStore store = DuckDBEmbeddingStore.inMemory();
        Embedding embedding = new Embedding(new float[] {1, 0, 0});
        for (String tenant : List.of("a", "b")) {
            store.add(
                    embedding,
                    TextSegment.from(
                            tenant + "-x", new Metadata().put("tenant", tenant).put("k", "x")));
            store.add(
                    embedding,
                    TextSegment.from(
                            tenant + "-y", new Metadata().put("tenant", tenant).put("k", "y")));
            store.add(embedding, TextSegment.from(tenant + "-none", new Metadata().put("tenant", tenant)));
        }
        return store;
    }

    private static List<String> searchTexts(DuckDBEmbeddingStore store, Filter filter, double minScore) {
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(new Embedding(new float[] {1, 0, 0}))
                .filter(filter)
                .minScore(minScore)
                .maxResults(100)
                .build();
        return store.search(request).matches().stream()
                .map(match -> match.embedded().text())
                .toList();
    }
}
