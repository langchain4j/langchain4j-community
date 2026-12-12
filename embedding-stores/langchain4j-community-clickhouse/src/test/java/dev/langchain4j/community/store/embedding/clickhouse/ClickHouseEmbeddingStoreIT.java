package dev.langchain4j.community.store.embedding.clickhouse;

import static dev.langchain4j.store.embedding.TestUtils.awaitUntilAsserted;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandResponse;
import com.clickhouse.data.ClickHouseDataType;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithFilteringIT;
import dev.langchain4j.store.embedding.filter.Filter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

class ClickHouseEmbeddingStoreIT extends EmbeddingStoreWithFilteringIT {

    private static final String USERNAME = "test-username";
    private static final String PASSWORD = "test-password";

    static ClickHouseContainer clickhouse = new ClickHouseContainer(
                    DockerImageName.parse("clickhouse/clickhouse-server:latest"))
            .withDatabaseName("default")
            .withUsername(USERNAME)
            .withPassword(PASSWORD)
            // client-v2 <=0.10.0 hardcodes the LZ4 response reader while server >=26.9 defaults to
            // ZSTD(3); force the server-side network compression method back to LZ4. Remove once
            // https://github.com/ClickHouse/clickhouse-java/issues/3105 is fixed and the client is upgraded.
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("clickhouse/network-compression-lz4.xml"),
                    "/etc/clickhouse-server/users.d/network-compression-lz4.xml");

    EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();

    Map<String, ClickHouseDataType> metadataTypeMap = toMetadataTypeMap();

    ClickHouseSettings settings = ClickHouseSettings.builder()
            .url("http://" + clickhouse.getHost() + ":" + clickhouse.getMappedPort(8123))
            .table("langchain4j_" + ThreadLocalRandom.current().nextInt(0, Integer.MAX_VALUE))
            .username(USERNAME)
            .password(PASSWORD)
            .dimension(embeddingModel.dimension())
            .metadataTypeMap(metadataTypeMap)
            .build();

    ClickHouseEmbeddingStore embeddingStore =
            ClickHouseEmbeddingStore.builder().settings(settings).build();

    @BeforeAll
    static void beforeAll() {
        clickhouse.start();
    }

    @AfterAll
    static void afterAll() {
        clickhouse.stop();
    }

    @AfterEach
    void afterEach() throws Exception {
        embeddingStore.close();
    }

    @ParameterizedTest
    @MethodSource
    protected void should_filter_by_metadata(
            Filter metadataFilter, List<Metadata> matchingMetadatas, List<Metadata> notMatchingMetadatas) {
        refreshEmbeddingStore(matchingMetadatas, notMatchingMetadatas);

        super.should_filter_by_metadata(metadataFilter, matchingMetadatas, notMatchingMetadatas);
    }

    @ParameterizedTest
    @MethodSource
    protected void should_filter_by_metadata_not(
            Filter metadataFilter, List<Metadata> matchingMetadatas, List<Metadata> notMatchingMetadatas) {
        refreshEmbeddingStore(matchingMetadatas, notMatchingMetadatas);

        super.should_filter_by_metadata_not(metadataFilter, matchingMetadatas, notMatchingMetadatas);
    }

    @Test
    void should_match_filter_values_with_special_characters_literally() {

        // given
        List<String> names = List.of(
                "O'Brien",
                "back\\slash",
                "tab\there",
                "line\nbreak",
                "carriage\rreturn",
                "50%",
                "under_score",
                "`tick`",
                "plain");
        refreshEmbeddingStore(List.of(new Metadata().put("name", "any")), List.of());
        Embedding embedding = embeddingModel.embed("test").content();
        for (String name : names) {
            embeddingStore.add(embedding, TextSegment.from(name, new Metadata().put("name", name)));
        }
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(names.size()));

        // then
        for (String name : names) {
            assertThat(searchNames(metadataKey("name").isEqualTo(name))).containsExactly(name);
        }
        assertThat(searchNames(metadataKey("name").isIn("O'Brien", "plain")))
                .containsExactlyInAnyOrder("O'Brien", "plain");
        assertThat(searchNames(metadataKey("name").isNotEqualTo("O'Brien")))
                .hasSize(names.size() - 1)
                .doesNotContain("O'Brien");
        assertThat(searchNames(metadataKey("name").containsString("%"))).containsExactly("50%");
        assertThat(searchNames(metadataKey("name").containsString("_"))).containsExactly("under_score");
        assertThat(searchNames(metadataKey("name").containsString("\\"))).containsExactly("back\\slash");
    }

    private List<String> searchNames(Filter filter) {
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed("test").content())
                .filter(filter)
                .maxResults(100)
                .build();
        return embeddingStore.search(request).matches().stream()
                .map(match -> match.embedded().metadata().getString("name"))
                .toList();
    }

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return embeddingModel;
    }

    @Override
    protected void clearStore() {
        embeddingStore.removeAll();
    }

    @Override
    protected boolean supportsContains() {
        return true;
    }

    private Map<String, ClickHouseDataType> toMetadataTypeMap() {
        Map<String, Object> map = createMetadata().toMap();
        Map<String, ClickHouseDataType> metadataTypeMap = new HashMap<>();

        map.forEach((k, v) -> metadataTypeMap.put(k, toClickHouseType(k, v)));

        return metadataTypeMap;
    }

    private void refreshEmbeddingStore(List<Metadata> matchingMetadatas, List<Metadata> notMatchingMetadatas) {
        // Close old embeddingStore
        if (embeddingStore != null) {
            try {
                embeddingStore.close();
            } catch (Exception e) {
                // ignore
            }
        }

        // Drop old table
        dropTable();

        metadataTypeMap = new HashMap<>();
        matchingMetadatas.forEach(metadata -> {
            Map<String, Object> map = metadata.toMap();
            map.forEach((k, v) -> metadataTypeMap.put(k, toClickHouseType(k, v)));
        });
        notMatchingMetadatas.forEach(metadata -> {
            Map<String, Object> map = metadata.toMap();
            map.forEach((k, v) -> metadataTypeMap.put(k, toClickHouseType(k, v)));
        });

        settings = ClickHouseSettings.builder()
                .url("http://" + clickhouse.getHost() + ":" + clickhouse.getMappedPort(8123))
                .table("langchain4j_" + ThreadLocalRandom.current().nextInt(0, Integer.MAX_VALUE))
                .username(USERNAME)
                .password(PASSWORD)
                .dimension(embeddingModel.dimension())
                .metadataTypeMap(metadataTypeMap)
                .build();

        embeddingStore = ClickHouseEmbeddingStore.builder().settings(settings).build();
    }

    private ClickHouseDataType toClickHouseType(String key, Object value) {
        if (value instanceof String) {
            return ClickHouseDataType.String;
        }
        if (value instanceof Integer) {
            return ClickHouseDataType.Int32;
        }
        if (value instanceof Long) {
            return ClickHouseDataType.Int64;
        }
        // FIXME: Store as String because of the precision loss.
        if (value instanceof Float) {
            return ClickHouseDataType.String;
        }
        if (value instanceof Double) {
            return ClickHouseDataType.String;
        }
        if (value instanceof UUID) {
            return ClickHouseDataType.UUID;
        }

        throw new UnsupportedOperationException(
                "Unsupported type: " + value.getClass().getName());
    }

    private void dropTable() {
        try (Client client = new Client.Builder()
                .addEndpoint(settings.getUrl())
                .setUsername(settings.getUsername())
                .setPassword(settings.getPassword())
                .serverSetting("allow_experimental_vector_similarity_index", "1")
                .build()) {

            CompletableFuture<CommandResponse> future = client.execute("DROP TABLE IF EXISTS " + settings.getTable());
            future.join();
        }
    }
}
