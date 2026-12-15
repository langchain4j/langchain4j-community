package dev.langchain4j.store.embedding.oceanbase;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithRemovalIT;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Integration test for OceanBase embedding store removal operations.
 * <p>
 * This test extends {@link EmbeddingStoreWithRemovalIT} to run standard removal tests.
 * <p>
 * By default, integration tests will run a docker image of OceanBase using TestContainers.
 * Alternatively, the tests can connect to an OceanBase instance if the following environment variables are configured:
 * <ul>
 *   <li>{@code OCEANBASE_URI}: JDBC url (e.g., "jdbc:oceanbase://127.0.0.1:2881/test")</li>
 *   <li>{@code OCEANBASE_USER}: Username (e.g., "root@test")</li>
 *   <li>{@code OCEANBASE_PASSWORD}: Password</li>
 * </ul>
 */
class OceanBaseEmbeddingStoreRemovalIT extends EmbeddingStoreWithRemovalIT {

    private static final String TABLE_NAME = "test_collection_removal_" + System.currentTimeMillis();

    private static OceanBaseEmbeddingStore embeddingStore;
    private static final EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();

    @BeforeAll
    static void beforeAll() {
        OceanBaseContainerTestBase.initContainer();
        embeddingStore = OceanBaseEmbeddingStore.builder()
                .url(OceanBaseContainerTestBase.getJdbcUrl())
                .user(OceanBaseContainerTestBase.getUsername())
                .password(OceanBaseContainerTestBase.getPassword())
                .tableName(TABLE_NAME)
                .dimension(384)
                .metricType("cosine")
                .build();
    }

    @AfterAll
    static void afterAll() {
        OceanBaseContainerTestBase.stopContainer();
    }

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return embeddingModel;
    }

    @AfterEach
    void afterEach() {
        // Clean up after each test by dropping and recreating the table
        try {
            embeddingStore.dropCollection(TABLE_NAME);
        } catch (Exception e) {
            // Ignore cleanup errors
        }
        // Recreate the store (and table) by creating a new instance
        embeddingStore = OceanBaseEmbeddingStore.builder()
                .url(OceanBaseContainerTestBase.getJdbcUrl())
                .user(OceanBaseContainerTestBase.getUsername())
                .password(OceanBaseContainerTestBase.getPassword())
                .tableName(TABLE_NAME)
                .dimension(384)
                .metricType("cosine")
                .build();
    }

    @Override
    protected boolean supportsRemoveAllByFilter() {
        return true; // OceanBase supports removeAll(Filter)
    }

    @Override
    protected boolean supportsRemoveAll() {
        return true; // OceanBase supports removeAll()
    }

    @Test
    void should_remove_only_matching_rows_when_filter_value_contains_special_characters() {
        addTenantRows();
        embeddingStore.add(
                embeddingModel.embed("test").content(),
                TextSegment.from("a-quote", new Metadata().put("tenant", "a").put("k", "x\\'y")));

        embeddingStore.removeAll(metadataKey("k").isEqualTo("x\\'y"));

        assertThat(texts()).containsExactlyInAnyOrder("a-x", "a-y", "b-x", "b-y");
    }

    private void addTenantRows() {
        Embedding embedding = embeddingModel.embed("test").content();
        for (String tenant : List.of("a", "b")) {
            embeddingStore.add(
                    embedding,
                    TextSegment.from(
                            tenant + "-x", new Metadata().put("tenant", tenant).put("k", "x")));
            embeddingStore.add(
                    embedding,
                    TextSegment.from(
                            tenant + "-y", new Metadata().put("tenant", tenant).put("k", "y")));
        }
    }

    private List<String> texts() {
        return getAllEmbeddings().stream()
                .map(EmbeddingMatch::embedded)
                .map(TextSegment::text)
                .toList();
    }
}
