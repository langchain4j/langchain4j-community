package dev.langchain4j.community.store.embedding.neo4j;

import dev.langchain4j.Experimental;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.internal.AsyncNotSupported;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import java.util.concurrent.CompletionStage;
import org.neo4j.driver.Session;
import org.neo4j.driver.Value;
import org.neo4j.driver.async.AsyncSession;

public interface SearchStrategy {

    /**
     * Executes the search logic.
     */
    EmbeddingSearchResult<TextSegment> search(
            Neo4jEmbeddingStore store, EmbeddingSearchRequest request, Value embeddingValue, Session session);

    /**
     * Non-blocking counterpart of {@link #search}, used by {@link Neo4jEmbeddingStore#searchAsync}.
     * The session is closed by the store when the returned stage completes.
     * <p>
     * The default returns a stage failed with {@link dev.langchain4j.exception.AsyncNotSupportedException}.
     */
    @Experimental
    default CompletionStage<EmbeddingSearchResult<TextSegment>> searchAsync(
            Neo4jEmbeddingStore store, EmbeddingSearchRequest request, Value embeddingValue, AsyncSession session) {
        return AsyncNotSupported.failedFuture(getClass(), "searchAsync");
    }

    /**
     * Indicates if this strategy requires the CYPHER 25 prefix
     * Used during index creation.
     */
    default boolean usesCypher25() {
        return false;
    }
}
