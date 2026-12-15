package dev.langchain4j.community.store.embedding.cockroachdb;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.community.store.embedding.cockroachdb.index.CSpannIndex;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithRemovalIT;
import dev.langchain4j.store.embedding.filter.Filter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the standard removal test suite from langchain4j-core against CockroachDB.
 * Shares the Testcontainers container declared in {@link CockroachDbTestBase}.
 */
class CockroachDbEmbeddingStoreRemovalIT extends EmbeddingStoreWithRemovalIT {

    private static final EmbeddingModel MODEL = new AllMiniLmL6V2QuantizedEmbeddingModel();

    private static CockroachDbEngine engine;
    private static CockroachDbEmbeddingStore store;

    @BeforeAll
    static void initStore() throws SQLException {
        var cockroach = CockroachDbTestBase.cockroach;
        if (!cockroach.isRunning()) cockroach.start();
        engine = CockroachDbEngine.builder()
                .connectionString(cockroach.getJdbcUrl())
                .username(cockroach.getUsername())
                .password(cockroach.getPassword())
                .build();
        try (Connection c = engine.getConnection();
                Statement st = c.createStatement()) {
            st.execute("SET CLUSTER SETTING feature.vector_index.enabled = true");
            st.execute("DROP TABLE IF EXISTS embeddings_removal_it");
        }
        store = CockroachDbEmbeddingStore.builder()
                .engine(engine)
                .dimension(MODEL.dimension())
                .tableName("embeddings_removal_it")
                .vectorIndex(CSpannIndex.builder().build())
                .build();
    }

    @BeforeEach
    void clearBeforeEach() {
        store.removeAll();
    }

    @Test
    void should_match_only_rows_of_one_tenant_when_combining_filters() {

        // given
        addRows(store, "a");
        addRows(store, "b");

        // then
        assertThat(searchTexts(
                        store,
                        metadataKey("tenant")
                                .isEqualTo("a")
                                .and(metadataKey("k").isNotEqualTo("x"))))
                .containsExactlyInAnyOrder("a-y", "a-none");
        assertThat(searchTexts(
                        store,
                        metadataKey("tenant")
                                .isEqualTo("a")
                                .and(metadataKey("k").isNotIn("x"))))
                .containsExactlyInAnyOrder("a-y", "a-none");
    }

    @Test
    void should_remove_only_rows_of_one_tenant_when_combining_filters() {

        // given
        addRows(store, "a");
        addRows(store, "b");

        // when
        store.removeAll(
                metadataKey("tenant").isEqualTo("a").and(metadataKey("k").isNotEqualTo("x")));

        // then
        assertThat(searchTexts(store, null)).containsExactlyInAnyOrder("a-x", "b-x", "b-y", "b-none");

        // when
        store.removeAll(
                metadataKey("tenant").isEqualTo("b").and(metadataKey("k").isNotIn("x")));

        // then
        assertThat(searchTexts(store, null)).containsExactlyInAnyOrder("a-x", "b-x");
    }

    @Test
    void should_match_only_rows_of_its_namespace_when_filtering() {

        // given
        CockroachDbEmbeddingStore storeA = namespaceStore("a");
        CockroachDbEmbeddingStore storeB = namespaceStore("b");
        addRows(storeA, "a");
        addRows(storeB, "b");

        // then
        assertThat(searchTexts(storeA, metadataKey("k").isNotEqualTo("x"))).containsExactlyInAnyOrder("a-y", "a-none");
        assertThat(searchTexts(storeA, metadataKey("k").isNotIn("x"))).containsExactlyInAnyOrder("a-y", "a-none");
    }

    @Test
    void should_remove_only_rows_of_its_namespace_when_filtering() {

        // given
        CockroachDbEmbeddingStore storeA = namespaceStore("a");
        CockroachDbEmbeddingStore storeB = namespaceStore("b");
        addRows(storeA, "a");
        addRows(storeB, "b");

        // when
        storeA.removeAll(metadataKey("k").isNotEqualTo("x"));
        storeA.removeAll(metadataKey("k").isNotIn("x"));

        // then
        assertThat(searchTexts(storeA, null)).containsExactly("a-x");
        assertThat(searchTexts(storeB, null)).containsExactlyInAnyOrder("b-x", "b-y", "b-none");
    }

    private static CockroachDbEmbeddingStore namespaceStore(String namespace) {
        CockroachDbEmbeddingStore namespaceStore = CockroachDbEmbeddingStore.builder()
                .engine(engine)
                .dimension(MODEL.dimension())
                .tableName("embeddings_removal_namespace_it")
                .namespaceColumn("namespace")
                .namespace(namespace)
                .vectorIndex(CSpannIndex.builder().build())
                .build();
        namespaceStore.removeAll();
        return namespaceStore;
    }

    private static void addRows(CockroachDbEmbeddingStore embeddingStore, String tenant) {
        Embedding embedding = MODEL.embed("test").content();
        embeddingStore.add(
                embedding,
                TextSegment.from(
                        tenant + "-x", new Metadata().put("tenant", tenant).put("k", "x")));
        embeddingStore.add(
                embedding,
                TextSegment.from(
                        tenant + "-y", new Metadata().put("tenant", tenant).put("k", "y")));
        embeddingStore.add(embedding, TextSegment.from(tenant + "-none", new Metadata().put("tenant", tenant)));
    }

    private static List<String> searchTexts(CockroachDbEmbeddingStore embeddingStore, Filter filter) {
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(MODEL.embed("test").content())
                .filter(filter)
                .maxResults(100)
                .build();
        return embeddingStore.search(request).matches().stream()
                .map(match -> match.embedded().text())
                .toList();
    }

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        return store;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return MODEL;
    }
}
