package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.data.message.UserMessage.userMessage;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.community.model.xinference.client.utils.JsonUtil;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.PartialToolCall;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.FinishReason;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class XinferenceStreamingChatModelTest implements StreamingChatResponseHandler {

    private volatile JsonNode requestBody;
    private final List<Object> events = new ArrayList<>();
    private final CompletableFuture<ChatResponse> result = new CompletableFuture<>();

    @Test
    void should_stream_interleaved_calls_and_complete_each_once_before_the_response() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"reasoning_content":"check"}}]}
                {"choices":[{"delta":{"content":"Looking up"}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","type":"function","function":{"name":"lookup","arguments":""}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\\"n\\":"}},{"index":1,"id":"b","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":"\\"n\\":2}"}},{"index":0,"function":{"arguments":"1}"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                {"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":7,"total_tokens":10}}
                [DONE]
                """);

        assertThat(requestBody.path("stream").asBoolean()).isTrue();
        assertThat(requestBody.path("parallel_tool_calls").asBoolean()).isTrue();
        assertThat(requestBody.at("/tools/0/function/name").asText()).isEqualTo("lookup");
        var first = request("a", "{\"n\":1}");
        var second = request("b", "{\"n\":2}");
        assertThat(events)
                .containsExactly(
                        new PartialThinking("check"),
                        "Looking up",
                        partial(0, "a", "{\"n\":"),
                        partial(1, "b", "{"),
                        partial(1, "b", "\"n\":2}"),
                        partial(0, "a", "1}"),
                        new CompleteToolCall(0, first),
                        new CompleteToolCall(1, second),
                        response);
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(first, second);
        assertThat(response.aiMessage().thinking()).isEqualTo("check");
        assertThat(response.aiMessage().text()).isEqualTo("Looking up");
        assertThat(response.finishReason()).isEqualTo(FinishReason.TOOL_EXECUTION);
        assertThat(response.tokenUsage().totalTokenCount()).isEqualTo(10);
    }

    @Test
    void should_preserve_single_chunk_calls_without_indexes() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"name":"lookup","arguments":"{}"}},{"index":null,"id":"b","function":{"name":"lookup","arguments":"{}"}}]},"finish_reason":"stop"}]}
                [DONE]
                """);

        var first = request("a", "{}");
        var second = request("b", "{}");
        assertThat(events)
                .containsExactly(
                        partial(0, "a", "{}"),
                        partial(1, "b", "{}"),
                        new CompleteToolCall(0, first),
                        new CompleteToolCall(1, second),
                        response);
        assertThat(response.aiMessage().text()).isNull();
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(first, second);
        assertThat(response.finishReason()).isEqualTo(FinishReason.STOP);
    }

    @Test
    void should_track_unindexed_calls_by_id_across_singleton_deltas() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"id":"b","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"function":{"arguments":"}"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"arguments":"}"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                [DONE]
                """);

        var first = request("a", "{}");
        var second = request("b", "{}");
        assertThat(events)
                .containsExactly(
                        partial(0, "a", "{"),
                        partial(1, "b", "{"),
                        partial(1, "b", "}"),
                        partial(0, "a", "}"),
                        new CompleteToolCall(0, first),
                        new CompleteToolCall(1, second),
                        response);
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(first, second);
    }

    @Test
    void should_reject_conflicting_ids_at_one_explicit_index() {
        assertThatThrownBy(() -> chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{}"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"b","function":{"name":"lookup","arguments":"{}"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                [DONE]
                """)).isInstanceOf(ExecutionException.class);
        assertThat(events).containsExactly(partial(0, "a", "{}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"time", "lookup"})
    void should_keep_an_unindexed_new_function_separate_from_an_idless_call(String name) throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"lookup","arguments":"{}"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"id":"b","function":{"name":"%s","arguments":"{}"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                [DONE]
                """.formatted(name));

        var first = request(null, "{}");
        var second = request("b", "{}").toBuilder().name(name).build();
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(first, second);
        assertThat(events)
                .containsExactly(
                        partial(0, null, "{}"),
                        PartialToolCall.builder()
                                .index(1)
                                .id("b")
                                .name(name)
                                .partialArguments("{}")
                                .build(),
                        new CompleteToolCall(0, first),
                        new CompleteToolCall(1, second),
                        response);
    }

    @Test
    void should_ignore_padding_after_a_complete_object_but_keep_interior_whitespace() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{}"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"b","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":""}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":" "}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":" "}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":1,"function":{"arguments":"}"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                [DONE]
                """);

        var first = request("a", "{}");
        var second = request("b", "{ }");
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(first, second);
        assertThat(events)
                .containsExactly(
                        partial(0, "a", "{}"),
                        partial(1, "b", "{"),
                        partial(1, "b", " "),
                        partial(1, "b", "}"),
                        new CompleteToolCall(0, first),
                        new CompleteToolCall(1, second),
                        response);
    }

    @Test
    void should_reject_conflicting_names_for_the_same_id_and_index() {
        assertThatThrownBy(() -> chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"time","arguments":"}"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                [DONE]
                """)).isInstanceOf(ExecutionException.class);
        assertThat(events).containsExactly(partial(0, "a", "{"));
    }

    @Test
    void should_not_announce_any_tool_when_a_later_argument_object_is_incomplete() {
        assertThatThrownBy(() -> chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{}"}}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"b","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}
                [DONE]
                """)).isInstanceOf(ExecutionException.class);
        assertThat(events).containsExactly(partial(0, "a", "{}"), partial(1, "b", "{"));
    }

    @Test
    void should_stream_plain_text_with_a_finish_only_choice() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"content":"Hello"}}]}
                {"choices":[{"delta":{"content":"!"}}]}
                {"choices":[{"finish_reason":"stop"}]}
                [DONE]
                """);

        assertThat(events).containsExactly("Hello", "!", response);
        assertThat(response.aiMessage().text()).isEqualTo("Hello!");
        assertThat(response.aiMessage().hasToolExecutionRequests()).isFalse();
    }

    @Test
    void should_preserve_truncated_arguments_without_announcing_a_complete_call() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{"}}]}}]}
                {"choices":[{"delta":{},"finish_reason":"length"}]}
                [DONE]
                """);

        assertThat(events).containsExactly(partial(0, "a", "{"), response);
        assertThat(response.finishReason()).isEqualTo(FinishReason.LENGTH);
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(request("a", "{"));
    }

    @Test
    void should_propagate_server_errors_instead_of_completing_the_call() {
        assertThatThrownBy(() -> chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}
                {"error":"generation failed"}
                """))
                .isInstanceOf(ExecutionException.class)
                .hasRootCauseMessage("generation failed");
        assertThat(events).containsExactly(partial(0, "a", "{}"));
    }

    @Test
    void should_accept_id_only_metadata_and_a_no_argument_function() throws Exception {
        ChatResponse response = chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a"}]}}]}
                {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"lookup"}}]},"finish_reason":"tool_calls"}]}
                [DONE]
                """);

        var call = request("a", "{}");
        assertThat(events).containsExactly(new CompleteToolCall(0, call), response);
        assertThat(response.aiMessage().toolExecutionRequests()).containsExactly(call);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "malformed"})
    void should_fail_an_interrupted_tool_stream(String lastEvent) {
        assertThatThrownBy(() -> chat("""
                {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{"}}]}}]}
                """ + lastEvent)).isInstanceOf(ExecutionException.class);
        assertThat(events).containsExactly(partial(0, "a", "{"));
    }

    private ChatResponse chat(String chunks) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            requestBody = JsonUtil.getObjectMapper().readTree(exchange.getRequestBody());
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                for (String chunk : chunks.lines().toList()) {
                    out.write(("data: " + chunk + "\n\n").getBytes(UTF_8));
                    out.flush();
                }
            }
        });
        server.start();
        try {
            var model = XinferenceStreamingChatModel.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .modelName("test")
                    .enableThinking(true)
                    .parallelToolCalls(true)
                    .build();
            model.chat(
                    ChatRequest.builder()
                            .messages(userMessage("Look up 1 and 2"))
                            .toolSpecifications(
                                    ToolSpecification.builder().name("lookup").build())
                            .build(),
                    this);
            return result.get(5, SECONDS);
        } finally {
            server.stop(0);
        }
    }

    private static PartialToolCall partial(int index, String id, String arguments) {
        return PartialToolCall.builder()
                .index(index)
                .id(id)
                .name("lookup")
                .partialArguments(arguments)
                .build();
    }

    private static ToolExecutionRequest request(String id, String arguments) {
        return ToolExecutionRequest.builder()
                .id(id)
                .name("lookup")
                .arguments(arguments)
                .build();
    }

    @Override
    public void onPartialResponse(String text) {
        events.add(text);
    }

    @Override
    public void onPartialThinking(PartialThinking thinking) {
        events.add(thinking);
    }

    @Override
    public void onPartialToolCall(PartialToolCall call) {
        events.add(call);
    }

    @Override
    public void onCompleteToolCall(CompleteToolCall call) {
        events.add(call);
    }

    @Override
    public void onCompleteResponse(ChatResponse response) {
        events.add(response);
        result.complete(response);
    }

    @Override
    public void onError(Throwable error) {
        result.completeExceptionally(error);
    }
}
