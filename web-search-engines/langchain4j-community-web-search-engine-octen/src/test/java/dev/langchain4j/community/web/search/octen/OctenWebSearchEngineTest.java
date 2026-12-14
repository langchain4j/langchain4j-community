package dev.langchain4j.community.web.search.octen;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class OctenWebSearchEngineTest {

    // Shape of a default /search response (highlights shortened): full_content, authors and
    // time_published come back as empty strings when they have no value
    private static final String RESPONSE = "{"
            + "\"code\": 0,"
            + "\"msg\": \"success\","
            + "\"request_id\": \"20261130032524000JNSDCEN4MT\","
            + "\"data\": {"
            + "  \"results\": ["
            + "    {\"title\": \"Introduction | LangChain4j\", \"url\": \"https://docs.langchain4j.dev/intro/\","
            + "     \"highlight\": \"Introduction\\nWelcome!The goal of LangChain4j is to simplify integrating LLMs\","
            + "     \"full_content\": \"\", \"authors\": \"\", \"time_published\": \"\","
            + "     \"time_last_crawled\": \"2026-11-28T20:10:30Z\","
            + "     \"favicon\": \"https://docs.langchain4j.dev/img/favicon.ico\"},"
            + "    {\"title\": \"GitHub - langchain4j/langchain4j\", \"url\": \"https://github.com/langchain4j/langchain4j\","
            + "     \"highlight\": \"Welcome!The goal of LangChain4j is to simplify integrating LLMs\","
            + "     \"full_content\": \"\", \"authors\": \"\", \"time_published\": \"2026-11-18T08:20:00Z\","
            + "     \"time_last_crawled\": \"2026-11-26T16:06:37Z\", \"favicon\": \"https://github.com/fluidicon.png\"},"
            + "    {\"title\": \"No URL\", \"url\": \"\", \"highlight\": \"skipped\"},"
            + "    {\"title\": \" \", \"url\": \"https://example.com/no-title\", \"highlight\": \"skipped\"}"
            + "  ]"
            + "},"
            + "\"meta\": {\"usage\": {\"num_search_queries\": 1, \"full_content_extra_count\": 0},"
            + "  \"latency\": 112, \"result_type\": \"standard\", \"warning\": \"\"}"
            + "}";

    // Shape of a /search response with full_content enabled (content shortened)
    private static final String FULL_CONTENT_RESPONSE = "{"
            + "\"code\": 0,"
            + "\"msg\": \"success\","
            + "\"request_id\": \"20261130032525737O5LB536ADM\","
            + "\"data\": {"
            + "  \"results\": ["
            + "    {\"title\": \"GitHub - langchain4j/langchain4j\", \"url\": \"https://github.com/langchain4j/langchain4j\","
            + "     \"highlight\": \"Welcome!The goal of LangChain4j is to simplify integrating LLMs\","
            + "     \"full_content\": \"Welcome!\\nThe goal of LangChain4j is to simplify integrating LLMs\","
            + "     \"authors\": \"\", \"time_published\": \"2026-11-18T08:20:00Z\"}"
            + "  ]"
            + "},"
            + "\"meta\": {\"result_type\": \"dynamic\"}"
            + "}";

    private HttpServer server;
    private volatile int responseStatus = 200;
    private volatile String responseBody = RESPONSE;
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final AtomicReference<String> requestApiKey = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requestPath.set(exchange.getRequestURI().getPath());
            requestApiKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
            byte[] body = responseBody.getBytes(UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseStatus, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private OctenWebSearchEngine.Builder engineBuilder() {
        return OctenWebSearchEngine.builder()
                .baseUrl("http://localhost:" + server.getAddress().getPort() + "/")
                .apiKey("test-key");
    }

    @Test
    void should_require_api_key() {
        assertThatThrownBy(() -> OctenWebSearchEngine.builder().build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("apiKey");
        assertThatThrownBy(() -> OctenWebSearchEngine.withApiKey(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("apiKey");
    }

    @Test
    void should_reject_api_key_with_control_characters_without_echoing_it() {
        // A key read from an untrimmed secret file; the JDK client would put it in its exception message.
        for (String key : List.of(
                "secret-api-key\n",
                "secret\r\napi-key",
                "secret\u0000key",
                "secret\u200Bkey",
                "secret-kéy",
                "secret key")) {
            assertThatThrownBy(() -> OctenWebSearchEngine.withApiKey(key))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("apiKey")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
        }
    }

    @Test
    void builder_toString_should_mask_api_key() {
        assertThat(OctenWebSearchEngine.builder().apiKey("secret-api-key").toString())
                .doesNotContain("secret-api-key")
                .contains("apiKey=********");
        assertThat(OctenWebSearchEngine.builder().toString()).contains("apiKey=null");
    }

    @Test
    void request_log_does_not_contain_the_api_key() {
        String apiKey = "octen-test-key-0123456789abcdef";
        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            // slf4j-tinylog's default console writer prints to System.out at write time
            System.setOut(new PrintStream(captured, true, UTF_8));
            engineBuilder().apiKey(apiKey).logRequests(true).build().search("What is LangChain4j?");
        } finally {
            System.setOut(originalOut);
        }

        String log = captured.toString(UTF_8);
        assertThat(log).contains("x-api-key").contains("/search").doesNotContain(apiKey);
    }

    @Test
    void skipped_result_urls_are_logged_with_scheme_host_and_port_only() {
        assertThat(OctenWebSearchEngine.forLog("https://user:pass@example.com:8443/s/share-token?sig=secret#frag"))
                .isEqualTo("https://example.com:8443");
        assertThat(OctenWebSearchEngine.forLog("not a url")).isEqualTo("<URL not logged>");
        assertThat(OctenWebSearchEngine.forLog(null)).isEqualTo("<URL not logged>");
    }

    @Test
    void should_send_minimal_request() {
        engineBuilder().build().search("What is LangChain4j?");

        assertThat(requestPath.get()).isEqualTo("/search");
        assertThat(requestApiKey.get()).isEqualTo("test-key");
        assertThat(requestBody.get()).isEqualTo("{\"query\":\"What is LangChain4j?\",\"safesearch\":\"strict\"}");
    }

    @Test
    void should_send_optional_parameters() {
        OctenWebSearchEngine engine = engineBuilder()
                .resultType("dynamic")
                .timeRange("week")
                .includeDomains(List.of("github.com"))
                .excludeDomains(List.of("example.com"))
                .includeFullContent(true)
                .build();

        engine.search(WebSearchRequest.builder()
                .searchTerms("What is LangChain4j?")
                .maxResults(3)
                .language("en")
                .safeSearch(false)
                .build());

        assertThat(requestBody.get())
                .contains("\"count\":3")
                .contains("\"language\":[\"en\"]")
                .contains("\"safesearch\":\"off\"")
                .contains("\"result_type\":\"dynamic\"")
                .contains("\"time_range\":\"week\"")
                .contains("\"include_domains\":[\"github.com\"]")
                .contains("\"exclude_domains\":[\"example.com\"]")
                .contains("\"full_content\":{\"enable\":true}");
    }

    @Test
    void should_ignore_unsupported_request_fields() {
        engineBuilder()
                .build()
                .search(WebSearchRequest.builder()
                        .searchTerms("What is LangChain4j?")
                        .geoLocation("Germany")
                        .startPage(2)
                        .startIndex(10)
                        .additionalParams(Map.of("foo", "bar"))
                        .build());

        assertThat(requestBody.get()).isEqualTo("{\"query\":\"What is LangChain4j?\",\"safesearch\":\"strict\"}");
    }

    @Test
    void should_map_results() {
        WebSearchResults webSearchResults = engineBuilder().build().search("What is LangChain4j?");

        List<WebSearchOrganicResult> results = webSearchResults.results();
        assertThat(results).hasSize(2);
        assertThat(webSearchResults.searchInformation().totalResults()).isEqualTo(2L);
        assertThat(webSearchResults.searchInformation().metadata())
                .containsExactlyEntriesOf(Map.of("request_id", "20261130032524000JNSDCEN4MT"));

        WebSearchOrganicResult first = results.get(0);
        assertThat(first.title()).isEqualTo("Introduction | LangChain4j");
        assertThat(first.url()).isEqualTo(URI.create("https://docs.langchain4j.dev/intro/"));
        assertThat(first.snippet()).startsWith("Introduction\nWelcome!The goal of LangChain4j");
        assertThat(first.content()).isNull();
        assertThat(first.metadata()).isEmpty();

        WebSearchOrganicResult second = results.get(1);
        assertThat(second.url()).isEqualTo(URI.create("https://github.com/langchain4j/langchain4j"));
        assertThat(second.content()).isNull();
        assertThat(second.metadata()).containsExactlyEntriesOf(Map.of("time_published", "2026-11-18T08:20:00Z"));
    }

    @Test
    void should_keep_result_without_highlight() {
        responseBody = "{\"code\": 0, \"request_id\": \"r\", \"data\": {\"results\": ["
                + "{\"title\": \"LangChain4j\", \"url\": \"https://docs.langchain4j.dev\"}]}}";

        List<WebSearchOrganicResult> results =
                engineBuilder().build().search("What is LangChain4j?").results();

        assertThat(results).hasSize(1);
        assertThat(results.get(0).snippet()).isNull();
    }

    @Test
    void should_skip_null_results() {
        responseBody = "{\"code\": 0, \"request_id\": \"r\", \"data\": {\"results\": [null, "
                + "{\"title\": \"LangChain4j\", \"url\": \"https://docs.langchain4j.dev\", \"highlight\": \"h\"}]}}";

        List<WebSearchOrganicResult> results =
                engineBuilder().build().search("What is LangChain4j?").results();

        assertThat(results).hasSize(1);
        assertThat(results.get(0).title()).isEqualTo("LangChain4j");
    }

    @Test
    void should_skip_results_without_an_absolute_web_url() {
        responseBody = "{\"code\": 0, \"request_id\": \"r\", \"data\": {\"results\": ["
                + "{\"title\": \"Relative\", \"url\": \"/article\", \"highlight\": \"h\"},"
                + "{\"title\": \"No host\", \"url\": \"https:///path\", \"highlight\": \"h\"},"
                + "{\"title\": \"Other scheme\", \"url\": \"ftp://example.com/file\", \"highlight\": \"h\"},"
                + "{\"title\": \"LangChain4j\", \"url\": \"https://docs.langchain4j.dev\", \"highlight\": \"h\"}]}}";

        List<WebSearchOrganicResult> results =
                engineBuilder().build().search("What is LangChain4j?").results();

        assertThat(results).extracting(WebSearchOrganicResult::title).containsExactly("LangChain4j");
    }

    @Test
    void should_skip_results_whose_host_cannot_be_parsed() {
        // Java leaves getHost() unset for a Unicode or percent-encoded hostname, and the JDK's IDNA mapping
        // can change the destination, so such results are skipped instead of returned with a wrong or unusable URL.
        responseBody = "{\"code\": 0, \"request_id\": \"r\", \"data\": {\"results\": ["
                + "{\"title\": \"Unicode\", \"url\": \"https://faß.example/article\", \"highlight\": \"h\"},"
                + "{\"title\": \"Encoded\", \"url\": \"https://b%C3%BCcher.example/article\", \"highlight\": \"h\"},"
                + "{\"title\": \"Punycode\", \"url\": \"https://xn--bcher-kva.example/article\", \"highlight\": \"h\"}]}}";

        List<WebSearchOrganicResult> results =
                engineBuilder().build().search("What is LangChain4j?").results();

        assertThat(results).extracting(WebSearchOrganicResult::title).containsExactly("Punycode");
        assertThat(results.get(0).url().getHost()).isEqualTo("xn--bcher-kva.example");
    }

    @Test
    void should_map_full_content_to_content() {
        responseBody = FULL_CONTENT_RESPONSE;

        List<WebSearchOrganicResult> results = engineBuilder()
                .includeFullContent(true)
                .build()
                .search("What is LangChain4j?")
                .results();

        assertThat(results).hasSize(1);
        assertThat(results.get(0).content())
                .isEqualTo("Welcome!\nThe goal of LangChain4j is to simplify integrating LLMs");
    }

    @Test
    void should_fail_when_code_is_not_zero() {
        responseBody = "{\"code\": 1001, \"msg\": \"some error\", \"request_id\": \"r-1\"}";

        assertThatThrownBy(() -> engineBuilder().build().search("What is LangChain4j?"))
                .isInstanceOf(LangChain4jException.class)
                .hasMessageContaining("code 1001")
                .hasMessageContaining("some error")
                .hasMessageContaining("r-1")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("test-key"));
    }

    @Test
    void should_fail_on_http_error() {
        responseStatus = 401;
        // body of a /search request with an invalid key
        responseBody = "{\"code\":401,\"msg\":\"Invalid API Key.\",\"request_id\":\"20261130032527342OAJ073GLHH\"}";

        assertThatThrownBy(() -> engineBuilder().build().search("What is LangChain4j?"))
                .isInstanceOf(HttpException.class)
                .hasMessageContaining("Invalid API Key.");
    }

    @Test
    void should_handle_response_without_results() {
        OctenSearchResponse response =
                OctenJsonUtils.fromJson("{\"code\":0,\"request_id\":\"r\",\"data\":{}}", OctenSearchResponse.class);

        assertThat(OctenWebSearchEngine.toWebSearchResults(response).results()).isEmpty();
    }

    @Test
    void searchAsync_should_return_the_same_results_as_the_blocking_search() throws Exception {
        OctenWebSearchEngine engine = engineBuilder().build();
        WebSearchRequest request = WebSearchRequest.from("What is LangChain4j?");

        WebSearchResults async = engine.searchAsync(request).get(5, SECONDS);

        assertThat(requestPath.get()).isEqualTo("/search");
        assertThat(async.results()).hasSize(2).isEqualTo(engine.search(request).results());
    }

    @Test
    void searchAsync_reports_an_invalid_request_through_the_future() {
        // WebSearchEngine#searchAsync: "must not throw ... every failure ... completes the returned future
        // exceptionally".
        CompletableFuture<WebSearchResults> future = engineBuilder().build().searchAsync(null);

        assertThat(future)
                .failsWithin(Duration.ofSeconds(1))
                .withThrowableOfType(ExecutionException.class)
                .havingCause()
                .isInstanceOf(IllegalArgumentException.class)
                .withMessageContaining("webSearchRequest");
    }

    @Test
    void search_rejects_a_null_request_with_a_clear_error() {
        assertThatThrownBy(() -> engineBuilder().build().search((WebSearchRequest) null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("webSearchRequest");
    }

    @Test
    void searchAsync_reports_an_error_thrown_during_setup_through_the_future() {
        // An Error, not only a RuntimeException, from request setup must reach the future.
        OctenWebSearchEngine engine =
                engineBuilder().httpClientBuilder(new ErrorHttpClientBuilder()).build();

        CompletableFuture<WebSearchResults> future = engine.searchAsync(WebSearchRequest.from("What is LangChain4j?"));

        assertThat(future).isCompletedExceptionally();
    }

    private static class ErrorHttpClient implements HttpClient {

        @Override
        public SuccessfulHttpResponse execute(HttpRequest request) {
            throw new AssertionError("setup failed");
        }

        @Override
        public CompletableFuture<SuccessfulHttpResponse> executeAsync(HttpRequest request) {
            throw new AssertionError("setup failed");
        }

        @Override
        public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
            throw new AssertionError("setup failed");
        }
    }

    private static class ErrorHttpClientBuilder implements HttpClientBuilder {

        private Duration connectTimeout;
        private Duration readTimeout;

        @Override
        public Duration connectTimeout() {
            return connectTimeout;
        }

        @Override
        public HttpClientBuilder connectTimeout(Duration timeout) {
            this.connectTimeout = timeout;
            return this;
        }

        @Override
        public Duration readTimeout() {
            return readTimeout;
        }

        @Override
        public HttpClientBuilder readTimeout(Duration timeout) {
            this.readTimeout = timeout;
            return this;
        }

        @Override
        public HttpClient build() {
            return new ErrorHttpClient();
        }
    }

    @Test
    @Timeout(20)
    void searchAsync_cancellation_aborts_the_in_flight_http_call() throws Exception {
        try (ServerSocket silentServer = new ServerSocket(0)) {
            CompletableFuture<Void> requestReceived = new CompletableFuture<>();
            CompletableFuture<Boolean> clientDisconnected = new CompletableFuture<>();

            Thread serverThread = new Thread(() -> {
                try (Socket socket = silentServer.accept()) {
                    InputStream in = socket.getInputStream();
                    // Cancel only once the request is on the wire, so the test covers an in-flight call.
                    if (in.read() == -1) {
                        requestReceived.completeExceptionally(
                                new IOException("client closed the connection without sending a request"));
                        return;
                    }
                    requestReceived.complete(null);
                    byte[] buffer = new byte[1024];
                    while (in.read(buffer) != -1) {
                        // drain until the cancelled call closes the socket
                    }
                    clientDisconnected.complete(true);
                } catch (IOException e) {
                    if (!requestReceived.isDone()) {
                        requestReceived.completeExceptionally(e);
                    }
                    clientDisconnected.complete(true); // a socket reset also means the client aborted
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            OctenWebSearchEngine engine = OctenWebSearchEngine.builder()
                    .baseUrl("http://localhost:" + silentServer.getLocalPort() + "/")
                    .apiKey("test-key")
                    .build();

            CompletableFuture<WebSearchResults> future =
                    engine.searchAsync(WebSearchRequest.from("What is LangChain4j?"));

            requestReceived.get(5, SECONDS);
            assertThat(future).isNotDone();

            future.cancel(true);

            assertThat(clientDisconnected.get(5, SECONDS)).isTrue();
        }
    }

    @Test
    void should_not_be_affected_by_changes_to_domain_lists_after_build() {
        List<String> includeDomains = new ArrayList<>(List.of("github.com"));
        List<String> excludeDomains = new ArrayList<>(List.of("example.com"));
        OctenWebSearchEngine engine = engineBuilder()
                .includeDomains(includeDomains)
                .excludeDomains(excludeDomains)
                .build();

        includeDomains.add("example.org");
        excludeDomains.clear();
        engine.search("What is LangChain4j?");

        assertThat(requestBody.get())
                .contains("\"include_domains\":[\"github.com\"]")
                .contains("\"exclude_domains\":[\"example.com\"]");
    }

    @Test
    void should_pass_max_results_through_without_clamping() {
        OctenWebSearchEngine engine = engineBuilder().build();

        engine.search(WebSearchRequest.from("What is LangChain4j?", 101));
        assertThat(requestBody.get()).contains("\"count\":101");

        engine.search(WebSearchRequest.from("What is LangChain4j?", 0));
        assertThat(requestBody.get()).contains("\"count\":0");
    }

    @Test
    void should_surface_octen_message_on_invalid_params() {
        responseStatus = 400;
        // body of a /search request with count 101
        responseBody = "{\"code\":400,\"msg\":\"Invalid params. Param count must be at most 100\","
                + "\"request_id\":\"20261130032526709JEWLXRO2ZF\"}";

        assertThatThrownBy(() -> engineBuilder().build().search(WebSearchRequest.from("x", 101)))
                .isInstanceOf(HttpException.class)
                .hasMessageContaining("Param count must be at most 100")
                .satisfies(e -> assertThat(((HttpException) e).statusCode()).isEqualTo(400));
    }

    @Test
    void should_map_authors_to_metadata() {
        responseBody = "{\"code\": 0, \"request_id\": \"r\", \"data\": {\"results\": ["
                + "{\"title\": \"Artificial intelligence (AI)\", \"url\": \"https://www.britannica.com/technology/artificial-intelligence\","
                + " \"highlight\": \"Artificial intelligence\", \"full_content\": \"\","
                + " \"authors\": \"B.J. Copeland\", \"time_published\": \"2026-11-18T08:20:00Z\"}]}}";

        List<WebSearchOrganicResult> results =
                engineBuilder().build().search("What is AI?").results();

        assertThat(results.get(0).metadata())
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("authors", "B.J. Copeland", "time_published", "2026-11-18T08:20:00Z"));
    }

    @Test
    void should_fail_on_unexpected_response() {
        responseBody = "{}";

        assertThatThrownBy(() -> engineBuilder().build().search("What is LangChain4j?"))
                .isInstanceOf(LangChain4jException.class)
                .hasMessageContaining("unexpected response");
    }

    @Test
    void should_fail_when_data_is_missing() {
        responseBody = "{\"code\": 0, \"msg\": \"success\", \"request_id\": \"r-2\"}";

        assertThatThrownBy(() -> engineBuilder().build().search("What is LangChain4j?"))
                .isInstanceOf(LangChain4jException.class)
                .hasMessageContaining("unexpected response")
                .hasMessageContaining("r-2");
    }

    @Test
    void searchAsync_should_fail_on_http_error() {
        responseStatus = 401;
        // body of a /search request with an invalid key
        responseBody = "{\"code\":401,\"msg\":\"Invalid API Key.\",\"request_id\":\"20261130032527342OAJ073GLHH\"}";

        assertThatThrownBy(() -> engineBuilder()
                        .build()
                        .searchAsync(WebSearchRequest.from("What is LangChain4j?"))
                        .get(5, SECONDS))
                .hasRootCauseInstanceOf(HttpException.class)
                .hasMessageContaining("Invalid API Key.");
    }

    @Test
    void searchAsync_should_fail_when_code_is_not_zero() {
        responseBody = "{\"code\": 1001, \"msg\": \"some error\", \"request_id\": \"r-1\"}";

        assertThatThrownBy(() -> engineBuilder()
                        .build()
                        .searchAsync(WebSearchRequest.from("What is LangChain4j?"))
                        .get(5, SECONDS))
                .hasRootCauseInstanceOf(LangChain4jException.class)
                .hasMessageContaining("code 1001");
    }
}
