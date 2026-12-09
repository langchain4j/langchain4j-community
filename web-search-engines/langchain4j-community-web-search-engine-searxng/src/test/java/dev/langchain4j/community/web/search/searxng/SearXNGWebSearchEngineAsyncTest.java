package dev.langchain4j.community.web.search.searxng;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.web.search.WebSearchRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SearXNGWebSearchEngineAsyncTest {

    @Test
    @Timeout(15)
    void searchAsync_should_return_the_same_results_as_the_blocking_search() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var requestUri = new AtomicReference<String>();
        byte[] response = """
                {
                  "number_of_results": 3,
                  "results": [
                    {"title": "", "content": "Filtered out", "url": "https://example.com/empty"},
                    {"title": "First", "content": "First snippet", "url": "https://example.com/first"},
                    {"title": "Second", "content": "Second snippet", "url": "https://example.com/second"}
                  ]
                }
                """.getBytes(UTF_8);
        server.createContext("/search", exchange -> {
            try (exchange) {
                requestUri.set(exchange.getRequestURI().toString());
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var engine = SearXNGWebSearchEngine.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .build();
            var request = WebSearchRequest.builder()
                    .searchTerms("agent workflow")
                    .startPage(2)
                    .maxResults(1)
                    .build();

            var async = engine.searchAsync(request).get(5, SECONDS);
            String asyncUri = requestUri.get();
            var sync = engine.search(request);

            assertThat(asyncUri).isEqualTo(requestUri.get()).contains("format=json", "pageno=2");
            assertThat(async.results()).isEqualTo(sync.results()).hasSize(1);
            assertThat(async.results().get(0).title()).isEqualTo("First");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void searchAsync_should_fail_the_future_for_an_invalid_request() {
        var engine =
                SearXNGWebSearchEngine.builder().baseUrl("http://127.0.0.1").build();

        var future = engine.searchAsync(null);

        assertThat(future)
                .failsWithin(Duration.ofSeconds(5))
                .withThrowableThat()
                .havingCause()
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @Timeout(15)
    void searchAsync_should_fail_the_future_for_an_http_error() throws IOException {
        assertThat(searchAsyncFailure(500, "server error"))
                .isInstanceOfSatisfying(
                        HttpException.class,
                        exception -> assertThat(exception.statusCode()).isEqualTo(500));
    }

    @Test
    @Timeout(15)
    void searchAsync_should_fail_the_future_for_malformed_json() throws IOException {
        assertThat(searchAsyncFailure(200, "{"))
                .isInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(JsonProcessingException.class);
    }

    private static Throwable searchAsyncFailure(int status, String body) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] response = body.getBytes(UTF_8);
        server.createContext("/search", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var engine = SearXNGWebSearchEngine.builder()
                    .baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .build();
            var future = engine.searchAsync(WebSearchRequest.from("agent workflow"));

            return assertThrows(ExecutionException.class, () -> future.get(5, SECONDS))
                    .getCause();
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(15)
    void searchAsync_cancellation_aborts_the_in_flight_http_call(boolean loggingEnabled) throws Exception {
        try (var server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            var requestReceived = new CompletableFuture<Void>();
            var disconnected = new CompletableFuture<Void>();
            var serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    var input = socket.getInputStream();
                    if (input.read() == -1) {
                        throw new IOException("Client closed the connection without sending a request");
                    }
                    requestReceived.complete(null);
                    byte[] buffer = new byte[1024];
                    while (input.read(buffer) != -1) {
                        // Wait for the client to close the connection without sending a response.
                    }
                    disconnected.complete(null);
                } catch (SocketException e) {
                    if (requestReceived.isDone()) {
                        disconnected.complete(null);
                    } else {
                        requestReceived.completeExceptionally(e);
                    }
                } catch (IOException e) {
                    requestReceived.completeExceptionally(e);
                    disconnected.completeExceptionally(e);
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            var engine = SearXNGWebSearchEngine.builder()
                    .baseUrl("http://127.0.0.1:" + server.getLocalPort())
                    .duration(Duration.ofSeconds(30))
                    .logRequests(loggingEnabled)
                    .logResponses(loggingEnabled)
                    .build();
            var result = engine.searchAsync(WebSearchRequest.from("agent workflow"));

            requestReceived.get(5, SECONDS);
            assertThat(result).isNotDone();
            assertThat(result.cancel(true)).isTrue();
            disconnected.get(5, SECONDS);
        }
    }
}
