package dev.langchain4j.community.web.search.tinyfish;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchEngineIT;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "TINYFISH_API_KEY", matches = ".+")
class TinyFishWebSearchEngineIT extends WebSearchEngineIT {

    private static final int MAX_RESULTS = 3;

    WebSearchEngine webSearchEngine = TinyFishWebSearchEngine.withApiKey(System.getenv("TINYFISH_API_KEY"));

    @Test
    void should_return_position_and_site_name_metadata() {

        // given
        WebSearchRequest request = WebSearchRequest.builder()
                .searchTerms("What is LangChain4j?")
                .maxResults(MAX_RESULTS)
                .build();

        // when
        WebSearchResults webSearchResults = webSearchEngine.search(request);

        // then
        List<WebSearchOrganicResult> results = webSearchResults.results();
        assertThat(results).isNotEmpty().hasSizeLessThanOrEqualTo(MAX_RESULTS);
        results.forEach(result -> assertThat(result.metadata()).containsKeys("position", "site_name"));
    }

    @Test
    void should_restrict_results_to_included_domains() {

        // given
        WebSearchEngine engine = TinyFishWebSearchEngine.builder()
                .apiKey(System.getenv("TINYFISH_API_KEY"))
                .includeDomains(List.of("docs.langchain4j.dev"))
                .build();

        // when
        WebSearchResults webSearchResults = engine.search("web search engine");

        // then
        assertThat(webSearchResults.results())
                .isNotEmpty()
                .allSatisfy(result -> assertThat(result.url().getHost()).endsWith("langchain4j.dev"));
    }

    @Test
    void should_fetch_page_content() {

        // given
        WebSearchEngine engine = TinyFishWebSearchEngine.builder()
                .apiKey(System.getenv("TINYFISH_API_KEY"))
                .fetchContent(true)
                .build();

        // when
        WebSearchResults webSearchResults = engine.search(WebSearchRequest.builder()
                .searchTerms("LangChain4j introduction")
                .maxResults(2)
                .build());

        // then
        assertThat(webSearchResults.results())
                .isNotEmpty()
                .anySatisfy(result -> assertThat(result.content()).isNotBlank());
    }

    @Test
    void searchAsync_should_return_results() throws Exception {

        // given
        WebSearchRequest request = WebSearchRequest.builder()
                .searchTerms("What is LangChain4j?")
                .maxResults(MAX_RESULTS)
                .build();

        // when
        WebSearchResults webSearchResults = webSearchEngine.searchAsync(request).get(60, TimeUnit.SECONDS);

        // then
        assertThat(webSearchResults.results()).isNotEmpty().hasSizeLessThanOrEqualTo(MAX_RESULTS);
    }

    @Override
    protected WebSearchEngine searchEngine() {
        return webSearchEngine;
    }
}
