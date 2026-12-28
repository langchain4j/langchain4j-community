package dev.langchain4j.community.store.embedding.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.AsyncNotSupportedException;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import org.neo4j.driver.async.AsyncSession;

/**
 * Tests how {@link Neo4jEmbeddingStore#searchAsync} completes its future and closes its session, with a stubbed
 * driver. The results of the search are tested against a real server in {@link Neo4jEmbeddingStoreTest}.
 */
@Timeout(15)
class Neo4jEmbeddingStoreAsyncTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final EmbeddingSearchRequest REQUEST = EmbeddingSearchRequest.builder()
            .queryEmbedding(Embedding.from(new float[] {0.1f, 0.2f}))
            .maxResults(1)
            .build();

    private final CompletableFuture<EmbeddingSearchResult<TextSegment>> pendingSearch = new CompletableFuture<>();
    private final EmbeddingSearchResult<TextSegment> searchResult = new EmbeddingSearchResult<>(List.of());
    private final Driver driver = mock(Driver.class);
    private final AsyncSession session = mock(AsyncSession.class);

    @BeforeEach
    void setUp() {
        when(driver.session(eq(AsyncSession.class), any(SessionConfig.class))).thenReturn(session);
        when(session.closeAsync()).thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    void should_return_before_the_search_completes_and_close_the_session_after() {
        CompletableFuture<EmbeddingSearchResult<TextSegment>> future =
                store(new PendingStrategy()).searchAsync(REQUEST);

        assertThat(future).isNotDone();
        verify(session, never()).closeAsync();

        pendingSearch.complete(searchResult);

        assertThat(future).succeedsWithin(TIMEOUT).isSameAs(searchResult);
        verify(session).closeAsync();
    }

    @Test
    void should_close_the_session_and_keep_the_failure_of_the_search() {
        IllegalStateException failure = new IllegalStateException("search failed");
        when(session.closeAsync())
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("close failed")));
        pendingSearch.completeExceptionally(failure);

        assertThat(store(new PendingStrategy()).searchAsync(REQUEST))
                .failsWithin(TIMEOUT)
                .withThrowableThat()
                .withCause(failure);
        verify(session).closeAsync();
    }

    @Test
    void should_fail_the_future_when_the_session_cannot_be_closed() {
        IllegalStateException closeFailure = new IllegalStateException("close failed");
        when(session.closeAsync()).thenReturn(CompletableFuture.failedFuture(closeFailure));
        pendingSearch.complete(searchResult);

        assertThat(store(new PendingStrategy()).searchAsync(REQUEST))
                .failsWithin(TIMEOUT)
                .withThrowableThat()
                .withCause(closeFailure);
    }

    @Test
    void should_close_the_session_of_a_cancelled_search_only_when_its_query_ends() {
        store(new PendingStrategy()).searchAsync(REQUEST).cancel(true);

        verify(session, never()).closeAsync();

        pendingSearch.complete(searchResult);

        verify(session).closeAsync();
    }

    @Test
    void should_fail_the_future_and_close_the_session_when_the_strategy_is_not_asynchronous() {
        SearchStrategy blockingOnly = (store, request, embeddingValue, blockingSession) -> searchResult;

        assertThat(store(blockingOnly).searchAsync(REQUEST))
                .failsWithin(TIMEOUT)
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(AsyncNotSupportedException.class);
        verify(session).closeAsync();
    }

    @Test
    void should_fail_the_future_when_the_request_is_null() {
        assertThat(store(new PendingStrategy()).searchAsync(null))
                .failsWithin(TIMEOUT)
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(NullPointerException.class);
    }

    private Neo4jEmbeddingStore store(SearchStrategy strategy) {
        return Neo4jEmbeddingStore.builder()
                .driver(driver)
                .dimension(2)
                .initializeSchema(false)
                .searchStrategy(strategy)
                .build();
    }

    private class PendingStrategy implements SearchStrategy {

        @Override
        public EmbeddingSearchResult<TextSegment> search(
                Neo4jEmbeddingStore store, EmbeddingSearchRequest request, Value embeddingValue, Session session) {
            throw new AssertionError("the blocking search must not be used");
        }

        @Override
        public CompletionStage<EmbeddingSearchResult<TextSegment>> searchAsync(
                Neo4jEmbeddingStore store, EmbeddingSearchRequest request, Value embeddingValue, AsyncSession session) {
            return pendingSearch;
        }
    }
}
