package dev.langchain4j.community.web.search.octen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchEngineIT;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "OCTEN_API_KEY", matches = ".+")
class OctenWebSearchEngineIT extends WebSearchEngineIT {

    private static final int MAX_RESULTS = 3;
    private static final String OCTEN_API_KEY = System.getenv("OCTEN_API_KEY");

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
        assertThat(results.results()).allMatch(result -> isGitHub(result.url()));
    }

    @Test
    void should_accept_all_options() {
        WebSearchResults results = OctenWebSearchEngine.builder()
                .apiKey(OCTEN_API_KEY)
                .resultType("dynamic")
                .timeRange("week")
                .excludeDomains(List.of("github.com"))
                .timeout(Duration.ofSeconds(60))
                .build()
                .search(WebSearchRequest.builder()
                        .searchTerms("LangChain4j")
                        .maxResults(MAX_RESULTS)
                        .language("en")
                        .safeSearch(false)
                        .build());

        // Dynamic mode may return fewer results, or none, so only check what came back.
        assertThat(results.results()).hasSizeLessThanOrEqualTo(MAX_RESULTS);
        assertThat(results.results()).noneMatch(result -> isGitHub(result.url()));
    }

    @Test
    void should_apply_exclude_domains() {
        WebSearchRequest request = WebSearchRequest.from("LangChain4j GitHub repository", 10);
        // The control must contain github.com, or the exclusion below proves nothing.
        assumeTrue(webSearchEngine.search(request).results().stream().anyMatch(result -> isGitHub(result.url())));

        WebSearchResults results = OctenWebSearchEngine.builder()
                .apiKey(OCTEN_API_KEY)
                .excludeDomains(List.of("github.com"))
                .timeout(Duration.ofSeconds(60))
                .build()
                .search(request);

        assertThat(results.results()).isNotEmpty().noneMatch(result -> isGitHub(result.url()));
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

    // Exact domain or subdomain, so that a host such as notgithub.com does not count as GitHub.
    private static boolean isGitHub(URI url) {
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        return host.equals("github.com") || host.endsWith(".github.com");
    }

    @Override
    protected WebSearchEngine searchEngine() {
        return webSearchEngine;
    }
}
