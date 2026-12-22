package dev.langchain4j.community.web.search.tinyfish;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class TinyFishWebSearchEngineTest {

    // Shape of a search response: one web result, one news result, one paper, and two entries to skip
    private static final String SEARCH_RESPONSE = "{"
            + "\"query\": \"What is LangChain4j?\","
            + "\"results\": ["
            + "  {\"position\": 1, \"site_name\": \"docs.langchain4j.dev\", \"title\": \"Introduction | LangChain4j\","
            + "   \"snippet\": \"The goal of LangChain4j is to simplify integrating LLMs into Java applications.\","
            + "   \"url\": \"https://docs.langchain4j.dev/intro/\"},"
            + "  {\"position\": 2, \"site_name\": \"example.com\", \"title\": \"No URL\", \"snippet\": \"skipped\","
            + "   \"url\": \"\"},"
            + "  {\"position\": 3, \"site_name\": \"example.com\", \"title\": \" \","
            + "   \"url\": \"https://example.com/no-title\"},"
            + "  {\"position\": 4, \"site_name\": \"infoq.com\", \"title\": \"LangChain4j 1.0 released\","
            + "   \"snippet\": \"News\", \"url\": \"https://www.infoq.com/news/langchain4j\","
            + "   \"date\": \"2026-05-12\", \"publisher\": \"InfoQ\"},"
            + "  {\"position\": 5, \"site_name\": \"arxiv.org\", \"title\": \"Agents in Java\", \"snippet\": \"Paper\","
            + "   \"url\": \"https://arxiv.org/abs/2601.00001\", \"authors\": [\"A. Author\", \"B. Author\"],"
            + "   \"venue\": \"arXiv\", \"year\": 2026, \"cited_by_count\": 7,"
            + "   \"pdf_url\": \"https://arxiv.org/pdf/2601.00001\"}"
            + "],"
            + "\"total_results\": 5, \"page\": 0}";

    private static final String FETCH_RESPONSE = "{"
            + "\"results\": [{\"url\": \"https://docs.langchain4j.dev/intro/\","
            + "  \"final_url\": \"https://docs.langchain4j.dev/intro/\", \"title\": \"Introduction\","
            + "  \"text\": \"# Introduction\\nLangChain4j is a Java library.\", \"format\": \"markdown\"}],"
            + "\"errors\": [{\"url\": \"https://www.infoq.com/news/langchain4j\", \"error\": \"page_not_found\"}]"
            + "}";

    private HttpServer server;
    private volatile int searchStatus = 200;
    private volatile String searchBody = SEARCH_RESPONSE;
    private volatile int fetchStatus = 200;
    private final AtomicReference<String> searchMethod = new AtomicReference<>();
    private final AtomicReference<String> searchApiKey = new AtomicReference<>();
    private final AtomicReference<String> searchClientName = new AtomicReference<>();
    private final AtomicReference<Map<String, String>> searchParams = new AtomicReference<>();
    private final AtomicReference<String> fetchBody = new AtomicReference<>();
    private final AtomicReference<String> fetchApiKey = new AtomicReference<>();
    private final AtomicReference<String> fetchClientName = new AtomicReference<>();
    private final AtomicInteger fetchCalls = new AtomicInteger();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/search", exchange -> {
            searchMethod.set(exchange.getRequestMethod());
            searchApiKey.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
            searchClientName.set(exchange.getRequestHeaders().getFirst("X-TF-Client-Name"));
            searchParams.set(parseQuery(exchange.getRequestURI().getRawQuery()));
            respond(exchange, searchStatus, searchBody);
        });
        server.createContext("/fetch", exchange -> {
            fetchCalls.incrementAndGet();
            fetchApiKey.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
            fetchClientName.set(exchange.getRequestHeaders().getFirst("X-TF-Client-Name"));
            fetchBody.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
            respond(exchange, fetchStatus, FETCH_RESPONSE);
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery == null) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            String[] parts = pair.split("=", 2);
            params.put(URLDecoder.decode(parts[0], UTF_8), parts.length > 1 ? URLDecoder.decode(parts[1], UTF_8) : "");
        }
        return params;
    }

    private TinyFishWebSearchEngine.Builder engineBuilder() {
        String base = "http://localhost:" + server.getAddress().getPort();
        return TinyFishWebSearchEngine.builder()
                .apiKey("test-key")
                .searchUrl(base + "/search")
                .fetchUrl(base + "/fetch");
    }

    @Test
    void should_send_get_request_with_api_key_header() {
        engineBuilder().build().search("What is LangChain4j?");

        assertThat(searchMethod.get()).isEqualTo("GET");
        assertThat(searchApiKey.get()).isEqualTo("test-key");
        assertThat(searchClientName.get()).isEqualTo("langchain4j-community");
        assertThat(searchParams.get()).containsExactly(Map.entry("query", "What is LangChain4j?"));
        assertThat(fetchCalls.get()).isZero();
    }

    @Test
    void should_require_api_key() {
        assertThatThrownBy(() -> TinyFishWebSearchEngine.builder().build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("apiKey");
        assertThatThrownBy(() -> TinyFishWebSearchEngine.withApiKey(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("apiKey");
    }

    @Test
    void builder_toString_should_mask_api_key() {
        assertThat(TinyFishWebSearchEngine.builder().apiKey("secret-api-key").toString())
                .doesNotContain("secret-api-key")
                .contains("apiKey=********");
        assertThat(TinyFishWebSearchEngine.builder().toString()).contains("apiKey=null");
    }

    @Test
    void should_map_request_fields_and_builder_options() {
        TinyFishWebSearchEngine engine = engineBuilder()
                .domainType("news")
                .includeDomains(List.of("docs.langchain4j.dev", " github.com "))
                .excludeDomains(List.of("pinterest.com"))
                .recencyMinutes(1440)
                .build();

        engine.search(WebSearchRequest.builder()
                .searchTerms("LangChain4j release")
                .geoLocation("DE")
                .language("de")
                .startPage(3)
                .safeSearch(true)
                .build());

        assertThat(searchParams.get())
                .containsExactly(
                        Map.entry("query", "LangChain4j release"),
                        Map.entry("location", "DE"),
                        Map.entry("language", "de"),
                        Map.entry("domain_type", "news"),
                        Map.entry("include_domains", "docs.langchain4j.dev,github.com"),
                        Map.entry("exclude_domains", "pinterest.com"),
                        Map.entry("recency_minutes", "1440"),
                        Map.entry("page", "2"));
    }

    @Test
    void should_send_date_window() {
        engineBuilder().afterDate("2026-01-01").beforeDate("2026-06-30").build().search("LangChain4j");

        assertThat(searchParams.get())
                .containsEntry("after_date", "2026-01-01")
                .containsEntry("before_date", "2026-06-30")
                .doesNotContainKey("recency_minutes");
    }

    @Test
    void should_validate_builder_values_at_build_time() {
        assertThatThrownBy(() -> engineBuilder().domainType("images").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("domainType");
        assertThatThrownBy(() -> engineBuilder().recencyMinutes(0).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recencyMinutes");
        assertThatThrownBy(() -> engineBuilder().recencyMinutes(5_256_001).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("recencyMinutes");
        assertThatThrownBy(() -> engineBuilder()
                        .recencyMinutes(60)
                        .afterDate("2026-01-01")
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot be combined");
        assertThatThrownBy(() -> engineBuilder()
                        .domainType("research_paper")
                        .afterDate("2026-01-01")
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("research_paper");
        assertThatThrownBy(() -> engineBuilder().afterDate("01/02/2026").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("afterDate");
        assertThatThrownBy(() -> engineBuilder()
                        .afterDate("2026-06-30")
                        .beforeDate("2026-01-01")
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("afterDate");
        assertThatThrownBy(() -> engineBuilder()
                        .excludeDomains(List.of("https://pinterest.com/pin"))
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("excludeDomains");
        assertThatThrownBy(() ->
                        engineBuilder().includeDomains(List.of("a.com,b.com")).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("includeDomains");
        assertThatThrownBy(() -> engineBuilder().searchUrl(" ").build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("searchUrl");
    }

    @Test
    void should_reject_too_many_domain_characters() {
        List<String> many = java.util.stream.IntStream.range(0, 80)
                .mapToObj(i -> "domain-number-" + i + ".com")
                .toList();

        assertThatThrownBy(() -> engineBuilder().excludeDomains(many).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1000");
    }

    @Test
    void should_reject_invalid_requests_before_calling_the_api() {
        TinyFishWebSearchEngine engine = engineBuilder().build();

        assertThatThrownBy(() -> engine.search(WebSearchRequest.builder()
                        .searchTerms("q")
                        .maxResults(0)
                        .build()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxResults");
        assertThatThrownBy(() -> engine.search(WebSearchRequest.builder()
                        .searchTerms("q")
                        .startPage(12)
                        .build()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("startPage");
        assertThatThrownBy(() -> engine.search("x".repeat(2001)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("2000");
        assertThat(searchParams.get()).isNull();
    }

    @Test
    void should_map_response() {
        WebSearchResults webSearchResults = engineBuilder().build().search("What is LangChain4j?");

        assertThat(webSearchResults.searchInformation().totalResults()).isEqualTo(3L);
        List<WebSearchOrganicResult> results = webSearchResults.results();
        assertThat(results).hasSize(3);

        WebSearchOrganicResult first = results.get(0);
        assertThat(first.title()).isEqualTo("Introduction | LangChain4j");
        assertThat(first.url()).isEqualTo(URI.create("https://docs.langchain4j.dev/intro/"));
        assertThat(first.snippet())
                .isEqualTo("The goal of LangChain4j is to simplify integrating LLMs into Java applications.");
        assertThat(first.content()).isNull();
        assertThat(first.metadata())
                .containsExactly(Map.entry("position", "1"), Map.entry("site_name", "docs.langchain4j.dev"));

        assertThat(results.get(1).metadata())
                .containsEntry("position", "2")
                .containsEntry("date", "2026-05-12")
                .containsEntry("publisher", "InfoQ");

        assertThat(results.get(2).metadata())
                .containsEntry("position", "3")
                .containsEntry("authors", "A. Author, B. Author")
                .containsEntry("venue", "arXiv")
                .containsEntry("year", "2026")
                .containsEntry("cited_by_count", "7")
                .containsEntry("pdf_url", "https://arxiv.org/pdf/2601.00001");
    }

    @Test
    void should_return_at_most_max_results() {
        WebSearchResults webSearchResults = engineBuilder()
                .build()
                .search(WebSearchRequest.builder()
                        .searchTerms("What is LangChain4j?")
                        .maxResults(2)
                        .build());

        assertThat(webSearchResults.results()).hasSize(2);
        assertThat(searchParams.get()).doesNotContainKey("max_results");
    }

    @Test
    void should_fill_content_from_fetch_when_enabled() {
        WebSearchResults webSearchResults =
                engineBuilder().fetchContent(true).build().search("What is LangChain4j?");

        assertThat(fetchCalls.get()).isEqualTo(1);
        assertThat(fetchApiKey.get()).isEqualTo("test-key");
        assertThat(fetchClientName.get()).isEqualTo("langchain4j-community");
        assertThat(fetchBody.get())
                .isEqualTo("{\"urls\":[\"https://docs.langchain4j.dev/intro/\","
                        + "\"https://www.infoq.com/news/langchain4j\",\"https://arxiv.org/abs/2601.00001\"],"
                        + "\"format\":\"markdown\",\"per_url_timeout_ms\":60000}");

        List<WebSearchOrganicResult> results = webSearchResults.results();
        assertThat(results.get(0).content()).isEqualTo("# Introduction\nLangChain4j is a Java library.");
        // reported in errors[] or missing from the response: no content
        assertThat(results.get(1).content()).isNull();
        assertThat(results.get(2).content()).isNull();
    }

    @Test
    void should_return_results_without_content_when_fetch_fails() throws Exception {
        fetchStatus = 503;
        TinyFishWebSearchEngine engine = engineBuilder().fetchContent(true).build();
        WebSearchRequest request = WebSearchRequest.from("What is LangChain4j?");

        WebSearchResults blocking = engine.search(request);
        WebSearchResults async = engine.searchAsync(request).get(5, SECONDS);

        assertThat(fetchCalls.get()).isEqualTo(2);
        assertThat(blocking.results()).hasSize(3).allMatch(result -> result.content() == null);
        assertThat(async.results()).isEqualTo(blocking.results());
    }

    @Test
    void should_not_call_fetch_without_results() {
        searchBody = "{\"query\": \"q\", \"results\": [], \"total_results\": 0, \"page\": 0}";

        WebSearchResults webSearchResults =
                engineBuilder().fetchContent(true).build().search("q");

        assertThat(webSearchResults.results()).isEmpty();
        assertThat(fetchCalls.get()).isZero();
    }

    @Test
    void should_fail_on_http_error() {
        searchStatus = 401;
        searchBody = "{\"error\": {\"code\": \"UNAUTHORIZED\", \"message\": \"Invalid API key\"}}";

        assertThatThrownBy(() -> engineBuilder().build().search("What is LangChain4j?"))
                .isInstanceOf(HttpException.class)
                .hasMessageContaining("Invalid API key");
    }

    @Test
    void should_handle_response_without_results() {
        TinyFishSearchResponse response =
                TinyFishJsonUtils.fromJson("{\"query\": \"q\"}", TinyFishSearchResponse.class);

        assertThat(TinyFishWebSearchEngine.toWebSearchResults(response).results())
                .isEmpty();
    }

    @Test
    void searchAsync_should_return_the_same_results_as_the_blocking_search() throws Exception {
        TinyFishWebSearchEngine engine = engineBuilder().fetchContent(true).build();
        WebSearchRequest request = WebSearchRequest.from("What is LangChain4j?");

        WebSearchResults async = engine.searchAsync(request).get(5, SECONDS);

        assertThat(async.results()).isEqualTo(engine.search(request).results());
        assertThat(async.results().get(0).content()).isNotNull();
    }

    @Test
    void searchAsync_should_not_throw_on_an_invalid_request() {
        WebSearchRequest request =
                WebSearchRequest.builder().searchTerms("q").startPage(99).build();

        assertThat(engineBuilder().build().searchAsync(request))
                .failsWithin(5, SECONDS)
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void searchAsync_should_fail_on_http_error() {
        searchStatus = 401;

        assertThat(engineBuilder().build().searchAsync(WebSearchRequest.from("q")))
                .failsWithin(5, SECONDS)
                .withThrowableOfType(ExecutionException.class)
                .withCauseInstanceOf(HttpException.class);
    }

    @Test
    @Timeout(20)
    void searchAsync_cancellation_aborts_the_in_flight_search_call() throws Exception {
        assertCancellationAbortsTheCall(silentUrl -> engineBuilder().searchUrl(silentUrl));
    }

    @Test
    @Timeout(20)
    void searchAsync_cancellation_aborts_the_in_flight_fetch_call() throws Exception {
        assertCancellationAbortsTheCall(
                silentUrl -> engineBuilder().fetchContent(true).fetchUrl(silentUrl));
    }

    private static void assertCancellationAbortsTheCall(Function<String, TinyFishWebSearchEngine.Builder> builder)
            throws Exception {
        try (ServerSocket silentServer = new ServerSocket(0)) {
            CountDownLatch accepted = new CountDownLatch(1);
            CompletableFuture<Boolean> clientDisconnected = new CompletableFuture<>();

            Thread serverThread = new Thread(() -> {
                try (Socket socket = silentServer.accept()) {
                    accepted.countDown();
                    InputStream in = socket.getInputStream();
                    byte[] buffer = new byte[1024];
                    while (in.read(buffer) != -1) {
                        // drain until the cancelled call closes the socket
                    }
                    clientDisconnected.complete(true);
                } catch (IOException e) {
                    clientDisconnected.complete(true); // a socket reset also means the client aborted
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            TinyFishWebSearchEngine engine = builder.apply("http://localhost:" + silentServer.getLocalPort() + "/")
                    .build();

            CompletableFuture<WebSearchResults> future =
                    engine.searchAsync(WebSearchRequest.from("What is LangChain4j?"));

            assertThat(accepted.await(5, SECONDS)).isTrue();
            assertThat(future).isNotDone();

            future.cancel(true);

            assertThat(clientDisconnected.get(5, SECONDS)).isTrue();
        }
    }
}
