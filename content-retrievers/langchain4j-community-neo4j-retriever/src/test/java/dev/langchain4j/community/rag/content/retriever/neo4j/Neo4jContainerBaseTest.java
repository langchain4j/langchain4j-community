package dev.langchain4j.community.rag.content.retriever.neo4j;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.DockerImageName;

public class Neo4jContainerBaseTest {

    // set by each failsafe execution in the pom.xml; without Maven, the tests run on the current Neo4j
    protected static final String NEO4J_IMAGE = System.getProperty("neo4j.image", "neo4j:enterprise");
    protected static final String RELATE_IDENTITY = System.getProperty("relate.identity", "Neo4j/current");

    protected static Driver driver;

    @Container
    protected static final Neo4jContainer<?> neo4jContainer = new Neo4jContainer<>(
                    DockerImageName.parse(NEO4J_IMAGE).asCompatibleSubstituteFor("neo4j"))
            .withEnv("NEO4J_ACCEPT_LICENSE_AGREEMENT", "yes")
            // Neo4j ignores the variables of Relate, and Relate those of Neo4j
            .withEnv("RELATE_AUTH", "none")
            .withEnv("RELATE_IDENTITY", RELATE_IDENTITY)
            .withoutAuthentication()
            .withPlugins("apoc");

    @BeforeAll
    static void beforeAll() {
        neo4jContainer.start();
        driver = GraphDatabase.driver(neo4jContainer.getBoltUrl(), AuthTokens.none());
    }

    @AfterAll
    static void afterAll() {
        driver.close();
        neo4jContainer.stop();
    }

    @AfterEach
    void afterEach() {
        try (Session session = driver.session()) {
            session.run("MATCH (n) DETACH DELETE n");
        }
    }
}
