package dev.langchain4j.community.store.embedding.neo4j;

import static dev.langchain4j.community.store.embedding.neo4j.EntityCreationQueries.createChildEntity;
import static dev.langchain4j.community.store.embedding.neo4j.EntityCreationQueries.mergeEntity;
import static dev.langchain4j.community.store.embedding.neo4j.EntityCreationQueries.mergeEntityWithNativeVector;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;

class EntityCreationQueriesTest {

    private static final String WRITE_ROW = " SET u += row.props WITH row, u"
            + " CALL db.create.setNodeVectorProperty(u, $embeddingProperty, row.embeddingRow) RETURN count(*)";

    // never connects: the driver opens connections lazily, and the stores below do not initialize the schema
    private static final Driver DRIVER = GraphDatabase.driver("bolt://localhost:1");

    @AfterAll
    static void afterAll() {
        DRIVER.close();
    }

    @Test
    void should_merge_entity_by_id() {
        assertThat(mergeEntity("Document", "id"))
                .isEqualTo("UNWIND $rows AS row MERGE (u:`Document` {id: row.id})" + WRITE_ROW);
    }

    @Test
    void should_store_the_embedding_as_a_native_vector() {
        assertThat(mergeEntityWithNativeVector("Document", "id", "my embedding"))
                .isEqualTo("CYPHER 25 UNWIND $rows AS row MERGE (u:`Document` {id: row.id}) SET u += row.props"
                        + " SET u.`my embedding` = vector(row.embeddingRow, size(row.embeddingRow), FLOAT32)"
                        + " RETURN count(*)");
    }

    @Test
    void should_store_native_vectors_only_with_a_strategy_which_uses_cypher_25() {
        Neo4jEmbeddingStore store = Neo4jEmbeddingStore.builder()
                .driver(DRIVER)
                .dimension(3)
                .label("Document")
                .initializeSchema(false)
                .searchStrategy(new MatchSearchClauseStrategy())
                .build();

        assertThat(store.entityCreationStatement())
                .isEqualTo(mergeEntityWithNativeVector("Document", "id", "embedding"));
        assertThat(store("Document", null).entityCreationStatement()).isEqualTo(mergeEntity("Document", "id"));
    }

    @Test
    void should_create_entity_linked_to_its_parent() {
        assertThat(createChildEntity("ParentChunk", "HAS_CHILD", "Child", "id", "myParentId"))
                .isEqualTo("UNWIND $rows AS row MATCH (p:`ParentChunk` {myParentId: $myParentId})"
                        + " CREATE (p)-[:`HAS_CHILD`]->(u:`Child` {id: row.id})" + WRITE_ROW);
    }

    @Test
    void should_create_child_entity_as_a_template_which_formats_to_the_same_names() {
        Neo4jEmbeddingStore store = store("100%s", createChildEntity("50%d", "HAS_CHILD", "100%s", "id", "parentId"));

        assertThat(store.entityCreationStatement())
                .startsWith("UNWIND $rows AS row MATCH (p:`50%d` {parentId: $parentId})"
                        + " CREATE (p)-[:`HAS_CHILD`]->(u:`100%s` {id: row.id})");
    }

    @Test
    void should_quote_label_and_id_property() {
        assertThat(mergeEntity("Label ` to \\ sanitize", "id ` property"))
                .isEqualTo("UNWIND $rows AS row"
                        + " MERGE (u:`Label `` to \\ sanitize` {`id `` property`: row.`id `` property`})" + WRITE_ROW);
    }

    @Test
    void should_quote_unicode_escaped_backticks() {
        assertThat(mergeEntity("Foo\\u0060) DETACH DELETE u //", "id"))
                .startsWith("UNWIND $rows AS row MERGE (u:`Foo``) DETACH DELETE u //` {id: row.id})");
    }

    @Test
    void should_build_the_statement_when_no_custom_query_is_set() {
        Neo4jEmbeddingStore store = store("100%s", null);

        assertThat(store.entityCreationStatement()).isEqualTo(mergeEntity("100%s", "id"));
    }

    @Test
    void should_format_custom_query_template() {
        Neo4jEmbeddingStore store = store("My Label", "CREATE (:%1$s {%2$s: 1, a: '%3$s', b: '%4$s'})");

        assertThat(store.entityCreationStatement())
                .isEqualTo("CREATE (:`My Label` {id: 1, a: 'props', b: 'embeddingRow'})");
    }

    @Test
    void should_format_custom_query_template_set_after_creation() {
        Neo4jEmbeddingStore store = store("Document", null);
        store.setEntityCreationQuery("CREATE (:%1$s)");

        assertThat(store.entityCreationStatement()).isEqualTo("CREATE (:Document)");

        store.setEntityCreationQuery(null);

        assertThat(store.entityCreationStatement()).isEqualTo(mergeEntity("Document", "id"));
    }

    private static Neo4jEmbeddingStore store(String label, String entityCreationQuery) {
        return Neo4jEmbeddingStore.builder()
                .driver(DRIVER)
                .dimension(3)
                .label(label)
                .initializeSchema(false)
                .entityCreationQuery(entityCreationQuery)
                .build();
    }
}
