package dev.langchain4j.community.model.xinference;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.exception.ResponseTruncatedException;
import dev.langchain4j.model.StreamingResponseHandler;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialToolCall;
import dev.langchain4j.model.chat.response.PartialToolCallContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.TokenStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class XinferenceStreamingCallbackTest {

    private static final String FIRST = """
            {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{}"}}]}}]}""";
    private static final String SECOND = """
            {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"b","function":{"name":"time","arguments":"{}"}}]}}]}""";
    private static final String FINISH = """
            {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""";

    private final CompletableFuture<OutputStream> stream = new CompletableFuture<>();
    private final BlockingQueue<Object> events = new LinkedBlockingQueue<>();
    private HttpServer server;
    private String baseUrl;
    private XinferenceStreamingChatModel model;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            if (!stream.complete(exchange.getResponseBody())) {
                // AI Services asks the model for a final answer after executing tools.
                try (var out = exchange.getResponseBody()) {
                    out.write("""
                            data: {"choices":[{"delta":{"content":"Done"},"finish_reason":"stop"}]}

                            data: [DONE]

                            """.getBytes(UTF_8));
                }
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        model = XinferenceStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .modelName("test")
                .build();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void send(String... chunks) throws Exception {
        var out = stream.get(5, SECONDS);
        for (String chunk : chunks) {
            out.write(("data: " + chunk + "\n\n").getBytes(UTF_8));
        }
        out.flush();
    }

    private Object next() throws InterruptedException {
        return events.poll(5, SECONDS);
    }

    @Test
    void should_stream_partials_immediately_and_complete_only_on_done_before_eof() throws Exception {
        model.chat("tools", new Handler());
        send(FIRST);
        assertThat(next()).isEqualTo("partial 0");
        send(SECOND);
        assertThat(next()).isEqualTo("partial 1");
        send(FINISH, "[DONE]");
        assertThat(next()).isEqualTo("complete 0");
        assertThat(next()).isEqualTo("complete 1");
        assertThat(next()).isInstanceOf(ChatResponse.class);
        stream.get().close();
        assertThat(events.poll(200, MILLISECONDS)).isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void should_stop_after_cancellation_from_the_context_callback(boolean throwAfterCancel) throws Exception {
        model.chat("tools", new Handler() {
            @Override
            public void onPartialToolCall(PartialToolCall call, PartialToolCallContext context) {
                context.streamingHandle().cancel();
                events.add(context.streamingHandle().isCancelled());
                if (throwAfterCancel) {
                    throw new IllegalStateException("cancelled");
                }
            }
        });
        send(FIRST, SECOND, FINISH, "[DONE]");
        assertThat(next()).isEqualTo(true);
        assertThat(events.poll(200, MILLISECONDS)).isNull();
    }

    @Test
    void should_continue_after_consumer_errors_including_complete_tool_calls() throws Exception {
        model.chat("tools", new Handler() {
            @Override
            public void onPartialResponse(String text) {
                events.add(text);
                if ("A".equals(text)) {
                    throw new IllegalStateException("text");
                }
            }

            @Override
            public void onPartialToolCall(PartialToolCall call, PartialToolCallContext context) {
                super.onPartialToolCall(call, context);
                if (call.index() == 0) {
                    throw new IllegalStateException("partial");
                }
            }

            @Override
            public void onCompleteToolCall(CompleteToolCall call) {
                super.onCompleteToolCall(call);
                if (call.index() == 0) {
                    throw new IllegalStateException("complete");
                }
            }
        });
        send(
                "{\"choices\":[{\"delta\":{\"content\":\"A\"}}]}",
                "{\"choices\":[{\"delta\":{\"content\":\"B\"}}]}",
                FIRST,
                SECOND,
                FINISH,
                "[DONE]");
        stream.get().close();
        assertThat(next()).isEqualTo("A");
        assertThat(next()).isInstanceOf(IllegalStateException.class);
        assertThat(next()).isEqualTo("B");
        assertThat(next()).isEqualTo("partial 0");
        assertThat(next()).isInstanceOf(IllegalStateException.class);
        assertThat(next()).isEqualTo("partial 1");
        assertThat(next()).isEqualTo("complete 0");
        assertThat(next()).isInstanceOf(IllegalStateException.class);
        assertThat(next()).isEqualTo("complete 1");
        assertThat(((ChatResponse) next()).aiMessage().text()).isEqualTo("AB");
    }

    @Test
    void should_preserve_language_stream_after_an_on_next_failure() throws Exception {
        XinferenceStreamingLanguageModel.builder()
                .baseUrl(baseUrl)
                .modelName("test")
                .build()
                .generate("test", new StreamingResponseHandler<>() {
                    @Override
                    public void onNext(String token) {
                        events.add(token);
                        if ("A".equals(token)) {
                            throw new IllegalStateException("consumer");
                        }
                    }

                    @Override
                    public void onComplete(Response<String> response) {
                        events.add(response.content());
                    }

                    @Override
                    public void onError(Throwable error) {
                        events.add(error);
                    }
                });
        send(
                "{\"choices\":[{\"text\":\"A\"}]}",
                "{\"choices\":[{\"text\":\"B\",\"finish_reason\":\"stop\"}]}",
                "[DONE]");
        stream.get().close();
        assertThat(next()).isEqualTo("A");
        assertThat(next()).isInstanceOf(IllegalStateException.class);
        assertThat(next()).isEqualTo("B");
        assertThat(next()).isEqualTo("AB");
    }

    interface Assistant {
        TokenStream chat(String prompt);
    }

    static class Tools {
        final AtomicInteger lookups = new AtomicInteger();
        final AtomicInteger times = new AtomicInteger();

        @Tool("Look up")
        public int lookup() {
            return lookups.incrementAndGet();
        }

        @Tool("Get time")
        public int time() {
            return times.incrementAndGet();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "2,content_filter",
        "3,content_filter",
        "2,length",
        "3,length",
        "2,error",
        "3,error",
        "2,tool_calls",
        "3,tool_calls"
    })
    void should_execute_concurrent_tools_only_after_a_successful_round(int count, String outcome) throws Exception {
        var tools = new Tools();
        var assistant = AiServices.builder(Assistant.class)
                .streamingChatModel(model)
                .tools(tools)
                // Exercise the concurrent path synchronously so any premature tool execution is observable.
                .executeToolsConcurrently(Runnable::run)
                .build();
        assistant
                .chat("tools")
                .onPartialResponse(ignored -> {})
                .onCompleteResponse(events::add)
                .onError(events::add)
                .start();

        send(FIRST, SECOND);
        if (count == 3) {
            send("""
                    {"choices":[{"delta":{"tool_calls":[{"index":2,"id":"c","function":{"name":"lookup","arguments":"{}"}}]}}]}""");
        }
        if ("error".equals(outcome)) {
            send(FINISH, "{\"error\":\"generation failed\"}", "[DONE]");
        } else {
            send(FINISH.replace("tool_calls", outcome), "[DONE]");
        }

        stream.get().close();
        Object terminal = next();
        boolean success = "tool_calls".equals(outcome);
        assertThat(tools.lookups.get()).isEqualTo(success ? count - 1 : 0);
        assertThat(tools.times.get()).isEqualTo(success ? 1 : 0);
        switch (outcome) {
            case "content_filter" ->
                assertThat(((ChatResponse) terminal).finishReason()).isEqualTo(FinishReason.CONTENT_FILTER);
            case "length" -> assertThat(terminal).isInstanceOf(ResponseTruncatedException.class);
            case "error" ->
                assertThat(terminal)
                        .isInstanceOf(LangChain4jException.class)
                        .extracting("message")
                        .isEqualTo("generation failed");
            case "tool_calls" ->
                assertThat(((ChatResponse) terminal).aiMessage().text()).isEqualTo("Done");
        }
    }

    private class Handler implements StreamingChatResponseHandler {
        @Override
        public void onPartialToolCall(PartialToolCall call, PartialToolCallContext context) {
            events.add("partial " + call.index());
        }

        @Override
        public void onCompleteToolCall(CompleteToolCall call) {
            events.add("complete " + call.index());
        }

        @Override
        public void onCompleteResponse(ChatResponse response) {
            events.add(response);
        }

        @Override
        public void onError(Throwable error) {
            events.add(error);
        }
    }
}
