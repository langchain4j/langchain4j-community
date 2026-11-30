package dev.langchain4j.community.web.search.octen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchEngineIT;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class OctenWebSearchEngineIT extends WebSearchEngineIT {

    private static final int MAX_RESULTS = 3;
    private static final String OCTEN_API_KEY = System.getenv("OCTEN_API_KEY");

    @BeforeAll
    static void checkApiKey() {
        Assumptions.assumeTrue(
                OCTEN_API_KEY != null && !OCTEN_API_KEY.isBlank(),
                "Skipping Octen integration tests: OCTEN_API_KEY is not set");
    }

    private final WebSearchEngine webSearchEngine = OctenWebSearchEngine.builder()
            .apiKey(OCTEN_API_KEY)
            .timeout(Duration.ofSeconds(60))
            .build();

    @Test
    void should_return_results_with_request_id() {
        WebSearchResults results = webSearchEngine.search(WebSearchRequest.builder()
                .searchTerms("What is LangChain4j?")
                .maxResults(MAX_RESULTS)
                .build());

        List<WebSearchOrganicResult> organicResults = results.results();
        assertThat(organicResults).isNotEmpty().hasSizeLessThanOrEqualTo(MAX_RESULTS);
        organicResults.forEach(result -> {
            assertThat(result.title()).isNotBlank();
            assertThat(result.url()).isNotNull();
        });
        assertThat(results.searchInformation().metadata()).containsKey("request_id");
    }

    @Test
    void should_search_with_full_content() {
        WebSearchResults results = OctenWebSearchEngine.builder()
                .apiKey(OCTEN_API_KEY)
                .includeFullContent(true)
                .timeout(Duration.ofSeconds(60))
                .build()
                .search(WebSearchRequest.builder()
                        .searchTerms("LangChain4j documentation")
                        .maxResults(1)
                        .build());

        assertThat(results.results()).isNotEmpty();
        assertThat(results.results().get(0).content()).isNotBlank();
    }

    @Test
    void should_apply_include_domains() {
        WebSearchResults results = OctenWebSearchEngine.builder()
                .apiKey(OCTEN_API_KEY)
                .includeDomains(List.of("github.com"))
                .timeout(Duration.ofSeconds(60))
                .build()
                .search(WebSearchRequest.from("LangChain4j", MAX_RESULTS));

        assertThat(results.results()).isNotEmpty();
        results.results().forEach(result -> assertThat(result.url().getHost()).endsWith("github.com"));
    }

    @Test
    void should_reject_max_results_above_limit() {
        assertThatThrownBy(() -> webSearchEngine.search(WebSearchRequest.from("LangChain4j", 101)))
                .isInstanceOf(HttpException.class)
                .satisfies(e -> assertThat(((HttpException) e).statusCode()).isEqualTo(400));
    }

    @Test
    void search_async_should_return_results() throws Exception {
        WebSearchResults results = webSearchEngine
                .searchAsync(WebSearchRequest.from("LangChain4j"))
                .get(60, TimeUnit.SECONDS);

        assertThat(results.results()).isNotEmpty();
    }

    @Override
    protected WebSearchEngine searchEngine() {
        return webSearchEngine;
    }
}
