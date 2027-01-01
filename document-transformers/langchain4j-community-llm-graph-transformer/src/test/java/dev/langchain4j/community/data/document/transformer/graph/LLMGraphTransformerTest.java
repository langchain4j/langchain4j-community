package dev.langchain4j.community.data.document.transformer.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.community.data.document.graph.GraphDocument;
import dev.langchain4j.community.data.document.graph.GraphEdge;
import dev.langchain4j.community.data.document.graph.GraphNode;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LLMGraphTransformerTest {

    private static final String EXAMPLES = """
            [{"head": "Adam", "head_type": "Person", "relation": "WORKS_FOR", "tail": "Microsoft", "tail_type": "Company"}]
            """;

    private static final String TEXT = "Hajime Isayama wrote Attack On Titan. Levi acted in Attack On Titan";
    private static final Document DOCUMENT = Document.from(TEXT, Metadata.from("key", "value"));

    // recorded from Qwen3-30B-A3B-Instruct-2507, with Person and Acted_in as the only allowed types
    private static final String ANSWER = """
            [
               {
                  "head": "Hajime Isayama",
                  "head_type": "Person",
                  "relation": "WROTE",
                  "tail": "Attack On Titan",
                  "tail_type": "Work"
               },
               {
                  "head": "Levi",
                  "head_type": "Person",
                  "relation": "Acted_in",
                  "tail": "Attack On Titan",
                  "tail_type": "Work"
               }
            ]
            """;

    private static final GraphNode HAJIME = GraphNode.from("Hajime Isayama", "Person");
    private static final GraphNode LEVI = GraphNode.from("Levi", "Person");
    private static final GraphNode ATTACK_ON_TITAN = GraphNode.from("Attack On Titan", "Work");
    private static final GraphEdge WROTE = GraphEdge.from(HAJIME, ATTACK_ON_TITAN, "WROTE");
    private static final GraphEdge ACTED_IN = GraphEdge.from(LEVI, ATTACK_ON_TITAN, "Acted_in");

    @Test
    void should_require_a_model() {
        assertThatThrownBy(
                        () -> LLMGraphTransformer.builder().examples(EXAMPLES).build())
                .hasMessageContaining("chatModel cannot be null");
    }

    @Test
    void should_require_examples() {
        assertThatThrownBy(() -> LLMGraphTransformer.builder()
                        .model(new FixedChatModel(ANSWER))
                        .build())
                .hasMessageContaining("examples cannot be null");
    }

    @Test
    void should_build_a_graph_from_the_answer() {
        GraphDocument graph = transformer(new FixedChatModel(ANSWER)).build().transform(DOCUMENT);

        assertThat(graph)
                .isEqualTo(
                        GraphDocument.from(Set.of(HAJIME, LEVI, ATTACK_ON_TITAN), Set.of(WROTE, ACTED_IN), DOCUMENT));
    }

    @Test
    void should_read_an_answer_wrapped_in_backticks() {
        for (String backticks : List.of("```", "```json", "```JSON")) {
            String answer = "Here is the graph:\n" + backticks + "\n" + ANSWER + "```";

            GraphDocument graph =
                    transformer(new FixedChatModel(answer)).build().transform(DOCUMENT);

            assertThat(graph.relationships()).as(backticks).containsExactlyInAnyOrder(WROTE, ACTED_IN);
        }
    }

    @Test
    void should_skip_incomplete_relations_and_use_a_default_node_type() {
        String answer = """
                [
                   {"head": "Levi", "relation": "Acted_in", "tail": "Attack On Titan"},
                   {"head": "Levi", "relation": "Acted_in"},
                   {"head": "Levi", "tail": "Attack On Titan"},
                   {"relation": "Acted_in", "tail": "Attack On Titan"}
                ]
                """;

        GraphDocument graph = transformer(new FixedChatModel(answer)).build().transform(DOCUMENT);

        GraphNode levi = GraphNode.from("Levi", "Node");
        GraphNode attackOnTitan = GraphNode.from("Attack On Titan", "Node");
        assertThat(graph)
                .isEqualTo(GraphDocument.from(
                        Set.of(levi, attackOnTitan),
                        Set.of(GraphEdge.from(levi, attackOnTitan, "Acted_in")),
                        DOCUMENT));
    }

    @Test
    void should_leave_out_documents_without_relations() {
        for (String answer : List.of("null", "[]", "[{\"head\": \"Levi\"}]")) {
            LLMGraphTransformer transformer =
                    transformer(new FixedChatModel(answer)).build();

            assertThat(transformer.transformAll(List.of(DOCUMENT))).as(answer).isEmpty();
        }
    }

    @Test
    void should_ask_for_the_allowed_types() {
        FixedChatModel model = new FixedChatModel(ANSWER);

        transformer(model)
                .allowedNodes(List.of("Person", "Work"))
                .allowedRelationships(List.of("Writes", "Acted_in"))
                .build()
                .transform(DOCUMENT);

        assertThat(model.systemText())
                .contains("The 'head_type' and 'tail_type' must be one of: [Person, Work]")
                .contains("The 'relation' must be one of: [Writes, Acted_in]");
        assertThat(model.userText())
                .contains("# ENTITY TYPES:\n[Person, Work]")
                .contains("# RELATION TYPES:\n[Writes, Acted_in]")
                .contains(EXAMPLES)
                .contains("Text: " + TEXT);
    }

    @Test
    void should_drop_relations_which_are_not_allowed() {
        // the case is ignored, and the type is kept as returned by the model
        for (String allowed : List.of("Acted_in", "ACTED_IN")) {
            GraphDocument graph = transformer(new FixedChatModel(ANSWER))
                    .allowedRelationships(List.of(allowed))
                    .build()
                    .transform(DOCUMENT);

            assertThat(graph)
                    .as(allowed)
                    .isEqualTo(GraphDocument.from(Set.of(LEVI, ATTACK_ON_TITAN), Set.of(ACTED_IN), DOCUMENT));
        }
    }

    @Test
    void should_leave_out_documents_without_allowed_relations() {
        LLMGraphTransformer transformer = transformer(new FixedChatModel(ANSWER))
                .allowedRelationships(List.of("Works_for"))
                .build();

        assertThat(transformer.transformAll(List.of(DOCUMENT))).isEmpty();
    }

    @Test
    void should_not_mention_types_when_all_are_allowed() {
        FixedChatModel model = new FixedChatModel(ANSWER);

        transformer(model).build().transform(DOCUMENT);

        assertThat(model.systemText()).doesNotContain("must be one of");
        assertThat(model.userText()).doesNotContain("TYPES:");
    }

    @Test
    void should_send_a_custom_prompt_as_is() {
        FixedChatModel model = new FixedChatModel(ANSWER);
        List<ChatMessage> prompt = List.of(UserMessage.from("a custom prompt"));

        transformer(model).prompt(prompt).build().transform(DOCUMENT);

        assertThat(model.messages).isEqualTo(prompt);
    }

    private static LLMGraphTransformer.Builder transformer(ChatModel model) {
        return LLMGraphTransformer.builder().model(model).examples(EXAMPLES);
    }

    /**
     * Always returns the same answer, and keeps the messages it was asked with.
     */
    private static class FixedChatModel implements ChatModel {

        private final String answer;
        private List<ChatMessage> messages;

        FixedChatModel(String answer) {
            this.answer = answer;
        }

        @Override
        public ChatResponse doChat(ChatRequest request) {
            messages = request.messages();
            return ChatResponse.builder().aiMessage(AiMessage.from(answer)).build();
        }

        String systemText() {
            return ((SystemMessage) messages.get(0)).text();
        }

        String userText() {
            return ((UserMessage) messages.get(1)).singleText();
        }
    }
}
