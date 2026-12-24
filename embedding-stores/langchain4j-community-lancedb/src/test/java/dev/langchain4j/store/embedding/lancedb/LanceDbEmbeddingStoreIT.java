package dev.langchain4j.store.embedding.lancedb;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.allminilml6v2q.AllMiniLmL6V2QuantizedEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.EmbeddingStoreWithFilteringIT;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.apache.arrow.memory.BufferAllocator;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.VarCharVector;
import org.apache.arrow.vector.VectorSchemaRoot;
import org.apache.arrow.vector.ipc.ArrowFileReader;
import org.apache.arrow.vector.util.ByteArrayReadableSeekableByteChannel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lance.namespace.LanceNamespace;
import org.lance.namespace.model.QueryTableRequest;
import org.lance.namespace.model.QueryTableRequestColumns;
import org.lance.namespace.model.QueryTableRequestVector;

class LanceDbEmbeddingStoreIT extends EmbeddingStoreWithFilteringIT {

    EmbeddingModel embeddingModel = new AllMiniLmL6V2QuantizedEmbeddingModel();
    EmbeddingStore<TextSegment> embeddingStore;

    @TempDir
    Path tempDir;

    @Override
    protected EmbeddingStore<TextSegment> embeddingStore() {
        if (embeddingStore == null) {
            Map<String, String> config = Map.of("root", tempDir.toString());
            LanceNamespace namespace = LanceNamespace.connect("dir", config, new RootAllocator());
            String tableName = "test-table-" + System.nanoTime();
            embeddingStore = new LanceDbEmbeddingStore(
                    namespace, tableName, embeddingModel.dimension(), LanceDbEmbeddingStore.DistanceType.l2);
        }
        return embeddingStore;
    }

    @Override
    protected EmbeddingModel embeddingModel() {
        return embeddingModel;
    }

    @Override
    protected void clearStore() {
        // no-op: embeddingStore() lazily creates a fresh table per test, so there is nothing to clear yet
    }

    @Override
    protected boolean supportsContains() {
        // Filters are evaluated client-side (see LanceDbEmbeddingStore#search), so any Filter type -
        // including ContainsString - works via Filter#test, regardless of native LanceDB query support.
        return true;
    }

    @Override
    protected boolean testFloatExactly() {
        return false;
    }

    @Override
    protected boolean testDoubleExactly() {
        return false;
    }

    @Test
    void should_select_only_the_given_ids_when_ids_contain_special_characters() throws Exception {

        // given
        LanceNamespace namespace =
                LanceNamespace.connect("dir", Map.of("root", tempDir.toString()), new RootAllocator());
        String tableName = "test-ids-" + System.nanoTime();
        LanceDbEmbeddingStore store = new LanceDbEmbeddingStore(namespace, tableName, 2);
        List<String> ids = List.of("a'b", "c\\d", "plain");
        Embedding embedding = Embedding.from(new float[] {1f, 0f});
        store.addAll(ids, Collections.nCopies(ids.size(), embedding), null);

        assertThat(queryIds(namespace, tableName, LanceDbEmbeddingStore.idPredicate(List.of("a'b", "c\\d"))))
                .containsExactlyInAnyOrder("a'b", "c\\d");
    }

    @Test
    void should_match_filter_values_with_special_characters_literally() throws Exception {

        // given
        LanceNamespace namespace =
                LanceNamespace.connect("dir", Map.of("root", tempDir.toString()), new RootAllocator());
        String tableName = "test-values-" + System.nanoTime();
        LanceDbEmbeddingStore store = new LanceDbEmbeddingStore(namespace, tableName, 2);
        List<String> values = List.of("O'Brien", "back\\slash", "plain");
        Embedding embedding = Embedding.from(new float[] {1f, 0f});
        List<String> ids = new ArrayList<>();
        for (String value : values) {
            ids.add(store.add(embedding, TextSegment.from(value, new Metadata().put("name", value))));
        }

        // then
        for (int i = 0; i < values.size(); i++) {
            String value = values.get(i);
            assertThat(queryIds(namespace, tableName, "text = " + LanceDbFilterMapper.formatValue(value)))
                    .containsExactly(ids.get(i));
            assertThat(store.search(EmbeddingSearchRequest.builder()
                                    .queryEmbedding(embedding)
                                    .filter(metadataKey("name").isEqualTo(value))
                                    .build())
                            .matches())
                    .extracting(EmbeddingMatch::embeddingId)
                    .containsExactly(ids.get(i));
        }
    }

    @Test
    void should_keep_non_ascii_id_and_text() {
        LanceNamespace namespace =
                LanceNamespace.connect("dir", Map.of("root", tempDir.toString()), new RootAllocator());
        LanceDbEmbeddingStore store = new LanceDbEmbeddingStore(namespace, "test-utf-8-" + System.nanoTime(), 2);
        Embedding embedding = Embedding.from(new float[] {1f, 0f});
        TextSegment segment = TextSegment.from("Café crème, 你好世界", Metadata.from("name", "é"));

        store.addAll(List.of("id-é"), List.of(embedding), List.of(segment));

        List<EmbeddingMatch<TextSegment>> matches = store.search(EmbeddingSearchRequest.builder()
                        .queryEmbedding(embedding)
                        .build())
                .matches();
        assertThat(matches).hasSize(1);
        assertThat(matches.get(0).embeddingId()).isEqualTo("id-é");
        assertThat(matches.get(0).embedded()).isEqualTo(segment);
    }

    private static List<String> queryIds(LanceNamespace namespace, String tableName, String filter) throws Exception {
        QueryTableRequest query = new QueryTableRequest();
        query.setId(List.of(tableName));
        query.setVectorColumn("vector");
        QueryTableRequestVector vector = new QueryTableRequestVector();
        vector.setSingleVector(List.of(1f, 0f));
        query.setVector(vector);
        query.setK(100);
        query.setFilter(filter);
        query.setPrefilter(true);
        QueryTableRequestColumns columns = new QueryTableRequestColumns();
        columns.setColumnNames(List.of("id"));
        query.setColumns(columns);

        List<String> ids = new ArrayList<>();
        try (BufferAllocator allocator = new RootAllocator();
                ArrowFileReader reader = new ArrowFileReader(
                        new ByteArrayReadableSeekableByteChannel(namespace.queryTable(query)), allocator)) {
            for (int i = 0; i < reader.getRecordBlocks().size(); i++) {
                reader.loadRecordBatch(reader.getRecordBlocks().get(i));
                VectorSchemaRoot root = reader.getVectorSchemaRoot();
                VarCharVector idVector = (VarCharVector) root.getVector("id");
                for (int row = 0; row < root.getRowCount(); row++) {
                    ids.add(new String(idVector.get(row)));
                }
            }
        }
        return ids;
    }
}
