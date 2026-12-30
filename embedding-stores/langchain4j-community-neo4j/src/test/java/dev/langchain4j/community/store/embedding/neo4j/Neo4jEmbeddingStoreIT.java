package dev.langchain4j.community.store.embedding.neo4j;

import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStore.COLUMNS_NOT_ALLOWED_ERR;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.DEFAULT_EMBEDDING_PROP;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.DEFAULT_ID_PROP;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.DEFAULT_TEXT_PROP;
import static dev.langchain4j.internal.Utils.randomUUID;
import static java.util.Arrays.asList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.exceptions.ClientException;

class Neo4jEmbeddingStoreIT extends Neo4jEmbeddingStoreBaseTest {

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
                        "RETURN {foo: 'bar'} AS metadata, node.text AS text, toFloatList(node.embedding) AS embedding, node.id AS id, score")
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
        assertCloseTo(match.embedding().vector(), embedding);

        TextSegment customMeta = TextSegment.from(text, Metadata.from("foo", "bar"));
        assertThat(match.embedded()).isEqualTo(customMeta);

        checkEntitiesCreated(relevant.size(), labelName, iterator -> {
            List<String> otherProps = Arrays.asList(DEFAULT_TEXT_PROP, metadataPrefix + METADATA_KEY);
            checkDefaultProps(embedding, DEFAULT_ID_PROP, match, iterator.next(), otherProps);
        });
    }

    @Test
    void should_filter_results_with_a_retrieval_query_starting_with_a_condition() {
        List<TextSegment> segments = List.of(
                TextSegment.from("first", Metadata.from(METADATA_KEY, "a")),
                TextSegment.from("second", Metadata.from(METADATA_KEY, "b")),
                TextSegment.from("third", Metadata.from(METADATA_KEY, "a")));
        Embedding queryEmbedding = embeddingModel.embed("first").content();

        for (String keyword : List.of("WHERE", "AND")) {
            clearStore();
            embeddingStore = Neo4jEmbeddingStore.builder()
                    .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                    .dimension(384)
                    .label("LabelWithCondition")
                    .indexName("idxWithCondition")
                    .retrievalQuery(
                            keyword
                                    + " node.text = 'first' OR node.text = 'second' RETURN properties(node) AS metadata, node.text AS text, toFloatList(node.embedding) AS embedding, node.id AS id, score")
                    .build();
            embeddingStore.addAll(embeddingModel.embedAll(segments).content(), segments);

            // with the vector index
            EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(10)
                    .build();
            assertThat(embeddingStore.search(request).matches())
                    .as(keyword)
                    .extracting(match -> match.embedded().text())
                    .containsExactlyInAnyOrder("first", "second");

            // the minimum score still applies to both sides of the OR
            EmbeddingSearchRequest requestWithMinScore = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(10)
                    .minScore(0.99)
                    .build();
            assertThat(embeddingStore.search(requestWithMinScore).matches())
                    .as(keyword)
                    .extracting(match -> match.embedded().text())
                    .containsExactly("first");

            // with a metadata filter
            EmbeddingSearchRequest requestWithFilter = EmbeddingSearchRequest.builder()
                    .queryEmbedding(queryEmbedding)
                    .maxResults(10)
                    .filter(new IsEqualTo(METADATA_KEY, "a"))
                    .build();
            assertThat(embeddingStore.search(requestWithFilter).matches())
                    .as(keyword)
                    .extracting(match -> match.embedded().text())
                    .containsExactly("first");
        }
    }

    // the store reads the columns from the result of an EXPLAIN
    @Tag("requires-explain-columns")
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
    void row_batches_4000_elements() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(4000);
        assertThat(rowsBatched).hasSize(1);
        assertThat(rowsBatched.get(0)).hasSize(4000);
    }

    @Test
    void row_batches_8000_elements() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(8000);
        assertThat(rowsBatched).hasSize(2);
        assertThat(rowsBatched.get(0)).hasSize(4000);
        assertThat(rowsBatched.get(1)).hasSize(4000);
    }

    @Test
    void row_batches_5001_elements() {
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(5001);
        assertThat(rowsBatched).hasSize(2);
        assertThat(rowsBatched.get(0)).hasSize(4000);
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
        assertThatThrownBy(() -> embeddingStore.search(embeddingSearchRequest))
                .isInstanceOfSatisfying(
                        ClientException.class,
                        e -> assertThat(e.code()).isEqualTo("Neo.ClientError.Statement.SyntaxError"));
    }

    @Test
    void row_batches_8000_elements_and_full_text() {
        embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label("labelBatch")
                .indexName("movie_vector")
                .fullTextIndexName("fullTextIndexNameBatch")
                .fullTextQuery("fullTextSearchBatch")
                .build();
        List<List<Map<String, Object>>> rowsBatched = getListRowsBatched(8000, embeddingStore);
        assertThat(rowsBatched).hasSize(2);
        assertThat(rowsBatched.get(0)).hasSize(4000);
        assertThat(rowsBatched.get(1)).hasSize(4000);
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
        assertThatThrownBy(() -> embeddingStore.search(embeddingSearchRequest))
                .isInstanceOf(ClientException.class)
                .hasMessageContaining("movie_text_non_existent");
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

    // Hybrid search over the chunks of a document and the entities extracted from it, as in
    // https://neo4j.com/developer-blog/enhance-rag-knowledge-graph/
    @Test
    void should_find_knowledge_graph_entities_with_full_text_search() throws Exception {
        final String label = "Entity";
        final String retrievalQuery = String.format(
                "RETURN properties(node) AS metadata, node.%1$s AS %1$s, node.%2$s AS %2$s, node.%3$s AS %3$s, score",
                DEFAULT_ID_PROP, DEFAULT_TEXT_PROP, DEFAULT_EMBEDDING_PROP);
        Neo4jEmbeddingStore embeddingStore = Neo4jEmbeddingStore.builder()
                .withBasicAuth(neo4jContainer.getBoltUrl(), USERNAME, ADMIN_PASSWORD)
                .dimension(384)
                .label(label)
                .indexName("elizabeth_vector")
                .fullTextIndexName("elizabeth_text")
                .fullTextQuery("elizabeth*")
                // create a `retrievalQuery` which returns empty result (but with the same column as the fulltext one)
                // and a `fullTextRetrievalQuery` returning results
                // so that we know that the result are all coming from full-text query
                .retrievalQuery("MATCH (node) WHERE node.nonexistent IS NOT NULL " + retrievalQuery)
                .fullTextRetrievalQuery(retrievalQuery)
                .build();

        session.executeWrite(tx -> {
            final String query = String.format(
                    "CREATE FULLTEXT INDEX elizabeth_text IF NOT EXISTS FOR (e:%s) ON EACH [e.%s]",
                    label, DEFAULT_ID_PROP);
            tx.run(query).consume();
            return null;
        });
        session.run("CALL db.awaitIndexes()").consume();

        final List<TextSegment> segments =
                readLines("elizabeth_I.txt").stream().map(TextSegment::from).toList();
        embeddingStore.addAll(embeddingModel.embedAll(segments).content(), segments);

        final Embedding queryEmbedding = embeddingModel.embed("Elizabeth I").content();

        final EmbeddingSearchRequest embeddingSearchRequest = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(10)
                .build();
        final List<EmbeddingMatch<TextSegment>> matchesWithoutFullText =
                embeddingStore.search(embeddingSearchRequest).matches();
        // this is empty because of `node.nonexistent IS NOT NULL ` in the retrieval query
        assertThat(matchesWithoutFullText).isEmpty();

        // entities which are not created by the store: they have an id, but neither a text nor an embedding
        final List<Map<String, String>> relations = readLines("elizabeth_I_relations.txt").stream()
                .map(line -> line.split("\\s*\\|\\s*"))
                .map(parts -> Map.of("source", parts[0], "name", parts[1], "target", parts[2]))
                .toList();
        final String relationsQuery = String.format("""
                        UNWIND $relations AS relation
                        MERGE (source:%1$s {%2$s: relation.source})
                        MERGE (target:%1$s {%2$s: relation.target})
                        MERGE (source)-[:RELATED_TO {%2$s: relation.name}]->(target)
                        """, label, DEFAULT_ID_PROP);
        session.executeWrite(
                tx -> tx.run(relationsQuery, Map.of("relations", relations)).consume());

        final List<EmbeddingMatch<TextSegment>> matchesWithFullText =
                embeddingStore.search(embeddingSearchRequest).matches();
        assertThat(matchesWithFullText)
                .extracting(EmbeddingMatch::embeddingId)
                .containsExactlyInAnyOrder("Elizabeth I", "Elizabethan era", "Elizabethan religious settlement");
        assertThat(matchesWithFullText).allSatisfy(match -> {
            assertThat(match.embedded()).isNull();
            assertThat(match.embedding()).isNull();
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

    private List<String> readLines(String resource) throws Exception {
        return Files.readAllLines(
                Path.of(getClass().getClassLoader().getResource(resource).toURI()));
    }
}
