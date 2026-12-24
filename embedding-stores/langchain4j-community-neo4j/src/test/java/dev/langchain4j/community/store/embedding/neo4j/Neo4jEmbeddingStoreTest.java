package dev.langchain4j.community.store.embedding.neo4j;

import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStore.COLUMNS_NOT_ALLOWED_ERR;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.DEFAULT_EMBEDDING_PROP;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.DEFAULT_ID_PROP;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.DEFAULT_TEXT_PROP;
import static dev.langchain4j.internal.Utils.randomUUID;
import static java.util.Arrays.asList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.data.Percentage.withPercentage;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsIn;
import dev.langchain4j.store.embedding.filter.comparison.IsNotEqualTo;
import dev.langchain4j.store.embedding.filter.logical.And;
import dev.langchain4j.store.embedding.filter.logical.Not;
import dev.langchain4j.store.embedding.filter.logical.Or;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class Neo4jEmbeddingStoreTest extends Neo4jEmbeddingStoreBaseTest {

    private static final Duration ASYNC_TIMEOUT = Duration.ofSeconds(30);

    @Test
    void should_add_embedding_and_check_entity_creation() {
        Embedding embedding = embeddingModel.embed("embedText").content();

        String id = embeddingStore.add(embedding);
        assertThat(id).isNotNull();

        final EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding)
                .maxResults(10)
                .build();
        final List<EmbeddingMatch<TextSegment>> relevant =
                embeddingStore.search(request).matches();
        assertThat(relevant).hasSize(1);
        EmbeddingMatch<TextSegment> match = relevant.get(0);

        checkEntitiesCreated(relevant.size(), iterator -> checkDefaultProps(embedding, match, iterator.next()));
    }

    @Test
    void should_add_embedding_with_segment_with_custom_metadata_prefix() {
        String metadataPrefix = "metadata.";
        String labelName = "CustomLabelName";
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .metadataPrefix(metadataPrefix)
                .label(labelName)
                .indexName("customIdxName")
                .build();

        String metadataCompleteKey = metadataPrefix + METADATA_KEY;

        checkSegmentWithMetadata(metadataCompleteKey, DEFAULT_ID_PROP, labelName);
    }

    @Test
    void should_retrieve_custom_metadata_with_match() {
        String metadataPrefix = "metadata.";
        String labelName = "CustomLabelName";
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .metadataPrefix(metadataPrefix)
                .label(labelName)
                .indexName("customIdxName")
                .retrievalQuery(
                        "RETURN {foo: 'bar'} AS metadata, node.text AS text, node.embedding AS embedding, node.id AS id, score")
                .build();

        String text = randomUUID();
        TextSegment segment = TextSegment.from(text, Metadata.from(METADATA_KEY, "test-value"));
        Embedding embedding = embeddingModel.embed(segment.text()).content();

        String id = embeddingStore.add(embedding, segment);
        assertThat(id).isNotNull();

        final EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embedding)
                .maxResults(10)
                .build();
        final List<EmbeddingMatch<TextSegment>> relevant =
                embeddingStore.search(request).matches();
        assertThat(relevant).hasSize(1);

        EmbeddingMatch<TextSegment> match = relevant.get(0);
        assertThat(match.score()).isCloseTo(1, withPercentage(1));
        assertThat(match.embeddingId()).isEqualTo(id);
        assertThat(match.embedding()).isEqualTo(embedding);

        TextSegment customMeta = TextSegment.from(text, Metadata.from("foo", "bar"));
        assertThat(match.embedded()).isEqualTo(customMeta);

        checkEntitiesCreated(relevant.size(), labelName, iterator -> {
            List<String> otherProps = Arrays.asList(DEFAULT_TEXT_PROP, metadataPrefix + METADATA_KEY);
            checkDefaultProps(embedding, DEFAULT_ID_PROP, match, iterator.next(), otherProps);
        });
    }

    @Test
    void should_retrieve_custom_metadata_with_match_invalid() {
        String metadataPrefix = "metadata.";
        String labelName = "CustomLabelName";
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .metadataPrefix(metadataPrefix)
                .label(labelName)
                .indexName("customIdxName")
                .retrievalQuery("RETURN {foo: 'bar'} AS invalidColumn")
                .build();

        String text = randomUUID();
        TextSegment segment = TextSegment.from(text, Metadata.from(METADATA_KEY, "test-value"));
        Embedding embedding = embeddingModel.embed(segment.text()).content();

        String id = embeddingStore.add(embedding, segment);
        assertThat(id).isNotNull();

        try {
            final EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(embedding)
                    .maxResults(10)
                    .build();
            embeddingStore.search(request).matches();
            fail("Should fail due to: " + COLUMNS_NOT_ALLOWED_ERR);
        } catch (RuntimeException e) {
            assertThat(e.getMessage()).contains(COLUMNS_NOT_ALLOWED_ERR);
        }
    }

    @Test
    void should_add_embedding_with_segment_with_metadata_and_custom_id_prop() {
        String metadataPrefix = "metadata.";
        String customIdProp = "customId ` & Prop ` To Sanitize";

        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .metadataPrefix(metadataPrefix)
                .label("CustomLabelName")
                .indexName("customIdxName")
                .idProperty(customIdProp)
                .build();

        String metadataCompleteKey = metadataPrefix + METADATA_KEY;

        checkSegmentWithMetadata(metadataCompleteKey, customIdProp, "CustomLabelName");
    }

    @Test
    void should_add_multiple_embeddings_and_create_entities() {
        Embedding firstEmbedding = embeddingModel.embed("firstEmbedText").content();
        Embedding secondEmbedding = embeddingModel.embed("secondEmbedText").content();

        List<String> ids = embeddingStore.addAll(asList(firstEmbedding, secondEmbedding));
        assertThat(ids).hasSize(2);

        final EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(firstEmbedding)
                .maxResults(10)
                .build();
        final List<EmbeddingMatch<TextSegment>> relevant =
                embeddingStore.search(request).matches();
        assertThat(relevant).hasSize(2);

        EmbeddingMatch<TextSegment> firstMatch = relevant.get(0);
        EmbeddingMatch<TextSegment> secondMatch = relevant.get(1);

        checkEntitiesCreated(relevant.size(), iterator -> {
            iterator.forEachRemaining(node -> {
                if (node.get(DEFAULT_ID_PROP).asString().equals(firstMatch.embeddingId())) {
                    checkDefaultProps(firstEmbedding, firstMatch, node);
                } else {
                    checkDefaultProps(secondEmbedding, secondMatch, node);
                }
            });
        });
    }

    @Test
    void should_throw_error_if_another_index_name_with_different_label_exists() {
        String metadataPrefix = "metadata.";
        String idxName = "WillFail";

        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .indexName(idxName)
                .metadataPrefix(metadataPrefix)
                .awaitIndexTimeout(20)
                .build();

        String secondLabel = "Second label";
        try {
            embeddingStore = Neo4jEmbeddingStore.builder()
                    .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                    .dimension(384)
                    .label(secondLabel)
                    .indexName(idxName)
                    .metadataPrefix(metadataPrefix)
                    .build();
            fail("Should fail due to idx conflict");
        } catch (RuntimeException e) {
            String errMsg = String.format(
                    "It's not possible to create an index for the label `%s` and the property `%s`",
                    secondLabel, DEFAULT_EMBEDDING_PROP);
            assertThat(e.getMessage()).contains(errMsg);
        }
    }

    @Test
    void row_batches_single_element() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(1);
        assertThat(rowsBatched).hasSize(1);
        assertThat(rowsBatched.get(0)).hasSize(1);
    }

    @Test
    void row_batches_10000_elements() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(10000);
        assertThat(rowsBatched).hasSize(1);
        assertThat(rowsBatched.get(0)).hasSize(10000);
    }

    @Test
    void row_batches_20000_elements() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(20000);
        assertThat(rowsBatched).hasSize(2);
        assertThat(rowsBatched.get(0)).hasSize(10000);
        assertThat(rowsBatched.get(1)).hasSize(10000);
    }

    @Test
    void row_batches_11001_elements() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(11001);
        assertThat(rowsBatched).hasSize(2);
        assertThat(rowsBatched.get(0)).hasSize(10000);
        assertThat(rowsBatched.get(1)).hasSize(1001);
    }

    @Test
    void should_throws_error_if_full_text_retrieval_is_invalid() {
        Neo4jEmbeddingStore embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .fullTextIndexName("full_text_with_invalid_retrieval")
                .fullTextQuery("Matrix")
                .autoCreateFullText(true)
                .fullTextRetrievalQuery("RETURN properties(invalid) AS metadata")
                .label(LABEL_TO_SANITIZE)
                .build();

        List<Embedding> embeddings =
                embeddingModel.embedAll(List.of(TextSegment.from("test"))).content();
        embeddingStore.addAll(embeddings);

        final Embedding queryEmbedding = embeddingModel.embed("Matrix").content();

        final EmbeddingSearchRequest embeddingSearchRequest = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(3)
                .build();
        try {
            embeddingStore.search(embeddingSearchRequest).matches();
            fail("should fail due to not existent index");
        } catch (Exception e) {
            assertThat(e.getMessage()).contains("Variable `invalid` not defined");
        }
    }

    @Test
    void row_batches_20000_elements_and_full_text() {
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label("labelBatch")
                .indexName("movie_vector")
                .fullTextIndexName("fullTextIndexNameBatch")
                .fullTextQuery("fullTextSearchBatch")
                .build();
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(20000, embeddingStore);
        assertThat(rowsBatched).hasSize(2);
        assertThat(rowsBatched.get(0)).hasSize(10000);
        assertThat(rowsBatched.get(1)).hasSize(10000);
    }

    @Test
    void should_throws_error_if_fulltext_doesnt_exist() {
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .fullTextIndexName("movie_text_non_existent")
                .fullTextQuery("Matrix")
                .label(LABEL_TO_SANITIZE)
                .build();

        List<Embedding> embeddings =
                embeddingModel.embedAll(List.of(TextSegment.from("test"))).content();
        embeddingStore.addAll(embeddings);

        final Embedding queryEmbedding = embeddingModel.embed("Matrix").content();

        final EmbeddingSearchRequest embeddingSearchRequest = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(3)
                .build();
        try {
            embeddingStore.search(embeddingSearchRequest).matches();
            fail("should fail due to not existent index");
        } catch (Exception e) {
            assertThat(e.getMessage()).contains("There is no such fulltext schema index");
        }
    }

    @Test
    void should_get_embeddings_if_autocreate_full_text_is_true() {
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .fullTextIndexName("movie_text")
                .fullTextQuery("Matrix")
                .autoCreateFullText(true)
                .label(LABEL_TO_SANITIZE)
                .build();

        List<Embedding> embeddings =
                embeddingModel.embedAll(List.of(TextSegment.from("test"))).content();
        embeddingStore.addAll(embeddings);

        final Embedding queryEmbedding = embeddingModel.embed("Matrix").content();

        final EmbeddingSearchRequest embeddingSearchRequest = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(1)
                .build();

        final List<EmbeddingMatch<TextSegment>> matches =
                embeddingStore.search(embeddingSearchRequest).matches();
        assertThat(matches).hasSize(1);
    }

    @Test
    void should_add_embedding_and_fulltext_with_id() {
        final String fullTextIndexName = "movie_text";
        final String label = "Movie";
        final String fullTextSearch = "Matrix";
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(label)
                .indexName("movie_vector_idx")
                .fullTextIndexName(fullTextIndexName)
                .fullTextQuery(fullTextSearch)
                .build();

        final List<String> texts = List.of(
                "The Matrix: Welcome to the Real World",
                "The Matrix Reloaded: Free your mind",
                "The Matrix Revolutions: Everything that has a beginning has an end",
                "The Devil's Advocate: Evil has its winning ways",
                "A Few Good Men: In the heart of the nation's capital, in a courthouse of the U.S. government, one man will stop at nothing to keep his honor, and one will stop at nothing to find the truth.",
                "Top Gun: I feel the need, the need for speed.",
                "Jerry Maguire: The rest of his life begins now.",
                "Stand By Me: For some, it's the last real taste of innocence, and the first real taste of life. But for everyone, it's the time that memories are made of.",
                "As Good as It Gets: A comedy from the heart that goes for the throat.");

        final List<TextSegment> segments = texts.stream().map(TextSegment::from).toList();

        List<Embedding> embeddings = embeddingModel.embedAll(segments).content();
        embeddingStore.addAll(embeddings, segments);

        final Embedding queryEmbedding = embeddingModel.embed(fullTextSearch).content();

        session.executeWrite(tx -> {
            final String query = String.format(
                    "CREATE FULLTEXT INDEX %s IF NOT EXISTS FOR (e:%s) ON EACH [e.%s]",
                    fullTextIndexName, label, DEFAULT_ID_PROP);
            tx.run(query).consume();
            return null;
        });

        final EmbeddingSearchRequest embeddingSearchRequest = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(3)
                .build();
        final List<EmbeddingMatch<TextSegment>> matches =
                embeddingStore.search(embeddingSearchRequest).matches();
        assertThat(matches).hasSize(3);
        matches.forEach(i -> {
            final String embeddedText = i.embedded().text();
            assertThat(embeddedText).contains(fullTextSearch);
        });

        Neo4jEmbeddingStore embeddingStoreWithoutFullText = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(label)
                .indexName("movie_vector_no_fulltext")
                .build();

        embeddingStoreWithoutFullText.addAll(embeddings, segments);
        final List<EmbeddingMatch<TextSegment>> matchesWithoutFullText =
                embeddingStore.search(embeddingSearchRequest).matches();
        assertThat(matchesWithoutFullText).hasSize(3);
        matchesWithoutFullText.forEach(i -> {
            final String embeddedText = i.embedded().text();
            assertThat(embeddedText).contains(fullTextSearch);
        });
    }

    @Test
    void should_add_embedding_with_id_and_retrieve_with_and_without_prefilter() {

        final List<TextSegment> segments = IntStream.range(0, 10)
                .boxed()
                .map(i -> {
                    if (i == 0) {
                        final Map<String, Object> metas =
                                Map.of("key1", "value1", "key2", 10, "key3", "3", "key4", "value4");
                        final Metadata metadata = new Metadata(metas);
                        return TextSegment.from(randomUUID(), metadata);
                    }
                    return TextSegment.from(randomUUID());
                })
                .toList();

        final List<Embedding> embeddings = embeddingModel.embedAll(segments).content();

        embeddingStore.addAll(embeddings, segments);

        final And filter = new And(
                new And(new IsEqualTo("key1", "value1"), new IsEqualTo("key2", "10")),
                new Not(new Or(new IsIn("key3", asList("1", "2")), new IsNotEqualTo("key4", "value4"))));

        TextSegment segmentToSearch = TextSegment.from(randomUUID());
        Embedding embeddingToSearch =
                embeddingModel.embed(segmentToSearch.text()).content();
        final EmbeddingSearchRequest requestWithFilter = EmbeddingSearchRequest.builder()
                .maxResults(5)
                .minScore(0.0)
                .filter(filter)
                .queryEmbedding(embeddingToSearch)
                .build();
        final EmbeddingSearchResult<TextSegment> searchWithFilter = embeddingStore.search(requestWithFilter);
        final List<EmbeddingMatch<TextSegment>> matchesWithFilter = searchWithFilter.matches();
        assertThat(matchesWithFilter).hasSize(1);

        final EmbeddingSearchRequest requestWithoutFilter = EmbeddingSearchRequest.builder()
                .maxResults(5)
                .minScore(0.0)
                .queryEmbedding(embeddingToSearch)
                .build();
        final EmbeddingSearchResult<TextSegment> searchWithoutFilter = embeddingStore.search(requestWithoutFilter);
        final List<EmbeddingMatch<TextSegment>> matchesWithoutFilter = searchWithoutFilter.matches();
        assertThat(matchesWithoutFilter).hasSize(5);
    }

    @Test
    void searchAsync_should_return_the_same_matches_as_search() {
        addAnimalAndFinanceSegments();

        assertThat(assertAsyncSearchMatchesSearch(request("cat").build())).hasSize(2);
    }

    @Test
    void searchAsync_should_apply_min_score_and_filter() {
        addAnimalAndFinanceSegments();

        assertThat(assertAsyncSearchMatchesSearch(request("cat").minScore(0.9).build()))
                .extracting(match -> match.embedded().text())
                .containsExactly("cat");
        assertThat(assertAsyncSearchMatchesSearch(request("cat")
                        .filter(new IsEqualTo("category", "finance"))
                        .build()))
                .extracting(match -> match.embedded().text())
                .containsExactly("quarterly financial report");
    }

    @Test
    void searchAsync_should_fail_the_future_when_the_retrieval_query_returns_unexpected_columns() {
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(LABEL_TO_SANITIZE)
                .retrievalQuery("RETURN properties(node) AS metadata, score, 1 AS unexpected")
                .build();

        assertThat(embeddingStore.searchAsync(request("cat").build()))
                .failsWithin(ASYNC_TIMEOUT)
                .withThrowableThat()
                .havingCause()
                .withMessageContaining(COLUMNS_NOT_ALLOWED_ERR)
                .withMessageContaining("unexpected");
    }

    private void addAnimalAndFinanceSegments() {
        List<TextSegment> segments = List.of(
                TextSegment.from("cat", Metadata.from("category", "animal")),
                TextSegment.from("quarterly financial report", Metadata.from("category", "finance")));
        embeddingStore.addAll(embeddingModel.embedAll(segments).content(), segments);
    }

    private EmbeddingSearchRequest.EmbeddingSearchRequestBuilder request(String query) {
        return EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed(query).content())
                .maxResults(10);
    }

    private List<EmbeddingMatch<TextSegment>> assertAsyncSearchMatchesSearch(EmbeddingSearchRequest request) {
        List<EmbeddingMatch<TextSegment>> matches =
                embeddingStore.search(request).matches();
        assertThat(embeddingStore.searchAsync(request))
                .succeedsWithin(ASYNC_TIMEOUT)
                .satisfies(result -> assertThat(result.matches()).isEqualTo(matches));
        return matches;
    }
}
