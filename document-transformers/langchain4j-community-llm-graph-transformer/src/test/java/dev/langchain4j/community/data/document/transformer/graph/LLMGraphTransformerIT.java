package dev.langchain4j.community.data.document.transformer.graph;

import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.model.openai.OpenAiChatModelName.GPT_4_O_MINI;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.community.data.document.graph.GraphDocument;
import dev.langchain4j.community.data.document.graph.GraphEdge;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Checks that the transformer works with a real model, without relying on the exact answer, which depends on the model.
 * Everything else is covered by {@link LLMGraphTransformerTest}.
 */
@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
class LLMGraphTransformerIT {

    private static final Document DOCUMENT = Document.from("Keanu Reeves acted in Matrix");

    private static final String EXAMPLES_PROMPT = """
                    [
                       {
                          "tail":"Microsoft",
                          "head":"Adam",
                          "head_type":"Person",
                          "text":"Adam is a software engineer in Microsoft since 2009, and last year he got an award as the Best Talent",
                          "relation":"WORKS_FOR",
                          "tail_type":"Company"
                       },
                       {
                          "tail":"Best Talent",
                          "head":"Adam",
                          "head_type":"Person",
                          "text":"Adam is a software engineer in Microsoft since 2009, and last year he got an award as the Best Talent",
                          "relation":"HAS_AWARD",
                          "tail_type":"Award"
                       },
                       {
                          "tail":"Microsoft",
                          "head":"Microsoft Word",
                          "head_type":"Product",
                          "text":"Microsoft is a tech company that provide several products such as Microsoft Word",
                          "relation":"PRODUCED_BY",
                          "tail_type":"Company"
                       },
                       {
                          "tail":"lightweight app",
                          "head":"Microsoft Word",
                          "head_type":"Product",
                          "text":"Microsoft Word is a lightweight app that accessible offline",
                          "relation":"HAS_CHARACTERISTIC",
                          "tail_type":"Characteristic"
                       },
                       {
                          "tail":"accessible offline",
                          "head":"Microsoft Word",
                          "head_type":"Product",
                          "text":"Microsoft Word is a lightweight app that accessible offline",
                          "relation":"HAS_CHARACTERISTIC",
                          "tail_type":"Characteristic"
                       }
                    ]
                    """;

    private static ChatModel model;

    @BeforeAll
    static void beforeAll() {
        model = OpenAiChatModel.builder()
                .baseUrl(System.getenv("OPENAI_BASE_URL"))
                .apiKey(System.getenv("OPENAI_API_KEY"))
                .organizationId(System.getenv("OPENAI_ORGANIZATION_ID"))
                .modelName(getOrDefault(System.getenv("OPENAI_MODEL"), GPT_4_O_MINI.toString()))
                .logRequests(true)
                .logResponses(true)
                .build();
    }

    @Test
    void should_extract_a_relation() {
        LLMGraphTransformer transformer = LLMGraphTransformer.builder()
                .model(model)
                .examples(EXAMPLES_PROMPT)
                .build();

        List<GraphDocument> graphs = transformer.transformAll(List.of(DOCUMENT));

        assertThat(graphs)
                .flatExtracting(GraphDocument::relationships)
                .anySatisfy(LLMGraphTransformerIT::isFromKeanuToMatrix);
    }

    @Test
    void should_extract_a_relation_with_allowed_types() {
        LLMGraphTransformer transformer = LLMGraphTransformer.builder()
                .model(model)
                .examples(EXAMPLES_PROMPT)
                .allowedNodes(List.of("Person", "Movie"))
                .allowedRelationships(List.of("Acted_in"))
                .build();

        List<GraphDocument> graphs = transformer.transformAll(List.of(DOCUMENT));

        assertThat(graphs).flatExtracting(GraphDocument::relationships).anySatisfy(relationship -> {
            isFromKeanuToMatrix(relationship);
            assertThat(relationship.type()).isEqualToIgnoringCase("Acted_in");
        });
    }

    private static void isFromKeanuToMatrix(GraphEdge relationship) {
        assertThat(relationship.sourceNode().id()).containsIgnoringCase("Keanu");
        assertThat(relationship.targetNode().id()).containsIgnoringCase("Matrix");
    }
}
