package dev.langchain4j.community.store.embedding.neo4j;

import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingStoreIngestor.DEFAULT_PARENT_ID_KEY;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.EMBEDDINGS_ROW_KEY;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.PROPS;
import static org.neo4j.cypherdsl.core.Cypher.asterisk;
import static org.neo4j.cypherdsl.core.Cypher.count;
import static org.neo4j.cypherdsl.core.Cypher.name;
import static org.neo4j.cypherdsl.core.Cypher.node;
import static org.neo4j.cypherdsl.core.Cypher.parameter;
import static org.neo4j.cypherdsl.core.Cypher.property;
import static org.neo4j.cypherdsl.core.Cypher.unwind;

import dev.langchain4j.Internal;
import org.neo4j.cypherdsl.core.Node;
import org.neo4j.cypherdsl.core.StatementBuilder.OngoingUpdate;
import org.neo4j.cypherdsl.core.SymbolicName;
import org.neo4j.cypherdsl.core.renderer.Renderer;

/**
 * Builds the default Cypher statements that persist the {@code $rows} produced by
 * {@link Neo4jEmbeddingUtils#toRecord}, one entity per row.
 * <p>
 * Labels and property names are passed unescaped: Cypher-DSL quotes them when rendering.
 */
@Internal
class EntityCreationQueries {

    private static final SymbolicName ROW = name("row");
    private static final String ENTITY = "u";

    private EntityCreationQueries() throws InstantiationException {
        throw new InstantiationException("Cannot instantiate utility class.");
    }

    /**
     * Creates the entity, or updates the one that already has the same id.
     */
    static String mergeEntity(String label, String idProperty) {
        Node entity = entity(label, idProperty);
        return writeRow(unwind(parameter("rows")).as(ROW).merge(entity), entity);
    }

    /**
     * Creates the entity and links it to the existing parent whose {@code parentId} is {@code $parentId}.
     * <p>
     * The result is meant for {@link Neo4jEmbeddingStore.Builder#entityCreationQuery(String)}, which expects a
     * {@link String#format} template: any {@code %} is escaped.
     */
    static String createChildEntity(String parentLabel, String relationshipType, String label, String idProperty) {
        Node parent =
                node(parentLabel).named("p").withProperties(DEFAULT_PARENT_ID_KEY, parameter(DEFAULT_PARENT_ID_KEY));
        Node entity = entity(label, idProperty);
        return writeRow(
                        unwind(parameter("rows"))
                                .as(ROW)
                                .match(parent)
                                .create(parent.relationshipTo(entity, relationshipType)),
                        entity)
                .replace("%", "%%");
    }

    private static Node entity(String label, String idProperty) {
        return node(label).named(ENTITY).withProperties(idProperty, property(ROW, idProperty));
    }

    /**
     * The only place where the default statements write the properties and the embedding of an entity.
     */
    private static String writeRow(OngoingUpdate update, Node entity) {
        return Renderer.getDefaultRenderer()
                .render(update.mutate(entity, property(ROW, PROPS))
                        .with(ROW, entity.getRequiredSymbolicName())
                        .call("db.create.setNodeVectorProperty")
                        .withArgs(
                                entity.getRequiredSymbolicName(),
                                parameter("embeddingProperty"),
                                property(ROW, EMBEDDINGS_ROW_KEY))
                        .withoutResults()
                        .returning(count(asterisk()))
                        .build());
    }
}
