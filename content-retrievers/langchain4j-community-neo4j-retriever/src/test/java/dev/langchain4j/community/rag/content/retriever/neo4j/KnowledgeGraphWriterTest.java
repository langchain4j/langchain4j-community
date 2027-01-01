package dev.langchain4j.community.rag.content.retriever.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.langchain4j.community.data.document.graph.GraphDocument;
import dev.langchain4j.community.data.document.graph.GraphNode;
import dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStore;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/**
 * Checks the queries sent by the writer, without a database.
 */
class KnowledgeGraphWriterTest {

    private static final GraphDocument GRAPH_DOCUMENT =
            GraphDocument.from(Set.of(GraphNode.from("keanu", "Person")), Set.of(), Document.from("Keanu acted"));
    private static final EmbeddingModel EMBEDDING_MODEL = new EmbeddingModel() {
        @Override
        public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
            return Response.from(
                    segments.stream().map(s -> Embedding.from(new float[] {1})).toList());
        }
    };

    private static final String SET_TYPE = " WITH source, row SET source:$(row.type) RETURN count(*) AS total";
    private static final String WRITE_ROW = " SET source += row.props WITH row, source"
            + " CALL db.create.setNodeVectorProperty(source, $embeddingProperty, row.embeddingRow) RETURN count(*)";

    private final Neo4jGraph graph = mock(Neo4jGraph.class);

    @Test
    void should_merge_nodes() {
        KnowledgeGraphWriter writer =
                KnowledgeGraphWriter.builder().graph(graph).build();

        assertThat(nodeImportQuery(writer, false))
                .isEqualTo("UNWIND $rows AS row MERGE (source:`__Entity__` {id: row.id})" + SET_TYPE);
    }

    @Test
    void should_merge_nodes_linked_to_their_document() {
        KnowledgeGraphWriter writer =
                KnowledgeGraphWriter.builder().graph(graph).build();

        assertThat(nodeImportQuery(writer, true))
                .isEqualTo("MERGE (d:`Document` {id: $document.metadata.id})"
                        + " SET d.text = $document.text SET d += $document.metadata"
                        + " WITH d UNWIND $rows AS row MERGE (source:`__Entity__` {id: row.id})"
                        + " MERGE (d)-[:`HAS_ENTITY`]->(source)"
                        + SET_TYPE);
    }

    @Test
    void should_quote_names() {
        KnowledgeGraphWriter writer = KnowledgeGraphWriter.builder()
                .graph(graph)
                .label("Label ` to \\ sanitize")
                .idProperty("my ` id")
                .textProperty("my ` text")
                .relType("HAS ` ENTITY")
                .build();

        assertThat(nodeImportQuery(writer, true))
                .isEqualTo("MERGE (d:`Document` {`my `` id`: $document.metadata.`my `` id`})"
                        + " SET d.`my `` text` = $document.text SET d += $document.metadata"
                        + " WITH d UNWIND $rows AS row MERGE (source:`Label `` to \\ sanitize` {`my `` id`: row.id})"
                        + " MERGE (d)-[:`HAS `` ENTITY`]->(source)"
                        + SET_TYPE);
    }

    @Test
    void should_not_quote_twice_an_already_quoted_relationship_type() {
        KnowledgeGraphWriter writer = KnowledgeGraphWriter.builder()
                .graph(graph)
                .relType("`HAS `` ENTITY`")
                .build();

        assertThat(nodeImportQuery(writer, true)).contains(" MERGE (d)-[:`HAS `` ENTITY`]->(source) ");
    }

    @Test
    void should_store_embeddings_of_nodes_linked_to_their_document() {
        assertThat(entityCreationQuery("Custom", "id", "HAS_ENTITY"))
                .isEqualTo("MERGE (d:`Document` {id: $document.metadata.id})"
                        + " SET d.text = $document.text SET d += $document.metadata"
                        + " WITH d UNWIND $rows AS row MERGE (source:`Custom` {id: row.id})"
                        + " MERGE (d)-[:`HAS_ENTITY`]->(source)"
                        + WRITE_ROW);
    }

    @Test
    void should_use_the_id_property_of_the_store() {
        assertThat(entityCreationQuery("Custom", "my id", "HAS_ENTITY"))
                .startsWith("MERGE (d:`Document` {`my id`: $document.metadata.`my id`})")
                .contains(" MERGE (source:`Custom` {`my id`: row.`my id`}) ");
    }

    @Test
    void should_store_embeddings_when_names_contain_a_percent_sign() {
        assertThat(entityCreationQuery("100%s", "id", "50%d"))
                .contains(" MERGE (source:`100%s` {id: row.id}) MERGE (d)-[:`50%d`]->(source) ");
    }

    @Test
    void should_restore_the_query_of_the_store() {
        Map<String, Object> storeParams = Map.of("key", "value");
        Neo4jEmbeddingStore embeddingStore = mock(Neo4jEmbeddingStore.class);
        when(embeddingStore.getLabel()).thenReturn("Custom");
        when(embeddingStore.getIdProperty()).thenReturn("id");
        when(embeddingStore.getEntityCreationQuery()).thenReturn("CREATE (:%1$s)");
        when(embeddingStore.getAdditionalParams()).thenReturn(storeParams);
        doThrow(new RuntimeException("not available")).when(embeddingStore).addAll(any(), any(), any());

        KnowledgeGraphWriter writer = KnowledgeGraphWriter.builder()
                .graph(graph)
                .embeddingStore(embeddingStore)
                .embeddingModel(EMBEDDING_MODEL)
                .build();

        assertThatThrownBy(() -> writer.addGraphDocuments(List.of(GRAPH_DOCUMENT), true))
                .hasMessage("not available");

        InOrder inOrder = inOrder(embeddingStore);
        inOrder.verify(embeddingStore).addAll(any(), any(), any());
        inOrder.verify(embeddingStore).setEntityCreationQuery("CREATE (:%1$s)");
        inOrder.verify(embeddingStore).setAdditionalParams(storeParams);
    }

    private String nodeImportQuery(KnowledgeGraphWriter writer, boolean includeSource) {
        writer.addGraphDocuments(List.of(GRAPH_DOCUMENT), includeSource);

        ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
        verify(graph, times(2)).executeWrite(queries.capture(), anyMap());
        return queries.getAllValues().get(0);
    }

    /**
     * The query run by the embedding store, which formats the template set by the writer.
     */
    private String entityCreationQuery(String storeLabel, String storeIdProperty, String relType) {
        Neo4jEmbeddingStore embeddingStore = mock(Neo4jEmbeddingStore.class);
        when(embeddingStore.getLabel()).thenReturn(storeLabel);
        when(embeddingStore.getIdProperty()).thenReturn(storeIdProperty);

        KnowledgeGraphWriter.builder()
                .graph(graph)
                .relType(relType)
                .embeddingStore(embeddingStore)
                .embeddingModel(EMBEDDING_MODEL)
                .build()
                .addGraphDocuments(List.of(GRAPH_DOCUMENT), true);

        ArgumentCaptor<String> template = ArgumentCaptor.forClass(String.class);
        verify(embeddingStore, times(2)).setEntityCreationQuery(template.capture());
        return template.getAllValues().get(0).formatted("label", "idProperty", "props", "embeddingRow");
    }
}
