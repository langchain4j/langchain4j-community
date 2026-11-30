package dev.langchain4j.community.web.search.octen;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.internal.SecretMasking;
import dev.langchain4j.web.search.WebSearchRequest;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
            + "     \"time_last_crawled\": \"2026-11-26T16:06:37Z\", \"favicon\": \"https://github.com/fluidicon.png\"}"
            + "  ]"
            + "},"
            + "\"meta\": {\"usage\": {\"num_search_queries\": 1, \"full_content_extra_count\": 0},"
            + "  \"latency\": 112, \"result_type\": \"standard\", \"warning\": \"\"}"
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
    void builder_toString_should_mask_api_key() {
        assertThat(OctenWebSearchEngine.builder().apiKey("secret-api-key").toString())
                .doesNotContain("secret-api-key")
                .contains("apiKey=********");
        assertThat(OctenWebSearchEngine.builder().toString()).contains("apiKey=null");
    }

    @Test
    void x_api_key_header_is_masked_in_logs() {
        assertThat(SecretMasking.isSecretName("x-api-key")).isTrue();
    }

    @Test
    void should_send_minimal_request() {
        engineBuilder().build().search("What is LangChain4j?");

        assertThat(requestPath.get()).isEqualTo("/search");
        assertThat(requestApiKey.get()).isEqualTo("test-key");
        assertThat(requestBody.get())
                .contains("\"query\":\"What is LangChain4j?\"")
                .contains("\"safesearch\":\"strict\"")
                .doesNotContain("count")
                .doesNotContain("language")
                .doesNotContain("result_type")
                .doesNotContain("time_range")
                .doesNotContain("include_domains")
                .doesNotContain("exclude_domains")
                .doesNotContain("full_content")
                .doesNotContain("test-key");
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

        assertThat(requestBody.get())
                .doesNotContain("Germany")
                .doesNotContain("page")
                .doesNotContain("index")
                .doesNotContain("foo");
    }
}
