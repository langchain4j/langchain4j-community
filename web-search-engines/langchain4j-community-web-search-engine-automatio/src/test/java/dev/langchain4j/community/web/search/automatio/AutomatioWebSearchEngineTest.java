package dev.langchain4j.community.web.search.automatio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AutomatioWebSearchEngineTest {

    private static final String TWO_RESULTS = """
            {"success":true,"data":{"total_results":3,"results":[
              {"title":"First","url":"https://a.example/x","description":"One","content":"","date":"2026-12-01"},
              {"title":"No address","url":""},
              {"title":"Second","url":"https://b.example/y"}]},"creditsUsed":1}""";

    private HttpServer server;
    private int status = 200;
    private String answer = TWO_RESULTS;
    private String path;
    private String authorization;
    private String body;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path = exchange.getRequestURI().getPath();
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private AutomatioWebSearchEngine engine() {
        return AutomatioWebSearchEngine.builder()
                .baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1/")
                .apiKey("test-key")
                .build();
    }

    @Test
    void should_send_only_what_was_asked() {
        engine().search("langchain4j");

        assertThat(path).isEqualTo("/api/v1/tools/web_search");
        assertThat(authorization).isEqualTo("Bearer test-key");
        assertThat(body).isEqualToIgnoringWhitespace("{\"query\":\"langchain4j\"}");
    }

    @Test
    void should_send_language_and_country() {
        engine().search(request().language("de").geoLocation("at").build());

        assertThat(body)
                .contains("\"language\"", "\"de\"", "\"country\"", "\"at\"")
                .doesNotContain("location");
    }

    @Test
    void should_map_results_and_skip_those_without_an_address() {
        var results = engine().search("langchain4j").results();

        assertThat(results)
                .extracting(WebSearchOrganicResult::title, WebSearchOrganicResult::url, WebSearchOrganicResult::snippet)
                .containsExactly(
                        tuple("First", URI.create("https://a.example/x"), "One"),
                        tuple("Second", URI.create("https://b.example/y"), null));
        assertThat(results.get(0).metadata()).containsEntry("date", "2026-12-01");
        assertThat(results.get(0).content()).isNull();
        assertThat(results.get(1).metadata()).isEmpty();
    }

    @Test
    void should_shorten_the_list_to_max_results() {
        assertThat(engine().search(request().maxResults(1).build()).results()).hasSize(1);
        assertThatThrownBy(() -> engine().search(request().maxResults(0).build()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxResults");
    }

    @Test
    void should_search_asynchronously() {
        assertThat(engine().searchAsync(request().build()).join().results()).hasSize(2);
    }

    @Test
    void should_return_an_empty_list_when_nothing_was_found() {
        answer = "{\"success\":true,\"data\":{\"results\":[]}}";

        assertThat(engine().search("langchain4j").results()).isEmpty();
    }

    @Test
    void should_fail_with_the_reason_of_the_api() {
        answer = "{\"success\":false,\"error\":\"The search is down.\"}";
        assertThatThrownBy(() -> engine().search("langchain4j")).hasMessageContaining("The search is down.");

        status = 402;
        answer = "{\"error\":\"No credits left.\"}";
        assertThatThrownBy(() -> engine().search("langchain4j"))
                .isInstanceOf(HttpException.class)
                .hasMessageContaining("No credits left.");
    }

    @Test
    void should_need_an_api_key() {
        assertThatThrownBy(() -> AutomatioWebSearchEngine.withApiKey(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("apiKey");
    }

    private static WebSearchRequest.Builder request() {
        return WebSearchRequest.builder().searchTerms("langchain4j");
    }
}
