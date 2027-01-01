package dev.langchain4j.community.store.embedding.neo4j;

import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.EMBEDDINGS_ROW_KEY;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jEmbeddingUtils.PROPS;
import static dev.langchain4j.community.store.embedding.neo4j.Neo4jUtils.functionDef;
import static org.neo4j.cypherdsl.core.Cypher.asterisk;
import static org.neo4j.cypherdsl.core.Cypher.count;
import static org.neo4j.cypherdsl.core.Cypher.name;
import static org.neo4j.cypherdsl.core.Cypher.node;
import static org.neo4j.cypherdsl.core.Cypher.parameter;
import static org.neo4j.cypherdsl.core.Cypher.property;
import static org.neo4j.cypherdsl.core.Cypher.raw;
import static org.neo4j.cypherdsl.core.Cypher.size;
import static org.neo4j.cypherdsl.core.Cypher.unwind;

import dev.langchain4j.Internal;
import org.neo4j.cypherdsl.core.Expression;
import org.neo4j.cypherdsl.core.FunctionInvocation;
import org.neo4j.cypherdsl.core.Node;
import org.neo4j.cypherdsl.core.Property;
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
public class EntityCreationQueries {

    /** The variable of the current row, to be in scope when calling {@link #writeRowTemplate}. */
    public static final SymbolicName ROW = name("row");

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
     * Same as {@link #mergeEntity}, but stores the embedding as a native vector, which needs Cypher 25.
     */
    static String mergeEntityWithNativeVector(String label, String idProperty, String embeddingProperty) {
        Node entity = entity(label, idProperty);
        Property embedding = property(ROW, EMBEDDINGS_ROW_KEY);
        Expression vector =
                FunctionInvocation.create(functionDef("vector"), embedding, size(embedding), raw("FLOAT32"));
        return "CYPHER 25 "
                + Renderer.getDefaultRenderer()
                        .render(unwind(parameter("rows"))
                                .as(ROW)
                                .merge(entity)
                                .mutate(entity, property(ROW, PROPS))
                                .set(entity.property(embeddingProperty).to(vector))
                                .returning(count(asterisk()))
                                .build());
    }

    /**
     * Creates the entity and links it to the existing parent, found by {@code parentIdKey}: the name of both
     * the property of the parent and the query parameter with its value.
     *
     * @return a template, see {@link #writeRowTemplate}
     */
    static String createChildEntity(
            String parentLabel, String relationshipType, String label, String idProperty, String parentIdKey) {
        Node parent = node(parentLabel).named("p").withProperties(parentIdKey, parameter(parentIdKey));
        Node entity = entity(label, idProperty);
        return writeRowTemplate(
                unwind(parameter("rows")).as(ROW).match(parent).create(parent.relationshipTo(entity, relationshipType)),
                entity);
    }

    /**
     * Completes a statement which creates or merges the entity of each {@link #ROW}, by writing the properties and
     * the embedding of that entity.
     *
     * @return a template for {@link Neo4jEmbeddingStore#setEntityCreationQuery(String)}, which goes through
     *         {@link String#format}: any {@code %} is escaped
     */
    public static String writeRowTemplate(OngoingUpdate update, Node entity) {
        return writeRow(update, entity).replace("%", "%%");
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
