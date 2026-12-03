package dev.langchain4j.community.store.embedding.clickhouse;

import static dev.langchain4j.store.embedding.TestUtils.awaitUntilAsserted;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.clickhouse.data.ClickHouseDataType;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithRemovalIT;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

public class ClickHouseWithRemovalIT extends EmbeddingStoreWithRemovalIT {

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

    @Test
    void should_remove_only_the_given_ids_when_ids_contain_special_characters() {

        // given
        Embedding embedding = embeddingModel.embed("test").content();
        List<String> ids = List.of("a'b", "c\\d", "e\tf", "other");
        embeddingStore.addAll(ids, List.of(embedding, embedding, embedding, embedding), null);
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(4));

        // when
        embeddingStore.removeAll(List.of("a'b", "c\\d", "e\tf"));

        // then
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings())
                .extracting(EmbeddingMatch::embeddingId)
                .containsExactly("other"));
    }

    @Test
    void should_remove_only_matching_rows_when_filter_value_contains_special_characters() {

        // given
        Embedding embedding = embeddingModel.embed("test").content();
        for (String type : List.of("a'b", "back\\slash", "plain")) {
            embeddingStore.add(embedding, TextSegment.from(type, new Metadata().put("type", type)));
        }
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(3));

        // when
        embeddingStore.removeAll(metadataKey("type").isEqualTo("a'b"));
        embeddingStore.removeAll(metadataKey("type").isIn("back\\slash"));

        // then
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings())
                .extracting(match -> match.embedded().metadata().getString("type"))
                .containsExactly("plain"));
    }

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return embeddingModel;
    }

    private Map<String, ClickHouseDataType> toMetadataTypeMap() {
        Map<String, ClickHouseDataType> metadataTypeMap = new HashMap<>();

        metadataTypeMap.put("type", ClickHouseDataType.String);

        return metadataTypeMap;
    }
}
