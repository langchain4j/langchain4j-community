package dev.langchain4j.community.model.assetfeed;

import static dev.langchain4j.community.model.assetfeed.AssetFeedJsonUtils.fromJson;
import static dev.langchain4j.community.model.assetfeed.AssetFeedJsonUtils.toJson;
import static dev.langchain4j.http.client.HttpMethod.POST;
import static dev.langchain4j.internal.Utils.ensureTrailingForwardSlash;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.Utils.isNullOrEmpty;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static java.time.Duration.ofSeconds;

import com.fasterxml.jackson.annotation.JsonProperty;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.http.client.HttpClientBuilderLoader;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.log.LoggingHttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;

class AssetFeedClient {

    static final String DEFAULT_BASE_URL = "https://api.assetfeed.com/api/v1/models/";

    private final HttpClient httpClient;
    private final String baseUrl;
    private final Map<String, String> headers;

    AssetFeedClient(
            HttpClientBuilder httpClientBuilder,
            String baseUrl,
            String apiKey,
            Duration timeout,
            Boolean logRequests,
            Boolean logResponses,
            Logger logger,
            Map<String, String> customHeaders) {
        HttpClientBuilder builder = getOrDefault(httpClientBuilder, HttpClientBuilderLoader::loadHttpClientBuilder);
        HttpClient client = builder.connectTimeout(
                        getOrDefault(getOrDefault(timeout, builder.connectTimeout()), ofSeconds(15)))
                .readTimeout(getOrDefault(getOrDefault(timeout, builder.readTimeout()), ofSeconds(60)))
                .build();
        boolean logReq = getOrDefault(logRequests, false);
        boolean logResp = getOrDefault(logResponses, false);
        this.httpClient = logReq || logResp ? new LoggingHttpClient(client, logReq, logResp, logger) : client;
        this.baseUrl = ensureTrailingForwardSlash(getOrDefault(baseUrl, DEFAULT_BASE_URL));
        this.headers = new HashMap<>();
        if (!isNullOrEmpty(customHeaders)) {
            this.headers.putAll(customHeaders);
        }
        this.headers.put("Authorization", "Bearer " + ensureNotBlank(apiKey, "apiKey"));
    }

    EmbeddingResponse embed(EmbeddingRequest request) {
        return post("embeddings", request, EmbeddingResponse.class);
    }

    RerankResponse rerank(RerankRequest request) {
        return post("rerank", request, RerankResponse.class);
    }

    private <T> T post(String path, Object body, Class<T> responseType) {
        HttpRequest request = HttpRequest.builder()
                .method(POST)
                .url(baseUrl + path)
                .body(toJson(body))
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "application/json")
                .addHeaders(headers)
                .build();
        return fromJson(httpClient.execute(request).body(), responseType);
    }

    static class EmbeddingRequest {
        private final String model;
        private final List<String> input;
        private final Integer dimensions;
        private final String inputType;

        EmbeddingRequest(String model, List<String> input, Integer dimensions, String inputType) {
            this.model = model;
            this.input = input;
            this.dimensions = dimensions;
            this.inputType = inputType;
        }

        public String getModel() {
            return model;
        }

        public List<String> getInput() {
            return input;
        }

        public Integer getDimensions() {
            return dimensions;
        }

        public String getInputType() {
            return inputType;
        }
    }

    static class EmbeddingResponse {
        @JsonProperty("model")
        private String model;

        @JsonProperty("data")
        private List<EmbeddingData> data;

        @JsonProperty("usage")
        private Usage usage;

        String getModel() {
            return model;
        }

        List<EmbeddingData> getData() {
            return data;
        }

        Usage getUsage() {
            return usage;
        }

        static class EmbeddingData {
            @JsonProperty("embedding")
            private List<Float> embedding;

            @JsonProperty("index")
            private Integer index;

            List<Float> getEmbedding() {
                return embedding;
            }

            Integer getIndex() {
                return index;
            }
        }

        static class Usage {
            @JsonProperty("prompt_tokens")
            private Integer promptTokens;

            @JsonProperty("total_tokens")
            private Integer totalTokens;

            Integer getPromptTokens() {
                return promptTokens;
            }

            Integer getTotalTokens() {
                return totalTokens;
            }
        }
    }

    static class RerankRequest {
        private final String model;
        private final String query;
        private final List<String> documents;

        RerankRequest(String model, String query, List<String> documents) {
            this.model = model;
            this.query = query;
            this.documents = documents;
        }

        public String getModel() {
            return model;
        }

        public String getQuery() {
            return query;
        }

        public List<String> getDocuments() {
            return documents;
        }
    }

    static class RerankResponse {
        @JsonProperty("model")
        private String model;

        @JsonProperty("results")
        private List<RerankResult> results;

        String getModel() {
            return model;
        }

        List<RerankResult> getResults() {
            return results;
        }

        static class RerankResult {
            @JsonProperty("index")
            private Integer index;

            @JsonProperty("relevance_score")
            private Double relevanceScore;

            Integer getIndex() {
                return index;
            }

            Double getRelevanceScore() {
                return relevanceScore;
            }
        }
    }
}
