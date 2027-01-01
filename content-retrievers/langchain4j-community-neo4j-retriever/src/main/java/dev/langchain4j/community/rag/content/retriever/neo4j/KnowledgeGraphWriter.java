package dev.langchain4j.community.rag.content.retriever.neo4j;

import static dev.langchain4j.community.rag.content.retriever.neo4j.Neo4jUtils.generateMD5;
import static dev.langchain4j.community.rag.content.retriever.neo4j.Neo4jUtils.sanitizeOrThrows;
import static dev.langchain4j.community.store.embedding.neo4j.EntityCreationQueries.ROW;
import static dev.langchain4j.community.store.embedding.neo4j.EntityCreationQueries.writeRowTemplate;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;
import static org.neo4j.cypherdsl.core.Cypher.allLabels;
import static org.neo4j.cypherdsl.core.Cypher.asterisk;
import static org.neo4j.cypherdsl.core.Cypher.count;
import static org.neo4j.cypherdsl.core.Cypher.merge;
import static org.neo4j.cypherdsl.core.Cypher.node;
import static org.neo4j.cypherdsl.core.Cypher.parameter;
import static org.neo4j.cypherdsl.core.Cypher.property;
import static org.neo4j.cypherdsl.core.Cypher.setLabel;
import static org.neo4j.cypherdsl.core.Cypher.unwind;

import dev.langchain4j.Experimental;
import dev.langchain4j.community.data.document.graph.GraphDocument;
import dev.langchain4j.community.data.document.graph.GraphNode;
import dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStore;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.neo4j.cypherdsl.core.Expression;
import org.neo4j.cypherdsl.core.Node;
import org.neo4j.cypherdsl.core.StatementBuilder.OngoingUpdate;
import org.neo4j.cypherdsl.core.renderer.Renderer;

@Experimental
public class KnowledgeGraphWriter {

    /* default configs */
    public static final String DEFAULT_ID_PROP = "id";
    public static final String DEFAULT_TEXT_PROP = "text";
    public static final String DEFAULT_LABEL = "__Entity__";
    public static final String DEFAULT_CONS_NAME = "knowledge_cons";
    public static final String DEFAULT_REL_TYPE = "HAS_ENTITY";

    private static final Pattern QUOTED_NAME = Pattern.compile("`((?:[^`]|``)+)`");

    final String label;
    final String relType;
    final String sanitizedLabel;
    final String constraintName;

    final String idProperty;
    final String sanitizedIdProperty;
    final String textProperty;
    private final String rowIdKey;

    private final Neo4jGraph graph;
    private final Neo4jEmbeddingStore embeddingStore;
    private EmbeddingModel embeddingModel = null;

    public KnowledgeGraphWriter(
            Neo4jGraph graph,
            String idProperty,
            String label,
            String textProperty,
            String relType,
            String constraintName,
            Neo4jEmbeddingStore embeddingStore,
            EmbeddingModel embeddingModel) {
        this.graph = ensureNotNull(graph, "graph");

        this.embeddingStore = embeddingStore;
        final boolean storeIsNull = this.embeddingStore == null;
        if (!storeIsNull) {
            this.embeddingModel = ensureNotNull(embeddingModel, "embeddingModel");
        }

        // if embeddingStore then label is taken from there
        this.label = storeIsNull ? getOrDefault(label, DEFAULT_LABEL) : this.embeddingStore.getLabel();
        this.relType = unquote(getOrDefault(relType, DEFAULT_REL_TYPE));

        // the store has its own id property, for the entities and in the rows it writes
        this.rowIdKey = storeIsNull ? DEFAULT_ID_PROP : this.embeddingStore.getIdProperty();
        this.idProperty = getOrDefault(idProperty, this.rowIdKey);
        this.textProperty = getOrDefault(textProperty, DEFAULT_TEXT_PROP);
        this.constraintName = getOrDefault(constraintName, DEFAULT_CONS_NAME);

        /* sanitize labels and property names, to prevent from Cypher Injections */

        this.sanitizedLabel = sanitizeOrThrows(this.label, "label");
        this.sanitizedIdProperty = sanitizeOrThrows(this.idProperty, "idProperty");

        // only used in queries built with Cypher-DSL, which quotes them: just check that they can be
        sanitizeOrThrows(this.relType, "relType");
        sanitizeOrThrows(this.textProperty, "textProperty");

        createConstraint();
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * The relationship type was not quoted in the queries, so one with special characters had to be passed already
     * quoted. It still can be, without being quoted twice.
     */
    private static String unquote(String name) {
        final Matcher matcher = QUOTED_NAME.matcher(name);
        return matcher.matches() ? matcher.group(1).replace("``", "`") : name;
    }

    private void createConstraint() {
        // Check and create constraint if not exists
        final String constraintQuery = String.format(
                "CREATE CONSTRAINT %s IF NOT EXISTS FOR (b:%s) REQUIRE b.%s IS UNIQUE;",
                constraintName, sanitizedLabel, sanitizedIdProperty);
        graph.executeWrite(constraintQuery);
        graph.refreshSchema();
    }

    public void addGraphDocuments(List<GraphDocument> graphDocuments, boolean includeSource) {

        for (GraphDocument graphDoc : graphDocuments) {
            Document source = graphDoc.source();

            // Import nodes
            Map<String, Object> nodeParams = new HashMap<>();
            if (embeddingStore == null) {
                nodeParams.put(
                        "rows", graphDoc.nodes().stream().map(Neo4jUtils::toMap).toList());
            }
            if (includeSource) {
                // create a copyOf metadata, not to update existing graphDoc,
                // subsequent tests could potentially fail
                final Map<String, Object> metadata =
                        new HashMap<>(Map.copyOf(source.metadata().toMap()));
                if (!metadata.containsKey(idProperty)) {
                    metadata.put(idProperty, generateMD5(source.text()));
                }
                final Map<String, Object> document = Map.of("metadata", metadata, "text", source.text());
                nodeParams.put("document", document);
            }

            insertNodes(includeSource, graphDoc, nodeParams);

            // Import relationships
            List<Map<String, String>> relData = graphDoc.relationships().stream()
                    .map(rel -> Map.of(
                            "source", rel.sourceNode().id(),
                            "source_label", rel.sourceNode().type(),
                            "target", rel.targetNode().id(),
                            "target_label", rel.targetNode().type(),
                            "type", rel.type().replace(" ", "_").toUpperCase()))
                    .toList();
            String relImportQuery = getRelImportQuery();
            graph.executeWrite(relImportQuery, Map.of("data", relData));
        }
    }

    private void insertNodes(boolean includeSource, GraphDocument graphDoc, Map<String, Object> nodeParams) {
        if (embeddingStore == null) {
            String nodeImportQuery = getNodeImportQuery(includeSource);
            graph.executeWrite(nodeImportQuery, nodeParams);
            return;
        }

        // we save the ids, otherwise it create UUID properties and the merge with import relationships doesn't work
        List<String> ids = new ArrayList<>();
        List<TextSegment> segments = new ArrayList<>();
        for (GraphNode node : graphDoc.nodes()) {
            final Map<String, String> properties = new HashMap<>(node.properties());
            properties.put("type", node.type());
            final String id = node.id();
            final TextSegment segment = TextSegment.from(id, Metadata.from(properties));
            ids.add(id);
            segments.add(segment);
        }

        final List<Embedding> embeddings = embeddingModel.embedAll(segments).content();

        if (!includeSource) {
            this.embeddingStore.addAll(ids, embeddings, segments);
            return;
        }

        // this query links the entities to this document only: restore the one of the store afterwards
        final String storeQuery = embeddingStore.getEntityCreationQuery();
        final Map<String, Object> storeParams = embeddingStore.getAdditionalParams();
        final Node entity = entity();
        embeddingStore.setEntityCreationQuery(writeRowTemplate(mergeEntities(entity, true), entity));
        embeddingStore.setAdditionalParams(nodeParams);
        try {
            this.embeddingStore.addAll(ids, embeddings, segments);
        } finally {
            embeddingStore.setEntityCreationQuery(storeQuery);
            embeddingStore.setAdditionalParams(storeParams);
        }
    }

    private String getNodeImportQuery(boolean includeSource) {
        final Node entity = entity();
        return Renderer.getDefaultRenderer()
                .render(mergeEntities(entity, includeSource)
                        .with(entity.getRequiredSymbolicName(), ROW)
                        .set(setLabel(entity, allLabels(property(ROW, "type"))))
                        .returning(count(asterisk()).as("total"))
                        .build());
    }

    private Node entity() {
        return node(label).named("source").withProperties(idProperty, property(ROW, rowIdKey));
    }

    /**
     * Merges an entity per row and, if {@code includeSource}, links it to the document it comes from.
     */
    private OngoingUpdate mergeEntities(Node entity, boolean includeSource) {
        final Expression rows = parameter("rows");
        if (!includeSource) {
            return unwind(rows).as(ROW).merge(entity);
        }

        final Expression document = parameter("document");
        final Node documentNode =
                node("Document").named("d").withProperties(idProperty, property(document, "metadata", idProperty));
        return merge(documentNode)
                .set(documentNode.property(textProperty), property(document, "text"))
                .mutate(documentNode, property(document, "metadata"))
                .with(documentNode)
                .unwind(rows)
                .as(ROW)
                .merge(entity)
                .merge(documentNode.relationshipTo(entity, relType));
    }

    private String getRelImportQuery() {

        return String.format("""
                        UNWIND $data AS row
                        MERGE (source:%1$s {%2$s: row.source})
                        MERGE (target:%1$s {%2$s: row.target})
                        WITH source, target, row
                        MERGE (source)-[rel:$(toString(row.type) + '')]->(target)
                        RETURN distinct 'done'
                        """, sanitizedLabel, sanitizedIdProperty);
    }

    public static class Builder {

        private String label;
        private String idProperty;
        private String textProperty;
        private String relType;
        private String constraintName;
        private Neo4jGraph graph;
        private Neo4jEmbeddingStore embeddingStore;
        private EmbeddingModel embeddingModel;

        /**
         * @param graph the {@link Neo4jGraph} (required)
         */
        public Builder graph(Neo4jGraph graph) {
            this.graph = graph;
            return this;
        }

        /**
         * @param idProperty the entity id, to be used with {@link #addGraphDocuments(List, boolean)}
         *                   (default: the id property of the {@code embeddingStore}, or "id" without it)
         */
        public Builder idProperty(String idProperty) {
            this.idProperty = idProperty;
            return this;
        }

        /**
         * @param textProperty the document text, to be used with {@link #addGraphDocuments(List, boolean)}
         *                     if the second parameter is true
         */
        public Builder textProperty(String textProperty) {
            this.textProperty = textProperty;
            return this;
        }

        /**
         * @param label the entity label, to be used with {@link #addGraphDocuments(List, boolean)}
         *              (default: "__Entity__")
         */
        public Builder label(String label) {
            this.label = label;
            return this;
        }

        /**
         * @param relType the entity relationship types, to be used with {@link #addGraphDocuments(List, boolean)}
         *                (default "HAS_ENTITY")
         */
        public Builder relType(String relType) {
            this.relType = relType;
            return this;
        }

        /**
         * @param constraintName the constraint name (default: "knowledge_cons")
         */
        public Builder constraintName(String constraintName) {
            this.constraintName = constraintName;
            return this;
        }

        /**
         * Sets the optional embedding store used to store texts as vectors via
         * {@link Neo4jEmbeddingStore#add(dev.langchain4j.data.embedding.Embedding)}.
         *
         * @param embeddingStore the {@link Neo4jEmbeddingStore} instance to store vector embeddings (optional)
         */
        public Builder embeddingStore(Neo4jEmbeddingStore embeddingStore) {
            this.embeddingStore = embeddingStore;
            return this;
        }

        /**
         * Sets the embedding model to be used for embedding text, if {@code embeddingStore} is provided.
         *
         * @param embeddingModel the {@link EmbeddingModel} used to generate embeddings
         */
        public Builder embeddingModel(EmbeddingModel embeddingModel) {
            this.embeddingModel = embeddingModel;
            return this;
        }

        public KnowledgeGraphWriter build() {
            return new KnowledgeGraphWriter(
                    graph, idProperty, label, textProperty, relType, constraintName, embeddingStore, embeddingModel);
        }
    }
}
