package dev.langchain4j.community.store.embedding.neo4j;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("requires-cypher-25")
class Neo4jEmbeddingStoreWithCypher25SyntaxIT extends Neo4jEmbeddingStoreBaseTest {

    private final MatchSearchClauseStrategy matchSearchClauseStrategy = new MatchSearchClauseStrategy();

    @Override
    protected SearchStrategy searchStrategy() {
        return matchSearchClauseStrategy;
    }

    // native vectors of 32 bits keep the exact values
    @Override
    protected boolean assertEmbedding() {
        return true;
    }

    @Test
    void should_search_using_match_search_syntax() {
        String gqlLabel = "GqlDocSimple";
        EmbeddingStore<TextSegment> gqlStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(gqlLabel)
                .indexName("new_syntax")
                .searchStrategy(matchSearchClauseStrategy)
                .filterMetadata(Collections.emptyList()) // Explicitly no metadata
                .build();

        TextSegment segment = TextSegment.from("Hello GQL");
        Embedding embedding = embeddingModel.embed(segment).content();
        gqlStore.add(embedding, segment);

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding)
                .maxResults(1)
                .build();

        EmbeddingSearchResult<TextSegment> result = gqlStore.search(request);
        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).embedded().text()).isEqualTo("Hello GQL");
    }

    @Test
    void should_search_using_match_search_syntax_no_metadata() {
        String gqlLabel = "GqlDocNoMeta";
        EmbeddingStore<TextSegment> gqlStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(gqlLabel)
                .indexName("new_syntax_2")
                .searchStrategy(matchSearchClauseStrategy)
                // .filterMetadata() is NOT called, implicitly empty
                .build();

        TextSegment segment = TextSegment.from("Pure Vector Search");
        Embedding embedding = embeddingModel.embed(segment).content();
        gqlStore.add(embedding, segment);

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding)
                .maxResults(1)
                .build();

        EmbeddingSearchResult<TextSegment> result = gqlStore.search(request);
        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).embedded().text()).isEqualTo("Pure Vector Search");
    }

    @Test
    void should_search_using_match_search_syntax_with_filters() {
        String gqlLabel = "GqlDocFilter";
        EmbeddingStore<TextSegment> gqlStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(gqlLabel)
                .indexName("new_syntax_3")
                .searchStrategy(matchSearchClauseStrategy)
                .filterMetadata(Arrays.asList("category")) // Enable filtering for 'category'
                .build();

        // Data prep
        TextSegment segment1 = TextSegment.from("Apple iPhone", Metadata.from("category", "electronics"));
        Embedding embedding1 = embeddingModel.embed(segment1).content();

        TextSegment segment2 = TextSegment.from("Apple Pie", Metadata.from("category", "food"));
        Embedding embedding2 = embeddingModel.embed(segment2).content();

        gqlStore.addAll(List.of(embedding1, embedding2), List.of(segment1, segment2));

        // Search for "Apple" but filter for "food" using GQL syntax
        Filter filter = metadataKey("category").isEqualTo("food");
        Embedding queryEmbedding = embeddingModel.embed("Apple").content();

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .filter(filter)
                .maxResults(10)
                .build();

        EmbeddingSearchResult<TextSegment> result = gqlStore.search(request);
        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).embedded().text()).isEqualTo("Apple Pie");
    }

    @Test
    void should_store_embeddings_as_native_vectors() {
        EmbeddingStore<TextSegment> vectorStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label("NativeVector")
                .indexName("native_vector")
                .searchStrategy(matchSearchClauseStrategy)
                .build();

        TextSegment segment = TextSegment.from("Native vector");
        Embedding embedding = embeddingModel.embed(segment).content();
        vectorStore.add(embedding, segment);

        String type = session.run("CYPHER 25 MATCH (n:NativeVector) RETURN valueType(n.embedding) AS type")
                .single()
                .get("type")
                .asString();
        assertThat(type).startsWith("VECTOR<FLOAT32 NOT NULL>(384)");

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding)
                .maxResults(1)
                .build();

        EmbeddingSearchResult<TextSegment> result = vectorStore.search(request);
        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).embedding()).isEqualTo(embedding);
        assertThat(result.matches().get(0).embedded()).isEqualTo(segment);
    }

    @Test
    void should_search_native_vectors_and_the_embeddings_already_stored_by_another_strategy() {
        TextSegment oldSegment = TextSegment.from("stored before");
        TextSegment newSegment = TextSegment.from("stored after");
        storeForMixedEmbeddings(new VectorFunctionStrategy())
                .add(embeddingModel.embed(oldSegment).content(), oldSegment);

        EmbeddingStore<TextSegment> store = storeForMixedEmbeddings(matchSearchClauseStrategy);
        store.add(embeddingModel.embed(newSegment).content(), newSegment);

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed("stored before").content())
                .maxResults(10)
                .build();
        assertThat(store.search(request).matches())
                .extracting(match -> match.embedded().text())
                .containsExactly("stored before", "stored after");
    }

    private EmbeddingStore<TextSegment> storeForMixedEmbeddings(SearchStrategy strategy) {
        return Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label("MixedEmbeddings")
                .indexName("mixed_embeddings")
                .searchStrategy(strategy)
                .build();
    }

    @Test
    void should_filter_results_with_a_retrieval_query_starting_with_a_condition() {
        List<TextSegment> segments =
                List.of(TextSegment.from("first"), TextSegment.from("second"), TextSegment.from("third"));

        for (String keyword : List.of("WHERE", "AND")) {
            clearStore();
            EmbeddingStore<TextSegment> gqlStore = Neo4jEmbeddingStore.builder()
                    .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                    .dimension(384)
                    .label("GqlDocCondition")
                    .indexName("new_syntax_4")
                    .searchStrategy(matchSearchClauseStrategy)
                    .retrievalQuery(
                            keyword
                                    + " node.text = 'first' OR node.text = 'second' RETURN properties(node) AS metadata, node.text AS text, toFloatList(node.embedding) AS embedding, node.id AS id, score")
                    .build();
            gqlStore.addAll(embeddingModel.embedAll(segments).content(), segments);

            EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(embeddingModel.embed("first").content())
                    .maxResults(10)
                    .build();
            assertThat(gqlStore.search(request).matches())
                    .as(keyword)
                    .extracting(match -> match.embedded().text())
                    .containsExactlyInAnyOrder("first", "second");
        }
    }
}
