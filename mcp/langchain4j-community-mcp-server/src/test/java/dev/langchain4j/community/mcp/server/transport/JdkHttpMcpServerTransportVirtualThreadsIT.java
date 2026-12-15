package dev.langchain4j.community.mcp.server.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.community.mcp.server.McpServer;
import dev.langchain4j.internal.VirtualThreadUtils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class JdkHttpMcpServerTransportVirtualThreadsIT {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final int CONCURRENT_CALLS = 8;

    private final HttpClient httpClient = HttpClient.newHttpClient();

    @Test
    void should_run_tools_on_virtual_threads() throws Exception {
        assumeTrue(VirtualThreadUtils.isVirtualThreadsSupported());

        try (JdkHttpMcpServerTransport transport = JdkHttpMcpServerTransport.builder()
                .server(new McpServer(List.of(new ThreadTools())))
                .port(0)
                .virtualThreads(true)
                .build()) {

            assertThat(callTool(transport.endpoint(), "isVirtual")).isEqualTo("true");
        }
    }

    @Test
    void should_not_be_limited_by_max_threads_when_virtual_threads_are_enabled() throws Exception {
        assumeTrue(VirtualThreadUtils.isVirtualThreadsSupported());

        ThreadTools tools = new ThreadTools();
        ExecutorService clients = Executors.newFixedThreadPool(CONCURRENT_CALLS);
        try (JdkHttpMcpServerTransport transport = JdkHttpMcpServerTransport.builder()
                .server(new McpServer(List.of(tools)))
                .port(0)
                .maxThreads(1)
                .virtualThreads(true)
                .build()) {

            // every call blocks until all of them have started, so they only complete if they run concurrently
            List<CompletableFuture<String>> calls = IntStream.range(0, CONCURRENT_CALLS)
                    .mapToObj(
                            i -> CompletableFuture.supplyAsync(() -> callToolUnchecked(transport.endpoint()), clients))
                    .toList();

            for (CompletableFuture<String> call : calls) {
                assertThat(call.get(10, TimeUnit.SECONDS)).isEqualTo("true");
            }
        } finally {
            clients.shutdownNow();
        }
    }

    @Test
    void should_fail_to_build_when_virtual_threads_are_not_supported() {
        assumeFalse(VirtualThreadUtils.isVirtualThreadsSupported());

        assertThatThrownBy(() -> JdkHttpMcpServerTransport.builder()
                        .server(new McpServer(List.of(new ThreadTools())))
                        .port(0)
                        .virtualThreads(true)
                        .build())
                .isInstanceOf(RuntimeException.class);
    }

    private String callToolUnchecked(URI endpoint) {
        try {
            return callTool(endpoint, "awaitOthers");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String callTool(URI endpoint, String tool) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                + "\",\"arguments\":{}}}";
        HttpResponse<String> response = httpClient.send(
                HttpRequest.newBuilder(endpoint)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return OBJECT_MAPPER
                .readTree(response.body())
                .at("/result/content/0/text")
                .asText();
    }

    static class ThreadTools {

        private final CountDownLatch allStarted = new CountDownLatch(CONCURRENT_CALLS);

        @Tool
        public boolean isVirtual() {
            return VirtualThreadUtils.isVirtualThread();
        }

        @Tool
        public boolean awaitOthers() throws InterruptedException {
            allStarted.countDown();
            return allStarted.await(5, TimeUnit.SECONDS);
        }
    }
}
