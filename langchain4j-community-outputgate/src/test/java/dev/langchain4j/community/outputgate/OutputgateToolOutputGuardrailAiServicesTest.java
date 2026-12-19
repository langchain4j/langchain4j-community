package dev.langchain4j.community.outputgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.guardrail.ToolOutputGuardrailException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutputgateToolOutputGuardrailAiServicesTest {

    @Test
    void should_send_a_passing_tool_result_to_the_model_unchanged() {
        ScriptedChatModel model = new ScriptedChatModel(callSurveyTool(), AiMessage.from("70 of 120 said yes."));
        Assistant assistant = assistant(
                model, new SurveyTools(Contracts.VALID), new OutputgateToolOutputGuardrail(Contracts.survey()));

        assertThat(assistant.chat("How did the survey go?")).isEqualTo("70 of 120 said yes.");

        ToolExecutionResultMessage toolResult = lastToolResult(model.requests.get(1));
        assertThat(toolResult.text()).isEqualTo(Contracts.VALID);
        assertThat(toolResult.isError()).isNotEqualTo(Boolean.TRUE);
    }

    @Test
    void should_replace_a_failing_tool_result_with_the_violations() {
        ScriptedChatModel model =
                new ScriptedChatModel(callSurveyTool(), AiMessage.from("The survey data could not be verified."));
        Assistant assistant = assistant(
                model, new SurveyTools(Contracts.WRONG_TOTAL), new OutputgateToolOutputGuardrail(Contracts.survey()));

        assertThat(assistant.chat("How did the survey go?")).isEqualTo("The survey data could not be verified.");

        ToolExecutionResultMessage toolResult = lastToolResult(model.requests.get(1));
        assertThat(toolResult.isError()).isTrue();
        assertThat(toolResult.text())
                .contains("The result of the tool getSurvey was withheld")
                .contains("total_responses: sum of options[*].count is 120 but total_responses is 130");
    }

    @Test
    void should_abort_the_invocation_when_fatal_on_violation() {
        ScriptedChatModel model = new ScriptedChatModel(callSurveyTool(), AiMessage.from("unused"));
        Assistant assistant = assistant(
                model,
                new SurveyTools(Contracts.WRONG_TOTAL),
                OutputgateToolOutputGuardrail.builder()
                        .contract("getSurvey", Contracts.survey())
                        .fatalOnViolation(true)
                        .build());

        assertThatThrownBy(() -> assistant.chat("How did the survey go?"))
                .isInstanceOf(ToolOutputGuardrailException.class)
                .hasMessageContaining("total_responses");
        assertThat(model.requests).hasSize(1);
    }

    private static Assistant assistant(ChatModel model, SurveyTools tools, OutputgateToolOutputGuardrail guardrail) {
        return AiServices.builder(Assistant.class)
                .chatModel(model)
                .tools(tools)
                .toolOutputGuardrails(guardrail)
                .build();
    }

    private static AiMessage callSurveyTool() {
        return AiMessage.from(ToolExecutionRequest.builder()
                .id("call-1")
                .name("getSurvey")
                .arguments("{}")
                .build());
    }

    private static ToolExecutionResultMessage lastToolResult(ChatRequest request) {
        List<ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i) instanceof ToolExecutionResultMessage result) {
                return result;
            }
        }
        throw new IllegalStateException("no tool result");
    }

    interface Assistant {

        String chat(String message);
    }

    static class SurveyTools {

        private final String result;

        SurveyTools(String result) {
            this.result = result;
        }

        @Tool("Returns the latest survey summary as JSON")
        String getSurvey() {
            return result;
        }
    }

    static class ScriptedChatModel implements ChatModel {

        private final Deque<AiMessage> replies;
        final List<ChatRequest> requests = new ArrayList<>();

        ScriptedChatModel(AiMessage... replies) {
            this.replies = new ArrayDeque<>(List.of(replies));
        }

        @Override
        public ChatResponse doChat(ChatRequest chatRequest) {
            requests.add(chatRequest);
            return ChatResponse.builder().aiMessage(replies.removeFirst()).build();
        }
    }
}
