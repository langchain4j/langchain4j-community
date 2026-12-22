package dev.langchain4j.community.web.search.tinyfish;

import static dev.langchain4j.internal.CompletableFutureUtils.failOnThrow;
import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.Utils.isNullOrBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static java.time.Duration.ofSeconds;

import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.internal.UriUtils;
import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchInformationResult;
import dev.langchain4j.web.search.WebSearchOrganicResult;
import dev.langchain4j.web.search.WebSearchRequest;
import dev.langchain4j.web.search.WebSearchResults;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Represents TinyFish Search as a {@code WebSearchEngine}.
 * See more details <a href="https://docs.tinyfish.ai/tinysearch/api/search">here</a>.
 * <br>
 * Requests go to {@code GET https://api.search.tinyfish.ai} with the API key in the {@code X-API-Key} header.
 * Each result carries its title, URL and snippet, its rank in the {@code position} metadata entry, the
 * {@code site_name}, and, when TinyFish returns them, {@code date} and {@code publisher} (news) or
 * {@code authors}, {@code venue}, {@code year}, {@code cited_by_count} and {@code pdf_url} (research papers).
 * <br>
 * Request mapping:
 * <ul>
 *     <li>{@link WebSearchRequest#geoLocation()} is sent as {@code location}, a country code such as {@code "US"}.</li>
 *     <li>{@link WebSearchRequest#language()} is sent as {@code language}, a language code such as {@code "en"}.</li>
 *     <li>{@link WebSearchRequest#startPage()} (1-based) is sent as {@code page} (0-based), so pages 1 to 11.</li>
 *     <li>{@link WebSearchRequest#maxResults()} has no API counterpart: a page holds up to 10 results, and the
 *     engine returns at most {@code maxResults} of them.</li>
 *     <li>{@link WebSearchRequest#safeSearch()} and {@link WebSearchRequest#startIndex()} are not supported by
 *     TinyFish Search and are ignored.</li>
 * </ul>
 * When {@link Builder#fetchContent(Boolean)} is {@code true}, the engine also reads every result page with
 * <a href="https://docs.tinyfish.ai/tinyfetch/api/fetch">TinyFish Fetch</a>, which renders pages in a real browser
 * when they need JavaScript, and puts the Markdown in {@link WebSearchOrganicResult#content()}.
 * A page that could not be read keeps {@code content} {@code null}. If the whole Fetch call fails, the search
 * results are still returned, without content, and the failure is logged.
 */
public class TinyFishWebSearchEngine implements WebSearchEngine {

    private static final Logger log = LoggerFactory.getLogger(TinyFishWebSearchEngine.class);

    private static final String DEFAULT_SEARCH_URL = "https://api.search.tinyfish.ai";
    private static final String DEFAULT_FETCH_URL = "https://api.fetch.tinyfish.ai";
    private static final Duration DEFAULT_TIMEOUT = ofSeconds(30);
    private static final Duration DEFAULT_FETCH_TIMEOUT = ofSeconds(120);
    private static final int MAX_QUERY_LENGTH = 2000;
    private static final int MAX_PAGE = 10;
    private static final int MAX_RECENCY_MINUTES = 5_256_000;
    private static final int MAX_DOMAINS_LENGTH = 1000;
    private static final int MAX_FETCH_URLS = 10;
    private static final long MAX_PER_URL_TIMEOUT_MS = 110_000;
    private static final Set<String> DOMAIN_TYPES = Set.of("web", "news", "research_paper");

    private final TinyFishClient client;
    private final String domainType;
    private final String includeDomains;
    private final String excludeDomains;
    private final Integer recencyMinutes;
    private final String afterDate;
    private final String beforeDate;
    private final boolean fetchContent;
    private final long perUrlTimeoutMs;

    private TinyFishWebSearchEngine(Builder builder) {
        String apiKey = ensureNotBlank(builder.apiKey, "apiKey");
        if (builder.domainType != null && !DOMAIN_TYPES.contains(builder.domainType)) {
            throw new IllegalArgumentException(
                    "domainType must be \"web\", \"news\" or \"research_paper\", but is: " + builder.domainType);
        }
        if (builder.recencyMinutes != null
                && (builder.recencyMinutes < 1 || builder.recencyMinutes > MAX_RECENCY_MINUTES)) {
            throw new IllegalArgumentException("recencyMinutes must be between 1 and " + MAX_RECENCY_MINUTES
                    + ", but is: " + builder.recencyMinutes);
        }
        if (builder.recencyMinutes != null && (builder.afterDate != null || builder.beforeDate != null)) {
            throw new IllegalArgumentException("recencyMinutes cannot be combined with afterDate or beforeDate");
        }
        if ("research_paper".equals(builder.domainType)
                && (builder.recencyMinutes != null || builder.afterDate != null || builder.beforeDate != null)) {
            throw new IllegalArgumentException(
                    "recencyMinutes, afterDate and beforeDate are not supported for domainType \"research_paper\"");
        }
        LocalDate after = parseDate(builder.afterDate, "afterDate");
        LocalDate before = parseDate(builder.beforeDate, "beforeDate");
        if (after != null && before != null && after.isAfter(before)) {
            throw new IllegalArgumentException("afterDate must not be later than beforeDate");
        }
        this.includeDomains = joinDomains(builder.includeDomains, "includeDomains");
        this.excludeDomains = joinDomains(builder.excludeDomains, "excludeDomains");
        int domainsLength = (includeDomains == null ? 0 : includeDomains.length())
                + (excludeDomains == null ? 0 : excludeDomains.length());
        if (domainsLength > MAX_DOMAINS_LENGTH) {
            throw new IllegalArgumentException(
                    "includeDomains and excludeDomains together must be at most " + MAX_DOMAINS_LENGTH + " characters");
        }
        if (builder.searchUrl != null) {
            ensureNotBlank(builder.searchUrl, "searchUrl");
        }
        if (builder.fetchUrl != null) {
            ensureNotBlank(builder.fetchUrl, "fetchUrl");
        }
        Duration fetchTimeout = getOrDefault(builder.fetchTimeout, DEFAULT_FETCH_TIMEOUT);
        // half of the fetch timeout, so that one slow page does not cost the content of the others
        this.perUrlTimeoutMs = Math.max(1, Math.min(fetchTimeout.toMillis() / 2, MAX_PER_URL_TIMEOUT_MS));
        this.client = new TinyFishClient(
                builder.httpClientBuilder,
                getOrDefault(builder.searchUrl, DEFAULT_SEARCH_URL),
                getOrDefault(builder.fetchUrl, DEFAULT_FETCH_URL),
                apiKey,
                getOrDefault(builder.timeout, DEFAULT_TIMEOUT),
                fetchTimeout,
                builder.logRequests,
                builder.logResponses);
        this.domainType = builder.domainType;
        this.recencyMinutes = builder.recencyMinutes;
        this.afterDate = builder.afterDate;
        this.beforeDate = builder.beforeDate;
        this.fetchContent = Boolean.TRUE.equals(builder.fetchContent);
    }

    /**
     * Creates a new builder for {@link TinyFishWebSearchEngine}.
     *
     * @return {@link Builder}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a {@link TinyFishWebSearchEngine} with the given API key and default settings.
     *
     * @param apiKey TinyFish API key
     * @return {@link TinyFishWebSearchEngine}
     */
    public static TinyFishWebSearchEngine withApiKey(String apiKey) {
        return builder().apiKey(apiKey).build();
    }

    @Override
    public WebSearchResults search(WebSearchRequest webSearchRequest) {
        Map<String, String> params = toQueryParams(webSearchRequest);
        List<Hit> hits = toHits(client.search(params), webSearchRequest.maxResults());
        if (fetchContent && !hits.isEmpty()) {
            try {
                addContent(hits, client.fetch(toFetchRequest(hits)));
            } catch (RuntimeException e) {
                logFetchFailure(e);
            }
        }
        return toWebSearchResults(hits);
    }

    /**
     * Non-blocking counterpart of {@link #search(WebSearchRequest)}.
     * Cancelling the returned future aborts the in-flight call (best-effort).
     */
    @Override
    public CompletableFuture<WebSearchResults> searchAsync(WebSearchRequest webSearchRequest) {
        return failOnThrow(() -> {
            Map<String, String> params = toQueryParams(webSearchRequest);
            Integer maxResults = webSearchRequest.maxResults();
            CompletableFuture<TinyFishSearchResponse> searchFuture = client.searchAsync(params);
            CompletableFuture<WebSearchResults> result = new CompletableFuture<>();
            propagateCancellation(result, searchFuture);
            searchFuture
                    .thenCompose(response -> {
                        List<Hit> hits = toHits(response, maxResults);
                        if (!fetchContent || hits.isEmpty()) {
                            return CompletableFuture.completedFuture(toWebSearchResults(hits));
                        }
                        CompletableFuture<TinyFishFetchResponse> fetchFuture = client.fetchAsync(toFetchRequest(hits));
                        propagateCancellation(result, fetchFuture);
                        return fetchFuture.handle((fetched, error) -> {
                            if (error == null) {
                                addContent(hits, fetched);
                            } else if (!result.isCancelled()) {
                                logFetchFailure(error);
                            }
                            return toWebSearchResults(hits);
                        });
                    })
                    .whenComplete((results, error) -> {
                        if (error == null) {
                            result.complete(results);
                        } else {
                            result.completeExceptionally(error);
                        }
                    });
            return result;
        });
    }

    private static void logFetchFailure(Throwable error) {
        log.warn("TinyFish Fetch failed, returning the search results without page content", error);
    }

    private Map<String, String> toQueryParams(WebSearchRequest webSearchRequest) {
        String query = webSearchRequest.searchTerms();
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException(
                    "searchTerms must be at most " + MAX_QUERY_LENGTH + " characters, but is: " + query.length());
        }
        Integer maxResults = webSearchRequest.maxResults();
        if (maxResults != null && maxResults < 1) {
            throw new IllegalArgumentException("maxResults must be at least 1, but is: " + maxResults);
        }
        Integer startPage = webSearchRequest.startPage();
        if (startPage != null && (startPage < 1 || startPage > MAX_PAGE + 1)) {
            throw new IllegalArgumentException(
                    "startPage must be between 1 and " + (MAX_PAGE + 1) + ", but is: " + startPage);
        }

        Map<String, String> params = new LinkedHashMap<>();
        params.put("query", query);
        putIfPresent(params, "location", webSearchRequest.geoLocation());
        putIfPresent(params, "language", webSearchRequest.language());
        putIfPresent(params, "domain_type", domainType);
        putIfPresent(params, "include_domains", includeDomains);
        putIfPresent(params, "exclude_domains", excludeDomains);
        putIfPresent(params, "recency_minutes", recencyMinutes == null ? null : recencyMinutes.toString());
        putIfPresent(params, "after_date", afterDate);
        putIfPresent(params, "before_date", beforeDate);
        if (startPage != null && startPage > 1) {
            params.put("page", String.valueOf(startPage - 1));
        }
        return params;
    }

    private static void putIfPresent(Map<String, String> params, String name, String value) {
        if (!isNullOrBlank(value)) {
            params.put(name, value);
        }
    }

    private static List<Hit> toHits(TinyFishSearchResponse response, Integer maxResults) {
        List<Hit> hits = new ArrayList<>();
        if (response == null || response.getResults() == null) {
            return hits;
        }
        for (TinyFishSearchResult result : response.getResults()) {
            if (maxResults != null && hits.size() >= maxResults) {
                break;
            }
            URI url = isNullOrBlank(result.getUrl()) ? null : UriUtils.createUriSafely(result.getUrl());
            if (url == null || isNullOrBlank(result.getTitle())) {
                continue;
            }
            hits.add(new Hit(result, url, hits.size() + 1));
        }
        return hits;
    }

    private TinyFishFetchRequest toFetchRequest(List<Hit> hits) {
        List<String> urls = new ArrayList<>();
        for (Hit hit : hits) {
            String url = hit.url.toString();
            if (urls.size() < MAX_FETCH_URLS && !urls.contains(url)) {
                urls.add(url);
            }
        }
        return new TinyFishFetchRequest(urls, "markdown", perUrlTimeoutMs);
    }

    private static void addContent(List<Hit> hits, TinyFishFetchResponse response) {
        if (response == null || response.getResults() == null) {
            return;
        }
        Map<String, String> textByUrl = new HashMap<>();
        for (TinyFishFetchResponse.Page page : response.getResults()) {
            if (page.getUrl() != null && !isNullOrBlank(page.getText())) {
                textByUrl.put(page.getUrl(), page.getText());
            }
        }
        for (Hit hit : hits) {
            hit.content = textByUrl.get(hit.url.toString());
        }
    }

    static WebSearchResults toWebSearchResults(TinyFishSearchResponse response) {
        return toWebSearchResults(toHits(response, null));
    }

    private static WebSearchResults toWebSearchResults(List<Hit> hits) {
        List<WebSearchOrganicResult> results = new ArrayList<>();
        for (Hit hit : hits) {
            results.add(WebSearchOrganicResult.from(
                    hit.result.getTitle(), hit.url, hit.result.getSnippet(), hit.content, metadata(hit)));
        }
        return WebSearchResults.from(WebSearchInformationResult.from((long) results.size()), results);
    }

    private static Map<String, String> metadata(Hit hit) {
        TinyFishSearchResult result = hit.result;
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("position", String.valueOf(hit.position));
        putIfPresent(metadata, "site_name", result.getSiteName());
        putIfPresent(metadata, "date", result.getDate());
        putIfPresent(metadata, "publisher", result.getPublisher());
        if (result.getAuthors() != null && !result.getAuthors().isEmpty()) {
            metadata.put("authors", String.join(", ", result.getAuthors()));
        }
        putIfPresent(metadata, "venue", result.getVenue());
        putIfPresent(
                metadata,
                "year",
                result.getYear() == null ? null : result.getYear().toString());
        putIfPresent(
                metadata,
                "cited_by_count",
                result.getCitedByCount() == null
                        ? null
                        : result.getCitedByCount().toString());
        putIfPresent(metadata, "pdf_url", result.getPdfUrl());
        return metadata;
    }

    private static LocalDate parseDate(String value, String name) {
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(name + " must be a date in YYYY-MM-DD format, but is: " + value);
        }
    }

    private static String joinDomains(List<String> domains, String name) {
        if (domains == null || domains.isEmpty()) {
            return null;
        }
        List<String> cleaned = new ArrayList<>();
        for (String domain : domains) {
            if (isNullOrBlank(domain) || domain.contains("/") || domain.contains(",")) {
                throw new IllegalArgumentException(
                        name + " entries must be hosts such as \"example.com\" (no scheme, path or comma),"
                                + " but got: " + domain);
            }
            cleaned.add(domain.trim());
        }
        return String.join(",", cleaned);
    }

    private static class Hit {

        private final TinyFishSearchResult result;
        private final URI url;
        private final int position;
        private String content;

        private Hit(TinyFishSearchResult result, URI url, int position) {
            this.result = result;
            this.url = url;
            this.position = position;
        }
    }

    /**
     * Builder for new instances of {@link TinyFishWebSearchEngine}.
     */
    public static class Builder {
        private String apiKey;
        private String searchUrl;
        private String fetchUrl;
        private Duration timeout;
        private Duration fetchTimeout;
        private String domainType;
        private List<String> includeDomains;
        private List<String> excludeDomains;
        private Integer recencyMinutes;
        private String afterDate;
        private String beforeDate;
        private Boolean fetchContent;
        private HttpClientBuilder httpClientBuilder;
        private Boolean logRequests;
        private Boolean logResponses;

        Builder() {}

        /**
         * @param apiKey TinyFish API key (required), from <a href="https://agent.tinyfish.ai/api-keys">here</a>
         * @return {@link Builder}
         */
        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        /**
         * @param searchUrl URL of the TinyFish Search API, defaults to {@code https://api.search.tinyfish.ai}
         * @return {@link Builder}
         */
        public Builder searchUrl(String searchUrl) {
            this.searchUrl = searchUrl;
            return this;
        }

        /**
         * @param fetchUrl URL of the TinyFish Fetch API, defaults to {@code https://api.fetch.tinyfish.ai}.
         *                 Only used when {@link #fetchContent(Boolean)} is {@code true}.
         * @return {@link Builder}
         */
        public Builder fetchUrl(String fetchUrl) {
            this.fetchUrl = fetchUrl;
            return this;
        }

        /**
         * @param timeout connect and read timeout for search, defaults to 30 seconds
         * @return {@link Builder}
         */
        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /**
         * @param fetchTimeout read timeout for reading the result pages when {@link #fetchContent(Boolean)} is on,
         *                     defaults to 120 seconds, since pages that need JavaScript are rendered in a browser.
         *                     Each page gets half of it, so one slow page does not hold up the others.
         * @return {@link Builder}
         */
        public Builder fetchTimeout(Duration fetchTimeout) {
            this.fetchTimeout = fetchTimeout;
            return this;
        }

        /**
         * @param domainType {@code "web"} (TinyFish's default), {@code "news"} or {@code "research_paper"}
         *                   (checked at {@code build()}). Left out when {@code null}.
         * @return {@link Builder}
         */
        public Builder domainType(String domainType) {
            this.domainType = domainType;
            return this;
        }

        /**
         * @param includeDomains hosts to restrict results to, e.g. {@code "docs.langchain4j.dev"}
         * @return {@link Builder}
         */
        public Builder includeDomains(List<String> includeDomains) {
            this.includeDomains = includeDomains;
            return this;
        }

        /**
         * @param excludeDomains hosts never to return results from, e.g. {@code "pinterest.com"}
         * @return {@link Builder}
         */
        public Builder excludeDomains(List<String> excludeDomains) {
            this.excludeDomains = excludeDomains;
            return this;
        }

        /**
         * @param recencyMinutes only results published in the last N minutes, from 1 to 5256000 (10 years).
         *                       Cannot be combined with {@link #afterDate(String)} or {@link #beforeDate(String)}.
         * @return {@link Builder}
         */
        public Builder recencyMinutes(Integer recencyMinutes) {
            this.recencyMinutes = recencyMinutes;
            return this;
        }

        /**
         * @param afterDate only results published on or after this date, {@code YYYY-MM-DD}
         * @return {@link Builder}
         */
        public Builder afterDate(String afterDate) {
            this.afterDate = afterDate;
            return this;
        }

        /**
         * @param beforeDate only results published on or before this date, {@code YYYY-MM-DD}
         * @return {@link Builder}
         */
        public Builder beforeDate(String beforeDate) {
            this.beforeDate = beforeDate;
            return this;
        }

        /**
         * @param fetchContent whether to read every result page with TinyFish Fetch and return its Markdown in
         *                     {@link WebSearchOrganicResult#content()}, defaults to {@code false}
         * @return {@link Builder}
         */
        public Builder fetchContent(Boolean fetchContent) {
            this.fetchContent = fetchContent;
            return this;
        }

        /**
         * @param httpClientBuilder custom {@link HttpClientBuilder}, defaults to the one found on the classpath
         * @return {@link Builder}
         */
        public Builder httpClientBuilder(HttpClientBuilder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

        /**
         * @param logRequests whether to log HTTP requests
         * @return {@link Builder}
         */
        public Builder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        /**
         * @param logResponses whether to log HTTP responses
         * @return {@link Builder}
         */
        public Builder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        /**
         * Creates a new instance of {@link TinyFishWebSearchEngine}.
         *
         * @return the new instance
         */
        public TinyFishWebSearchEngine build() {
            return new TinyFishWebSearchEngine(this);
        }

        @Override
        public String toString() {
            return "TinyFishWebSearchEngine.Builder(apiKey=" + (apiKey == null ? null : "********") + ", searchUrl="
                    + searchUrl + ", fetchUrl=" + fetchUrl + ", timeout=" + timeout + ", fetchTimeout="
                    + fetchTimeout + ", domainType=" + domainType + ", includeDomains=" + includeDomains
                    + ", excludeDomains=" + excludeDomains + ", recencyMinutes=" + recencyMinutes + ", afterDate="
                    + afterDate + ", beforeDate=" + beforeDate + ", fetchContent=" + fetchContent
                    + ", logRequests=" + logRequests + ", logResponses=" + logResponses + ")";
        }
    }
}
