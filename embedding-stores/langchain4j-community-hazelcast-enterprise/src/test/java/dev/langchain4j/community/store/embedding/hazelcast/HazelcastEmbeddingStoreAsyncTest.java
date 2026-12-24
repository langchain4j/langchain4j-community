package dev.langchain4j.community.store.embedding.hazelcast;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hazelcast.vector.SearchResult;
import com.hazelcast.vector.SearchResults;
import com.hazelcast.vector.VectorCollection;
import com.hazelcast.vector.VectorValues;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests {@link HazelcastEmbeddingStore#searchAsync} against a stubbed {@link VectorCollection}, so they run
 * without a Hazelcast Enterprise license (unlike {@link HazelcastEmbeddingStoreIT}).
 */
@Timeout(15)
class HazelcastEmbeddingStoreAsyncTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final float[] VECTOR = {0.1f, 0.2f};

    private final CompletableFuture<SearchResults<String, TextSegmentDocument>> pendingSearch =
            new CompletableFuture<>();

    private VectorCollection<String, TextSegmentDocument> collection;
    private HazelcastEmbeddingStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        collection = mock(VectorCollection.class);
        when(collection.searchAsync(any(), any())).thenReturn(pendingSearch);
        store = HazelcastEmbeddingStore.create(collection);
    }

    @Test
    void should_return_before_the_search_completes() {
        CompletableFuture<EmbeddingSearchResult<TextSegment>> future =
                store.searchAsync(request().build());

        assertThat(future).isNotDone();

        pendingSearch.complete(results(result("id-1", 0.9f, "animal")));

        assertThat(future)
                .succeedsWithin(TIMEOUT)
                .satisfies(found -> assertThat(found.matches())
                        .containsExactly(new EmbeddingMatch<>(
                                (double) 0.9f, "id-1", Embedding.from(VECTOR), segment("id-1", "animal"))));
    }

    @Test
    void should_apply_min_score_and_filter_like_the_blocking_search() {
        SearchResult<String, TextSegmentDocument> matching = result("matching", 0.9f, "animal");
        SearchResult<String, TextSegmentDocument> filteredOut = result("filtered-out", 0.8f, "finance");
        SearchResult<String, TextSegmentDocument> belowMinScore = result("below-min-score", 0.3f, "animal");
        pendingSearch.complete(results(matching, filteredOut, belowMinScore));
        EmbeddingSearchRequest request = request()
                .minScore(0.5)
                .filter(metadataKey("category").isEqualTo("animal"))
                .build();

        assertThat(store.searchAsync(request))
                .succeedsWithin(TIMEOUT)
                .satisfies(found -> assertThat(found.matches())
                        .isEqualTo(store.search(request).matches())
                        .extracting(EmbeddingMatch::embeddingId)
                        .containsExactly("matching"));
    }

    @Test
    void should_fail_the_future_when_the_search_fails() {
        IllegalStateException failure = new IllegalStateException("cluster is down");
        pendingSearch.completeExceptionally(failure);

        assertSearchFailedWith(failure);
    }

    @Test
    void should_fail_the_future_when_the_collection_throws() {
        IllegalStateException failure = new IllegalStateException("instance is not active");
        when(collection.searchAsync(any(), any())).thenThrow(failure);

        assertSearchFailedWith(failure);
    }

    @Test
    void should_fail_the_future_when_the_request_is_null() {
        assertThat(store.searchAsync(null))
                .failsWithin(TIMEOUT)
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(IllegalArgumentException.class)
                .withMessageContaining("request");
    }

    @Test
    void should_cancel_the_search_when_the_future_is_cancelled() {
        store.searchAsync(request().build()).cancel(true);

        assertThat(pendingSearch).isCancelled();
    }

    private void assertSearchFailedWith(Throwable failure) {
        assertThat(store.searchAsync(request().build()))
                .failsWithin(TIMEOUT)
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(RuntimeException.class)
                .withMessage("Hazelcast vector search failed")
                .withCause(failure);
    }

    private static EmbeddingSearchRequest.EmbeddingSearchRequestBuilder request() {
        return EmbeddingSearchRequest.builder()
                .queryEmbedding(Embedding.from(VECTOR))
                .maxResults(10);
    }

    private static TextSegment segment(String text, String category) {
        return TextSegment.from(text, Metadata.from("category", category));
    }

    @SuppressWarnings("unchecked")
    private static SearchResult<String, TextSegmentDocument> result(String id, float score, String category) {
        SearchResult<String, TextSegmentDocument> result = mock(SearchResult.class);
        when(result.getKey()).thenReturn(id);
        when(result.getScore()).thenReturn(score);
        when(result.getValue()).thenReturn(TextSegmentDocument.from(segment(id, category)));
        when(result.getVectors()).thenReturn(VectorValues.of(VECTOR));
        return result;
    }

    @SafeVarargs
    @SuppressWarnings("unchecked")
    private static SearchResults<String, TextSegmentDocument> results(
            SearchResult<String, TextSegmentDocument>... results) {
        SearchResults<String, TextSegmentDocument> searchResults = mock(SearchResults.class);
        when(searchResults.results()).thenAnswer(invocation -> List.of(results).iterator());
        return searchResults;
    }
}
