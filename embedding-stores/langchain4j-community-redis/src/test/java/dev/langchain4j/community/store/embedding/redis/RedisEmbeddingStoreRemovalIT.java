package dev.langchain4j.community.store.embedding.redis;

import static com.redis.testcontainers.RedisStackContainer.DEFAULT_IMAGE_NAME;
import static com.redis.testcontainers.RedisStackContainer.DEFAULT_TAG;
import static dev.langchain4j.community.store.embedding.redis.RedisSchema.JSON_PATH_PREFIX;
import static dev.langchain4j.internal.Utils.randomUUID;
import static dev.langchain4j.store.embedding.TestUtils.awaitUntilAsserted;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.redis.testcontainers.RedisContainer;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithRemovalIT;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.UnifiedJedis;
import redis.clients.jedis.search.schemafields.TagField;

class RedisEmbeddingStoreRemovalIT extends EmbeddingStoreWithRemovalIT {

    static RedisContainer redis = new RedisContainer(DEFAULT_IMAGE_NAME.withTag(DEFAULT_TAG));

    EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();

    UnifiedJedis unifiedJedis = new UnifiedJedis(
            new HostAndPort(redis.getHost(), redis.getFirstMappedPort()),
            DefaultJedisClientConfig.builder().build());

    RedisEmbeddingStore embeddingStore = RedisEmbeddingStore.builder()
            .unifiedJedis(unifiedJedis)
            .indexName(randomUUID())
            .prefix(randomUUID() + ":")
            .dimension(embeddingModel.dimension())
            .metadataConfig(
                    Map.of("type", TagField.of(JSON_PATH_PREFIX + "type").as("type")))
            .build();

    @Test
    void should_not_fail_when_remove_all_by_filter_matches_nothing() {

        // given
        Embedding embedding = embeddingModel().embed("test").content();
        embeddingStore().add(embedding);

        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(1));

        // when / then — filter matches zero documents; must not call DEL with zero keys
        embeddingStore().removeAll(metadataKey("type").isEqualTo("nonexistent"));

        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(1));
    }

    @Test
    void should_remove_only_matching_documents_when_filter_value_contains_special_characters() {

        // given
        Embedding embedding = embeddingModel().embed("test").content();
        for (String type : List.of("a'b", "x|y", "foo bar", "plain")) {
            embeddingStore().add(embedding, TextSegment.from(type, new Metadata().put("type", type)));
        }
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(4));

        // when
        embeddingStore().removeAll(metadataKey("type").isEqualTo("a'b"));
        embeddingStore().removeAll(metadataKey("type").isIn("x|y", "foo bar"));

        // then
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings())
                .extracting(match -> match.embedded().metadata().getString("type"))
                .containsExactly("plain"));
    }

    @Test
    void should_remove_only_the_given_ids_when_ids_contain_special_characters() {

        // given
        Embedding embedding = embeddingModel().embed("test").content();
        embeddingStore().addAll(List.of("a*b", "other"), List.of(embedding, embedding), null);
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings()).hasSize(2));

        // when
        embeddingStore().remove("a*b");

        // then
        awaitUntilAsserted(() -> assertThat(getAllEmbeddings())
                .extracting(EmbeddingMatch::embeddingId)
                .containsExactly("other"));
    }

    @BeforeAll
    static void beforeAll() {
        redis.start();
    }

    @AfterAll
    static void afterAll() {
        redis.stop();
    }

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        return embeddingStore;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return embeddingModel;
    }
}
