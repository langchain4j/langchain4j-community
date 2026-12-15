package dev.langchain4j.community.store.embedding.jvector;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.UnsupportedFeatureException;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import org.junit.jupiter.api.Test;

class JVectorEmbeddingStoreTest {

    @Test
    void should_fail_search_with_filter() {
        JVectorEmbeddingStore store =
                JVectorEmbeddingStore.builder().dimension(2).build();
        store.add(Embedding.from(new float[] {1f, 0f}), TextSegment.from("hello", Metadata.from("userId", "1")));

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(Embedding.from(new float[] {1f, 0f}))
                .filter(metadataKey("userId").isEqualTo("1"))
                .build();

        assertThatThrownBy(() -> store.search(request))
                .isExactlyInstanceOf(UnsupportedFeatureException.class)
                .hasMessage("JVectorEmbeddingStore does not support EmbeddingSearchRequest.filter(). "
                        + "Use an embedding store that supports filtering by metadata.");
    }

    @Test
    void should_fail_search_with_filter_even_when_store_is_empty() {
        JVectorEmbeddingStore store =
                JVectorEmbeddingStore.builder().dimension(2).build();

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(Embedding.from(new float[] {1f, 0f}))
                .filter(metadataKey("userId").isEqualTo("1"))
                .build();

        assertThatThrownBy(() -> store.search(request))
                .isExactlyInstanceOf(UnsupportedFeatureException.class)
                .hasMessage("JVectorEmbeddingStore does not support EmbeddingSearchRequest.filter(). "
                        + "Use an embedding store that supports filtering by metadata.");
    }

    @Test
    void should_search_without_filter() {
        JVectorEmbeddingStore store =
                JVectorEmbeddingStore.builder().dimension(2).build();
        store.add(Embedding.from(new float[] {1f, 0f}), TextSegment.from("hello", Metadata.from("userId", "1")));
        store.add(Embedding.from(new float[] {0f, 1f}), TextSegment.from("world", Metadata.from("userId", "2")));

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(Embedding.from(new float[] {1f, 0f}))
                .build();

        EmbeddingSearchResult<TextSegment> result = store.search(request);

        assertThat(result.matches()).hasSize(2);
    }
}
