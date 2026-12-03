package dev.langchain4j.community.store.embedding.cloudsql;

import static com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT;
import static dev.langchain4j.community.store.embedding.cloudsql.PostgresTestUtils.randomPGvector;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.Utils.randomUUID;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pgvector.PGvector;
import dev.langchain4j.community.store.embedding.cloudsql.index.DistanceStrategy;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsIn;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Stack;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class PostgresEmbeddingStoreConfigIT {

    @Container
    static PostgreSQLContainer<?> pgVector = new PostgreSQLContainer<>("pgvector/pgvector:pg15");

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().enable(INDENT_OUTPUT);
    private static final String TABLE_NAME = "JAVA_EMBEDDING_TEST_TABLE";
    private static final Integer VECTOR_SIZE = 384;
    private static final EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();
    private static EmbeddingStoreConfig embeddingStoreConfig;
    private static PostgresEngine engine;
    private static PostgresEmbeddingStore store;
    private static Connection defaultConnection;

    @BeforeAll
    static void beforeAll() throws SQLException {
        engine = new PostgresEngine.Builder()
                .host(pgVector.getHost())
                .port(pgVector.getFirstMappedPort())
                .user("test")
                .password("test")
                .database("test")
                .build();

        List<MetadataColumn> metadataColumns = new ArrayList<>();
        metadataColumns.add(new MetadataColumn("string", "text", true));
        metadataColumns.add(new MetadataColumn("uuid", "uuid", true));
        metadataColumns.add(new MetadataColumn("integer", "integer", true));
        metadataColumns.add(new MetadataColumn("long", "bigint", true));
        metadataColumns.add(new MetadataColumn("float", "real", true));
        metadataColumns.add(new MetadataColumn("double", "double precision", true));

        embeddingStoreConfig = new EmbeddingStoreConfig.Builder(TABLE_NAME, VECTOR_SIZE)
                .metadataColumns(metadataColumns)
                .storeMetadata(true)
                .build();

        defaultConnection = engine.getConnection();

        defaultConnection.createStatement().executeUpdate(String.format("DROP TABLE IF EXISTS \"%s\"", TABLE_NAME));

        engine.initVectorStoreTable(embeddingStoreConfig);

        List<String> metaColumnNames =
                metadataColumns.stream().map(c -> c.getName()).collect(Collectors.toList());

        store = new PostgresEmbeddingStore.Builder(engine, TABLE_NAME)
                .distanceStrategy(DistanceStrategy.COSINE_DISTANCE)
                .metadataColumns(metaColumnNames)
                .build();
    }

    @AfterEach
    void afterEach() throws SQLException {
        defaultConnection.createStatement().executeUpdate(String.format("TRUNCATE TABLE \"%s\"", TABLE_NAME));
    }

    @AfterAll
    static void afterAll() throws SQLException {
        defaultConnection.createStatement().executeUpdate(String.format("DROP TABLE IF EXISTS \"%s\"", TABLE_NAME));
        defaultConnection.close();
    }

    @Test
    void add_single_embedding_to_store() throws SQLException {
        PGvector vector = randomPGvector(VECTOR_SIZE);
        Embedding embedding = new Embedding(vector.toArray());
        String id = store.add(embedding);

        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\" FROM \"%s\" WHERE \"%s\" = '%s'",
                    embeddingStoreConfig.getEmbeddingColumn(), TABLE_NAME, embeddingStoreConfig.getIdColumn(), id));
            rs.next();
            PGvector response = (PGvector) rs.getObject(embeddingStoreConfig.getEmbeddingColumn());
            assertThat(response).isEqualTo(vector);
        }
    }

    @Test
    void add_embeddings_list_to_store() throws SQLException {
        List<PGvector> expectedVectors = new ArrayList<>();
        List<Embedding> embeddings = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            PGvector vector = randomPGvector(VECTOR_SIZE);
            expectedVectors.add(vector);
            embeddings.add(new Embedding(vector.toArray()));
        }
        List<String> ids = store.addAll(embeddings);
        String stringIds = ids.stream().map(id -> String.format("'%s'", id)).collect(Collectors.joining(","));

        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\" FROM \"%s\" WHERE \"%s\" IN (%s)",
                    embeddingStoreConfig.getEmbeddingColumn(),
                    TABLE_NAME,
                    embeddingStoreConfig.getIdColumn(),
                    stringIds));
            while (rs.next()) {
                PGvector response = (PGvector) rs.getObject(embeddingStoreConfig.getEmbeddingColumn());
                assertThat(expectedVectors).contains(response);
            }
        }
    }

    @Test
    void add_single_embedding_with_id_to_store() throws SQLException {
        PGvector vector = randomPGvector(VECTOR_SIZE);
        Embedding embedding = new Embedding(vector.toArray());
        String id = randomUUID();
        store.add(id, embedding);

        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\" FROM \"%s\" WHERE \"%s\" = '%s'",
                    embeddingStoreConfig.getEmbeddingColumn(), TABLE_NAME, embeddingStoreConfig.getIdColumn(), id));
            rs.next();
            PGvector response = (PGvector) rs.getObject(embeddingStoreConfig.getEmbeddingColumn());
            assertThat(response).isEqualTo(vector);
        }
    }

    @Test
    void add_single_embedding_with_content_to_store() throws SQLException, JsonProcessingException {
        PGvector vector = randomPGvector(VECTOR_SIZE);
        Embedding embedding = new Embedding(vector.toArray());

        Map<String, Object> metaMap = new HashMap<>();
        metaMap.put("string", "s");
        metaMap.put("uuid", UUID.randomUUID());
        metaMap.put("integer", 1);
        metaMap.put("long", 1L);
        metaMap.put("float", 1f);
        metaMap.put("double", 1d);
        metaMap.put("extra", "not in table columns");
        metaMap.put("extra_credits", 10);
        Metadata metadata = new Metadata(metaMap);
        TextSegment textSegment = new TextSegment("this is a test text", metadata);
        String id = store.add(embedding, textSegment);

        String metadataColumnNames = metaMap.entrySet().stream()
                .filter(e -> !e.getKey().contains("extra"))
                .map(e -> "\"" + e.getKey() + "\"")
                .collect(Collectors.joining(", "));

        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\", %s, \"%s\" FROM \"%s\" WHERE \"%s\" = '%s'",
                    embeddingStoreConfig.getEmbeddingColumn(),
                    metadataColumnNames,
                    embeddingStoreConfig.getMetadataJsonColumn(),
                    TABLE_NAME,
                    embeddingStoreConfig.getIdColumn(),
                    id));
            Map<String, Object> extraMetaMap = new HashMap<>();
            Map<String, Object> metadataJsonMap = null;
            while (rs.next()) {
                PGvector response = (PGvector) rs.getObject(embeddingStoreConfig.getEmbeddingColumn());
                assertThat(response).isEqualTo(vector);
                for (String column : metaMap.keySet()) {
                    if (column.contains("extra")) {
                        extraMetaMap.put(column, metaMap.get(column));
                    } else {
                        assertThat(rs.getObject(column)).isEqualTo(metaMap.get(column));
                    }
                }
                String metadataJsonString =
                        getOrDefault(rs.getString(embeddingStoreConfig.getMetadataJsonColumn()), "{}");
                metadataJsonMap = OBJECT_MAPPER.readValue(metadataJsonString, Map.class);
            }
            assertThat(extraMetaMap.size()).isEqualTo(metadataJsonMap.size());
            for (String key : extraMetaMap.keySet()) {
                assertThat(extraMetaMap.get(key).equals((metadataJsonMap.get(key))))
                        .isTrue();
            }
        }
    }

    @Test
    void add_embeddings_list_and_content_list_to_store() throws SQLException, JsonProcessingException {
        Map<PGvector, Integer> expectedVectorsAndIndexes = new HashMap<>();
        Map<Integer, Map<String, Object>> metaMaps = new HashMap<>();
        List<Embedding> embeddings = new ArrayList<>();
        List<TextSegment> textSegments = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            PGvector vector = randomPGvector(VECTOR_SIZE);
            expectedVectorsAndIndexes.put(vector, i);
            embeddings.add(new Embedding(vector.toArray()));
            Map<String, Object> metaMap = new HashMap<>();
            metaMap.put("string", "s" + i);
            metaMap.put("uuid", UUID.randomUUID());
            metaMap.put("integer", i);
            metaMap.put("long", 1L);
            metaMap.put("float", 1f);
            metaMap.put("double", 1d);
            metaMap.put("extra", "not in table columns " + i);
            metaMap.put("extra_credits", 100 + i);
            metaMaps.put(i, metaMap);
            Metadata metadata = new Metadata(metaMap);
            textSegments.add(new TextSegment("this is a test text " + i, metadata));
        }

        List<String> ids = store.addAll(embeddings, textSegments);
        String stringIds = ids.stream().map(id -> String.format("'%s'", id)).collect(Collectors.joining(","));

        String metadataColumnNames = metaMaps.get(0).entrySet().stream()
                .filter(e -> !e.getKey().contains("extra"))
                .map(e -> "\"" + e.getKey() + "\"")
                .collect(Collectors.joining(", "));

        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\", %s ,\"%s\" FROM \"%s\" WHERE \"%s\" IN (%s)",
                    embeddingStoreConfig.getEmbeddingColumn(),
                    metadataColumnNames,
                    embeddingStoreConfig.getMetadataJsonColumn(),
                    TABLE_NAME,
                    embeddingStoreConfig.getIdColumn(),
                    stringIds));
            Map<String, Object> extraMetaMap = new HashMap<>();
            Map<String, Object> metadataJsonMap = null;
            while (rs.next()) {
                PGvector response = (PGvector) rs.getObject(embeddingStoreConfig.getEmbeddingColumn());
                assertThat(expectedVectorsAndIndexes.keySet()).contains(response);
                int index = expectedVectorsAndIndexes.get(response);
                for (String column : metaMaps.get(index).keySet()) {
                    if (column.contains("extra")) {
                        extraMetaMap.put(column, metaMaps.get(index).get(column));
                    } else {
                        assertThat(rs.getObject(column))
                                .isEqualTo(metaMaps.get(index).get(column));
                    }
                }
                String metadataJsonString =
                        getOrDefault(rs.getString(embeddingStoreConfig.getMetadataJsonColumn()), "{}");
                metadataJsonMap = OBJECT_MAPPER.readValue(metadataJsonString, Map.class);
            }
            assertThat(metadataJsonMap).isNotNull();
            assertThat(extraMetaMap.size()).isEqualTo(metadataJsonMap.size());
            for (String key : extraMetaMap.keySet()) {
                assertThat(extraMetaMap.get(key).equals((metadataJsonMap.get(key))))
                        .isTrue();
            }
        }
    }

    @Test
    void remove_all_from_store() throws SQLException {
        List<Embedding> embeddings = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            PGvector vector = randomPGvector(VECTOR_SIZE);
            embeddings.add(new Embedding(vector.toArray()));
        }
        List<String> ids = store.addAll(embeddings);
        String stringIds = ids.stream().map(id -> String.format("'%s'", id)).collect(Collectors.joining(","));
        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            // assert IDs exist
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\" FROM \"%s\" WHERE \"%s\" IN (%s)",
                    embeddingStoreConfig.getIdColumn(), TABLE_NAME, embeddingStoreConfig.getIdColumn(), stringIds));
            while (rs.next()) {
                String response = rs.getString(embeddingStoreConfig.getIdColumn());
                assertThat(ids).contains(response);
            }
        }

        store.removeAll(ids);

        try (Statement statement = defaultConnection.createStatement()) {
            PGvector.addVectorType(defaultConnection);
            // assert IDs were removed
            ResultSet rs = statement.executeQuery(String.format(
                    "SELECT \"%s\" FROM \"%s\" WHERE \"%s\" IN (%s)",
                    embeddingStoreConfig.getIdColumn(), TABLE_NAME, embeddingStoreConfig.getIdColumn(), stringIds));
            assertThat(rs.isBeforeFirst()).isFalse();
        }
    }

    @Test
    void search_for_vector_min_score_0() {
        List<Embedding> embeddings = new ArrayList<>();
        List<TextSegment> textSegments = new ArrayList<>();
        Map<Integer, Map<String, Object>> metaMaps = new HashMap<>();

        Stack<String> hayStack = new Stack<>();
        for (int i = 0; i < 10; i++) {
            PGvector vector = randomPGvector(VECTOR_SIZE);
            embeddings.add(new Embedding(vector.toArray()));
            Map<String, Object> metaMap = new HashMap<>();
            metaMap.put("string", "s" + i);
            metaMap.put("uuid", UUID.randomUUID());
            metaMap.put("integer", i);
            metaMap.put("long", 1L);
            metaMap.put("float", 1f);
            metaMap.put("double", 1d);
            metaMap.put("extra", "not in table columns " + i);
            metaMap.put("extra_credits", 100 + i);
            Metadata metadata = new Metadata(metaMap);
            textSegments.add(new TextSegment("this is a test text " + i, metadata));
            metaMaps.put(i, metaMap);

            hayStack.push("s" + i);
        }

        store.addAll(embeddings, textSegments);

        // filter by a column
        IsIn isIn = new IsIn("string", hayStack);

        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddings.get(1))
                .maxResults(10)
                .minScore(0.0)
                .filter(isIn)
                .build();

        List<EmbeddingMatch<TextSegment>> result = store.search(request).matches();

        // should return all 10
        assertThat(result.size()).isEqualTo(10);

        for (EmbeddingMatch<TextSegment> match : result) {
            Map<String, Object> matchMetadata = match.embedded().metadata().toMap();
            Integer index = (Integer) matchMetadata.get("integer");
            assertThat(match.embedded().text()).contains("this is a test text " + index);
            // metadata json should be unpacked into the original columns
            for (String column : matchMetadata.keySet()) {
                assertThat(matchMetadata.get(column))
                        .isEqualTo(metaMaps.get(index).get(column));
            }
        }
    }

    @Test
    void search_for_vector_specific_min_score_embedding_model() {
        List<String> testTexts = Arrays.asList("cat", "dog", "car", "truck");
        List<Embedding> embeddings = new ArrayList<>();
        List<TextSegment> textSegments = new ArrayList<>();

        for (String text : testTexts) {
            Map<String, Object> metaMap = new HashMap<>();
            metaMap.put("string", "s" + text);
            metaMap.put("uuid", UUID.randomUUID());
            metaMap.put("integer", 1);
            metaMap.put("long", 1L);
            metaMap.put("float", 1f);
            metaMap.put("double", 1d);
            metaMap.put("extra", "not in table columns ");
            metaMap.put("extra_credits", 100);
            Metadata metadata = new Metadata(metaMap);
            textSegments.add(new TextSegment(text, metadata));
            // using AllMiniLmL6V2QuantizedEmbeddingModel for consistency with other implementations
            embeddings.add(embeddingModel.embed(text).content());
        }

        store.addAll(embeddings, textSegments);
        // search for "cat"
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddings.get(0))
                .maxResults(2)
                .minScore(0.5)
                .build();

        List<EmbeddingMatch<TextSegment>> result = store.search(request).matches();
        // should get 2 hits
        assertThat(result.size()).isEqualTo(2);
        List<String> expectedSearchResult = Arrays.asList("cat", "dog");
        List<String> actualSearchResult = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> match : result) {
            actualSearchResult.add(match.embedded().text());
        }
        assertThat(actualSearchResult).isEqualTo(expectedSearchResult);

        // search for "cat" using a higher minScore
        request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddings.get(0))
                .minScore(0.9)
                .build();

        result = store.search(request).matches();

        // should get 1 hit
        assertThat(result.size()).isEqualTo(1);
        assertThat(result.get(0).embedded().text()).isEqualTo("cat");
    }

    @Test
    void should_match_filter_values_with_special_characters_literally() {
        List<String> values = List.of("O'Brien", "back\\slash", "50%", "under_score", "quo\"te", "plain");
        Embedding embedding = embeddingModel.embed("test").content();
        List<Embedding> embeddings = new ArrayList<>();
        List<TextSegment> textSegments = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            embeddings.add(embedding);
            textSegments.add(new TextSegment(
                    values.get(i), new Metadata().put("string", values.get(i)).put("integer", i)));
        }
        store.addAll(embeddings, textSegments);

        for (String value : values) {
            assertThat(searchStrings(metadataKey("string").isEqualTo(value))).containsExactly(value);
        }
        assertThat(searchStrings(metadataKey("string").isIn("O'Brien"))).containsExactly("O'Brien");
        assertThat(searchStrings(metadataKey("string").isNotIn("O'Brien", "plain")))
                .containsExactlyInAnyOrder("back\\slash", "50%", "under_score", "quo\"te");
        assertThat(searchStrings(metadataKey("string").containsString("%"))).containsExactly("50%");
        assertThat(searchStrings(metadataKey("string").containsString("_"))).containsExactly("under_score");
        assertThat(searchStrings(metadataKey("string").containsString("k\\s"))).containsExactly("back\\slash");
        assertThat(searchStrings(metadataKey("string").containsString("'b"))).containsExactly("O'Brien");
    }

    @Test
    void should_match_only_rows_of_one_tenant_when_combining_filters() throws SQLException {
        String tableName = "JAVA_EMBEDDING_TENANT_TEST_TABLE";
        engine.initVectorStoreTable(new EmbeddingStoreConfig.Builder(tableName, VECTOR_SIZE)
                .metadataColumns(
                        List.of(new MetadataColumn("tenant", "text", true), new MetadataColumn("k", "text", true)))
                .overwriteExisting(true)
                .build());
        try {
            PostgresEmbeddingStore tenantStore = new PostgresEmbeddingStore.Builder(engine, tableName)
                    .distanceStrategy(DistanceStrategy.COSINE_DISTANCE)
                    .metadataColumns(List.of("tenant", "k"))
                    .build();
            Embedding embedding = embeddingModel.embed("test").content();
            for (String tenant : List.of("a", "b")) {
                tenantStore.add(
                        embedding,
                        new TextSegment(
                                tenant + "-x",
                                new Metadata().put("tenant", tenant).put("k", "x")));
                tenantStore.add(
                        embedding,
                        new TextSegment(
                                tenant + "-y",
                                new Metadata().put("tenant", tenant).put("k", "y")));
                tenantStore.add(embedding, new TextSegment(tenant + "-none", new Metadata().put("tenant", tenant)));
            }

            assertThat(searchTexts(
                            tenantStore,
                            metadataKey("tenant")
                                    .isEqualTo("a")
                                    .and(metadataKey("k").isNotEqualTo("x"))))
                    .containsExactlyInAnyOrder("a-y", "a-none");
            assertThat(searchTexts(
                            tenantStore,
                            metadataKey("tenant")
                                    .isEqualTo("a")
                                    .and(metadataKey("k").isNotIn("x"))))
                    .containsExactlyInAnyOrder("a-y", "a-none");
            assertThat(searchTexts(
                            tenantStore,
                            metadataKey("k")
                                    .isNotEqualTo("x")
                                    .and(metadataKey("tenant").isEqualTo("a"))))
                    .containsExactlyInAnyOrder("a-y", "a-none");
        } finally {
            defaultConnection.createStatement().executeUpdate(String.format("DROP TABLE IF EXISTS \"%s\"", tableName));
        }
    }

    private static List<String> searchTexts(PostgresEmbeddingStore embeddingStore, Filter filter) {
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed("test").content())
                .maxResults(100)
                .minScore(0.0)
                .filter(filter)
                .build();
        return embeddingStore.search(request).matches().stream()
                .map(match -> match.embedded().text())
                .toList();
    }

    private static List<String> searchStrings(Filter filter) {
        EmbeddingSearchRequest request = EmbeddingSearchRequest.builder()
                .queryEmbedding(embeddingModel.embed("test").content())
                .maxResults(100)
                .minScore(0.0)
                .filter(filter)
                .build();
        return store.search(request).matches().stream()
                .map(match -> match.embedded() == null
                        ? null
                        : match.embedded().metadata().getString("string"))
                .toList();
    }
}
