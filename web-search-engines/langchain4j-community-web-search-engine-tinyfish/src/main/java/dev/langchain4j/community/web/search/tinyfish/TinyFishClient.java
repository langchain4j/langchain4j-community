package dev.langchain4j.community.web.search.tinyfish;

import static dev.langchain4j.community.web.search.tinyfish.TinyFishJsonUtils.fromJson;
import static dev.langchain4j.community.web.search.tinyfish.TinyFishJsonUtils.toJson;
import static dev.langchain4j.http.client.HttpMethod.GET;
import static dev.langchain4j.http.client.HttpMethod.POST;
import static dev.langchain4j.internal.CompletableFutureUtils.propagateCancellation;
import static dev.langchain4j.internal.Utils.getOrDefault;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.log.LoggingHttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

class TinyFishClient {

    // lets TinyFish attribute requests to this integration; carries no user data
    private static final String CLIENT_NAME = "langchain4j-community";

    private final HttpClient searchHttpClient;
    private final HttpClient fetchHttpClient;
    private final String searchUrl;
    private final String fetchUrl;
    private final String apiKey;

    TinyFishClient(
            HttpClientBuilder httpClientBuilder,
            String searchUrl,
            String fetchUrl,
            String apiKey,
            Duration searchTimeout,
            Duration fetchTimeout,
            Boolean logRequests,
            Boolean logResponses) {
        HttpClientBuilder builder = getOrDefault(httpClientBuilder, HttpClientBuilderLoader::loadHttpClientBuilder);
        boolean logReq = logRequests != null && logRequests;
        boolean logRes = logResponses != null && logResponses;

        // search answers in about a second; fetch may render pages in a browser, so it gets its own, longer timeout
        HttpClient searchClient =
                builder.connectTimeout(searchTimeout).readTimeout(searchTimeout).build();
        HttpClient fetchClient =
                builder.connectTimeout(searchTimeout).readTimeout(fetchTimeout).build();
        this.searchHttpClient = logReq || logRes ? new LoggingHttpClient(searchClient, logReq, logRes) : searchClient;
        this.fetchHttpClient = logReq || logRes ? new LoggingHttpClient(fetchClient, logReq, logRes) : fetchClient;

        this.searchUrl = searchUrl;
        this.fetchUrl = fetchUrl;
        this.apiKey = apiKey;
    }

    TinyFishSearchResponse search(Map<String, String> queryParams) {
        SuccessfulHttpResponse response = searchHttpClient.execute(searchRequest(queryParams));
        return fromJson(response.body(), TinyFishSearchResponse.class);
    }

    CompletableFuture<TinyFishSearchResponse> searchAsync(Map<String, String> queryParams) {
        CompletableFuture<SuccessfulHttpResponse> httpFuture =
                searchHttpClient.executeAsync(searchRequest(queryParams));
        CompletableFuture<TinyFishSearchResponse> result =
                httpFuture.thenApply(response -> fromJson(response.body(), TinyFishSearchResponse.class));
        // cancelling a thenApply stage alone does not cancel its upstream, so link it back to the HTTP call
        propagateCancellation(result, httpFuture);
        return result;
    }

    TinyFishFetchResponse fetch(TinyFishFetchRequest fetchRequest) {
        SuccessfulHttpResponse response = fetchHttpClient.execute(fetchRequest(fetchRequest));
        return fromJson(response.body(), TinyFishFetchResponse.class);
    }

    CompletableFuture<TinyFishFetchResponse> fetchAsync(TinyFishFetchRequest fetchRequest) {
        CompletableFuture<SuccessfulHttpResponse> httpFuture = fetchHttpClient.executeAsync(fetchRequest(fetchRequest));
        CompletableFuture<TinyFishFetchResponse> result =
                httpFuture.thenApply(response -> fromJson(response.body(), TinyFishFetchResponse.class));
        propagateCancellation(result, httpFuture);
        return result;
    }

    private HttpRequest searchRequest(Map<String, String> queryParams) {
        return HttpRequest.builder()
                .method(GET)
                .url(searchUrl)
                .addHeader("Accept", "application/json")
                .addHeader("X-API-Key", apiKey)
                .addHeader("X-TF-Client-Name", CLIENT_NAME)
                .addQueryParams(queryParams)
                .build();
    }

    private HttpRequest fetchRequest(TinyFishFetchRequest fetchRequest) {
        return HttpRequest.builder()
                .method(POST)
                .url(fetchUrl)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .addHeader("X-API-Key", apiKey)
                .addHeader("X-TF-Client-Name", CLIENT_NAME)
                .body(toJson(fetchRequest))
                .build();
    }
}
