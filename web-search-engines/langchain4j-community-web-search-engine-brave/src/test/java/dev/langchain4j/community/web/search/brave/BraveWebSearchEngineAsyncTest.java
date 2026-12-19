package dev.langchain4j.community.web.search.brave;

import static dev.langchain4j.community.web.search.brave.BraveWebSearchEngineTest.RESPONSE_WITH_WEB_SECTION;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.langchain4j.community.web.search.brave.BraveWebSearchEngineTest.RecordingHttpClient;
import dev.langchain4j.exception.AsyncNotSupportedException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.web.search.WebSearchRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@Isolated("Captures System.out to verify that HTTP logs mask credentials")
@Timeout(15)
class BraveWebSearchEngineAsyncTest {

    private final AsyncHttpClient client = new AsyncHttpClient();

    private BraveWebSearchEngine engine(RecordingHttpClient httpClient) {
        return BraveWebSearchEngine.builder()
                .apiKey("test-api-key")
                .httpClientBuilder(httpClient.builder())
                .build();
    }

    @Test
    void searchAsync_should_return_before_the_http_response_and_match_blocking_search() throws Exception {
        var request = WebSearchRequest.builder()
                .searchTerms("agent workflow")
                .startPage(25)
                .maxResults(50)
                .additionalParams(Map.of("count", 2, "extra_snippets", true))
                .build();

        var result = engine(client).searchAsync(request);

        assertThat(result).isNotDone();
        assertThat(client.lastRequest.url()).contains("offset=9", "count=20", "extra_snippets=true");
        client.response.complete(SuccessfulHttpResponse.builder()
                .statusCode(200)
                .body(RESPONSE_WITH_WEB_SECTION)
                .build());

        var sync = new RecordingHttpClient();
        assertThat(result.get(5, SECONDS)).isEqualTo(engine(sync).search(request));
        assertThat(client.lastRequest.method()).isEqualTo(sync.lastRequest.method());
        assertThat(client.lastRequest.url()).isEqualTo(sync.lastRequest.url());
        assertThat(client.lastRequest.headers()).isEqualTo(sync.lastRequest.headers());
    }

    @ParameterizedTest
    @CsvSource({"false, false", "true, false", "false, true", "true, true"})
    void searchAsync_should_cancel_the_http_future_with_any_logging_settings(
            boolean logRequests, boolean logResponses) {
        var engine = BraveWebSearchEngine.builder()
                .apiKey("test-api-key")
                .httpClientBuilder(client.builder())
                .logRequests(logRequests)
                .logResponses(logResponses)
                .build();

        var result = engine.searchAsync(WebSearchRequest.from("cancel"));

        assertThat(result.cancel(true)).isTrue();
        assertThat(client.response).isCancelled();
    }

    @Test
    void searchAsync_cancellation_should_close_the_in_flight_connection_with_logging() throws IOException {
        try (var server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            server.setSoTimeout(5000);
            var engine = BraveWebSearchEngine.builder()
                    .apiKey("test-api-key")
                    .baseUrl("http://127.0.0.1:" + server.getLocalPort())
                    .logRequests(true)
                    .logResponses(true)
                    .build();

            var result = engine.searchAsync(WebSearchRequest.from("cancel"));

            assertThat(result).isNotDone();
            try (var socket = server.accept()) {
                socket.setSoTimeout(5000);
                var input = socket.getInputStream();
                assertThat(input.read()).isNotEqualTo(-1);
                assertThat(result.cancel(true)).isTrue();
                try {
                    input.transferTo(OutputStream.nullOutputStream());
                } catch (SocketException reset) {
                    // Cancellation can reset the connection instead of producing EOF.
                }
            }
        }
    }

    @Test
    void searchAsync_should_mask_secrets_in_request_and_response_logs() throws Exception {
        var engine = BraveWebSearchEngine.builder()
                .apiKey("test-api-key")
                .httpClientBuilder(client.builder())
                .logRequests(true)
                .logResponses(true)
                .build();
        var request = WebSearchRequest.builder()
                .searchTerms("brave-log-check")
                .additionalParams(Map.of("token", "query-credential"))
                .build();
        var output = new ByteArrayOutputStream();
        var original = System.out;
        try (var stream = new PrintStream(output, true, UTF_8)) {
            System.setOut(stream);
            var result = engine.searchAsync(request);
            client.response.complete(SuccessfulHttpResponse.builder()
                    .statusCode(200)
                    .headers(Map.of("Set-Cookie", List.of("private-cookie")))
                    .body("{}")
                    .build());
            assertThat(result.get(5, SECONDS).results()).isEmpty();
        } finally {
            System.setOut(original);
        }

        assertThat(client.lastRequest.headers()).containsEntry("X-Subscription-Token", List.of("test-api-key"));
        assertThat(client.lastRequest.url()).contains("token=query-credential");
        assertThat(output.toString(UTF_8))
                .contains(
                        "q=brave-log-check",
                        "token=********",
                        "X-Subscription-Token=[********]",
                        "Set-Cookie=[********]")
                .doesNotContain("query-credential", "test-api-key", "private-cookie");
    }

    @Test
    void searchAsync_should_fail_the_future_for_an_invalid_request() {
        var result = engine(client).searchAsync(null);

        assertThat(failureOf(result)).isInstanceOf(IllegalArgumentException.class);
        assertThat(client.lastRequest).isNull();
    }

    @Test
    void searchAsync_should_fail_the_future_when_the_http_client_throws_before_returning() {
        var error = new IllegalStateException("client closed");
        var closedClient = new RecordingHttpClient() {
            @Override
            public CompletableFuture<SuccessfulHttpResponse> executeAsync(HttpRequest request) {
                throw error;
            }
        };
        var engine = BraveWebSearchEngine.builder()
                .apiKey("test-api-key")
                .httpClientBuilder(closedClient.builder())
                .logResponses(true)
                .build();

        var result = engine.searchAsync(WebSearchRequest.from("test"));

        assertThat(failureOf(result)).isSameAs(error);
    }

    @Test
    void searchAsync_should_preserve_the_failure_when_async_is_unsupported() {
        var result = engine(new RecordingHttpClient()).searchAsync(WebSearchRequest.from("test"));

        assertThat(failureOf(result))
                .isInstanceOf(AsyncNotSupportedException.class)
                .hasMessageContaining("executeAsync");
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 500})
    void searchAsync_should_preserve_http_errors(int status) {
        var error = new HttpException(status, "request failed");
        client.response.completeExceptionally(error);

        var result = engine(client).searchAsync(WebSearchRequest.from("test"));

        assertThat(failureOf(result)).isSameAs(error);
    }

    @Test
    void searchAsync_should_preserve_timeouts() {
        var error = new TimeoutException("read timed out");
        client.response.completeExceptionally(error);

        var result = engine(client).searchAsync(WebSearchRequest.from("test"));

        assertThat(failureOf(result)).isSameAs(error);
    }

    @Test
    void searchAsync_should_fail_the_future_for_malformed_json() {
        client.response.complete(
                SuccessfulHttpResponse.builder().statusCode(200).body("{").build());

        var result = engine(client).searchAsync(WebSearchRequest.from("test"));

        assertThat(failureOf(result))
                .hasMessageContaining("Brave Search API returned invalid JSON")
                .hasCauseInstanceOf(IllegalArgumentException.class);
    }

    private static Throwable failureOf(CompletableFuture<?> result) {
        return assertThrows(ExecutionException.class, () -> result.get(5, SECONDS))
                .getCause();
    }

    private static class AsyncHttpClient extends RecordingHttpClient {

        final CompletableFuture<SuccessfulHttpResponse> response = new CompletableFuture<>();

        @Override
        public SuccessfulHttpResponse execute(HttpRequest request) {
            throw new AssertionError("searchAsync must not use blocking HTTP");
        }

        @Override
        public CompletableFuture<SuccessfulHttpResponse> executeAsync(HttpRequest request) {
            lastRequest = request;
            return response.orTimeout(5, SECONDS);
        }
    }
}
