package dev.langchain4j.community.model.qianfan;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.community.model.qianfan.client.chat.ChatCompletionResponse;
import dev.langchain4j.community.model.qianfan.client.chat.FunctionCall;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialToolCall;
import org.junit.jupiter.api.Test;

class QianfanStreamingResponseBuilderTest {

    @Test
    void should_stream_partial_tool_call_arguments_in_fragments() {
        QianfanStreamingResponseBuilder builder = new QianfanStreamingResponseBuilder("ERNIE-Bot 4.0", null);
        PartialToolCall first = builder.append(chunk("calculator", "{\"first\": 2,"));
        PartialToolCall second = builder.append(chunk(null, " \"second\": 2}"));
        assertThat(first).isNotNull();
        assertThat(first.index()).isEqualTo(0);
        assertThat(first.name()).isEqualTo("calculator");
        assertThat(first.partialArguments()).isEqualTo("{\"first\": 2,");
        assertThat(second).isNotNull();
        assertThat(second.index()).isEqualTo(0);
        assertThat(second.name()).isEqualTo("calculator");
        assertThat(second.partialArguments()).isEqualTo(" \"second\": 2}");
        CompleteToolCall complete = builder.buildCompleteToolCall();
        assertThat(complete).isNotNull();
        assertThat(complete.index()).isEqualTo(0);
        assertThat(complete.toolExecutionRequest().name()).isEqualTo("calculator");
        assertThat(complete.toolExecutionRequest().arguments()).isEqualTo("{\"first\": 2, \"second\": 2}");
        assertThat(builder.buildCompleteToolCall()).isNull();
        ChatResponse response = builder.build();
        assertThat(response.aiMessage().toolExecutionRequests()).hasSize(1);
        assertThat(response.aiMessage().toolExecutionRequests().get(0).name()).isEqualTo("calculator");
        assertThat(response.aiMessage().toolExecutionRequests().get(0).arguments())
                .isEqualTo("{\"first\": 2, \"second\": 2}");
    }

    @Test
    void should_accumulate_tool_name_fragments_before_emitting_partial_tool_call() {
        QianfanStreamingResponseBuilder builder = new QianfanStreamingResponseBuilder("ERNIE-Bot 4.0", null);
        PartialToolCall first = builder.append(chunk("calc", null));
        PartialToolCall second = builder.append(chunk("ulator", "{\"first\": 2}"));
        assertThat(first).isNull();
        assertThat(second).isNotNull();
        assertThat(second.name()).isEqualTo("calculator");
        assertThat(second.partialArguments()).isEqualTo("{\"first\": 2}");
    }

    @Test
    void should_emit_single_partial_tool_call_when_function_call_arrives_in_one_chunk() {
        QianfanStreamingResponseBuilder builder = new QianfanStreamingResponseBuilder("ERNIE-Bot 4.0", null);
        PartialToolCall partial = builder.append(chunk("calculator", "{\"first\": 2, \"second\": 2}"));
        assertThat(partial).isNotNull();
        assertThat(partial.name()).isEqualTo("calculator");
        assertThat(partial.partialArguments()).isEqualTo("{\"first\": 2, \"second\": 2}");
        CompleteToolCall complete = builder.buildCompleteToolCall();
        assertThat(complete).isNotNull();
        assertThat(complete.toolExecutionRequest().arguments()).isEqualTo("{\"first\": 2, \"second\": 2}");
    }

    @Test
    void should_not_emit_partial_tool_call_for_text_only_chunks() {
        QianfanStreamingResponseBuilder builder = new QianfanStreamingResponseBuilder("ERNIE-Bot 4.0", null);
        ChatCompletionResponse textChunk = new ChatCompletionResponse();
        textChunk.setResult("Hello");
        PartialToolCall partial = builder.append(textChunk);
        assertThat(partial).isNull();
        assertThat(builder.buildCompleteToolCall()).isNull();
        assertThat(builder.build().aiMessage().text()).isEqualTo("Hello");
    }

    private static ChatCompletionResponse chunk(String name, String arguments) {
        ChatCompletionResponse response = new ChatCompletionResponse();
        response.setFunctionCall(FunctionCall.builder().name(name).arguments(arguments).build());
        return response;
    }
}
