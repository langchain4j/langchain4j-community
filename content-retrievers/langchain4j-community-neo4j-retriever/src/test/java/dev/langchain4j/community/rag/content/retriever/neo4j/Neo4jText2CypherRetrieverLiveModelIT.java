package dev.langchain4j.community.rag.content.retriever.neo4j;

import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.model.openai.OpenAiChatModelName.GPT_4_O_MINI;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Query;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.neo4j.driver.Session;

@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
class Neo4jText2CypherRetrieverLiveModelIT extends Neo4jText2CypherRetrieverBaseTest {

    private static final ChatModel OPEN_AI_CHAT_MODEL = OpenAiChatModel.builder()
            .baseUrl(System.getenv("OPENAI_BASE_URL"))
            .apiKey(System.getenv("OPENAI_API_KEY"))
            .organizationId(System.getenv("OPENAI_ORGANIZATION_ID"))
            .modelName(getOrDefault(System.getenv("OPENAI_MODEL"), GPT_4_O_MINI.toString()))
            .logRequests(true)
            .logResponses(true)
            .build();

    @Test
    void shouldRetrieveContentWhenQueryIsValidAndOpenAiChatModelIsUsed() {

        // With
        Neo4jText2CypherRetriever neo4jContentRetriever = Neo4jText2CypherRetriever.builder()
                .graph(graph)
                .chatModel(OPEN_AI_CHAT_MODEL)
                .build();

        // Given
        Query query = new Query("Who is the author of the book 'Dune'?");

        // When
        List<Content> contents = neo4jContentRetriever.retrieve(query);

        // Then
        assertThat(contents).hasSize(1);
    }

    @Test
    void shouldRetrieveContentWhenQueryIsValidAndOpenAiChatModelIsUsedWithExamples() throws Exception {
        loadStreamerDataset();
        // the schema was read before loading the dataset
        graph.refreshSchema();

        // With
        List<String> examples = List.of("""
            # Which streamer has the most followers?
            MATCH (s:Stream)
            RETURN s.name AS streamer
            ORDER BY s.followers DESC LIMIT 1
            """, """
            # How many streamers are from Norway?
            MATCH (s:Stream)-[:HAS_LANGUAGE]->(:Language {name: 'Norwegian'})
            RETURN count(s) AS streamers
            Note: Do not include any explanations or apologies in your responses.
            Do not respond to any questions that might ask anything else than for you to construct a Cypher statement.
            Do not include any text except the generated Cypher statement.
            """);
        final String textQuery = "Which streamer from Italy has the most followers?";
        Query query = new Query(textQuery);

        // When
        Neo4jText2CypherRetriever neo4jContentRetriever = Neo4jText2CypherRetriever.builder()
                .graph(graph)
                .chatModel(OPEN_AI_CHAT_MODEL)
                .examples(examples)
                .build();

        List<Content> contents = neo4jContentRetriever.retrieve(query);

        // Then
        final String name = driver.session()
                .run(
                        "MATCH (s:Stream)-[:HAS_LANGUAGE]->(l:Language {name: 'Italian'}) RETURN s.name ORDER BY s.followers DESC LIMIT 1")
                .single()
                .values()
                .get(0)
                .toString();
        // there is a content per column, and the model may return others, e.g. the followers
        assertThat(contents).extracting(content -> content.textSegment().text()).contains(name);
    }

    private void loadStreamerDataset() throws Exception {
        URI resource = getClass()
                .getClassLoader()
                .getResource("streamer_dataset.cypher")
                .toURI();
        String dataset = Files.readString(Path.of(resource));

        try (Session session = driver.session()) {
            session.executeWriteWithoutResult(tx -> {
                for (String statement : dataset.split(";")) {
                    if (!statement.isBlank()) {
                        tx.run(statement).consume();
                    }
                }
            });
        }
    }

    @Test
    void shouldReturnANaturalLanguageResponse() {
        // With
        Neo4jText2CypherRetriever neo4jContentRetriever = Neo4jText2CypherRetriever.builder()
                .graph(graph)
                .chatModel(OPEN_AI_CHAT_MODEL)
                .build();

        // Given
        Query query = new Query("Who is the author of the book 'Dune'?");

        // When
        String response = neo4jContentRetriever.fromLLM(query);

        // Then
        assertThat(response).containsIgnoringCase("author");
        assertThat(response).containsIgnoringCase("Frank Herbert");
    }
}
