package dev.langchain4j.community.model.assetfeed;

import static dev.langchain4j.internal.Exceptions.illegalArgument;
import static dev.langchain4j.internal.RetryUtils.withRetryMappingExceptions;
import static dev.langchain4j.internal.Utils.copy;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;
import static java.lang.String.format;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.scoring.ScoringModel;
import dev.langchain4j.model.scoring.listener.ScoringModelListener;
import dev.langchain4j.model.scoring.request.ScoringRequest;
import dev.langchain4j.model.scoring.request.ScoringRequestParameters;
import dev.langchain4j.model.scoring.response.ScoringResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;

/**
 * A {@link ScoringModel} backed by the AssetFeed rerank API ({@code POST /rerank}).
 * <p>
 * A single request accepts up to {@value #MAX_DOCUMENTS} documents. The model returns exactly one
 * relevance score per input segment, in input order.
 */
public class AssetFeedScoringModel implements ScoringModel {

    public static final String DEFAULT_MODEL_NAME = "assetfeed/assetfeed-rerank-v1";
    public static final int MAX_DOCUMENTS = 100;

    private final AssetFeedClient client;
    private final int maxRetries;
    private final String modelName;
    private final ScoringRequestParameters defaultRequestParameters;
    private final List<ScoringModelListener> listeners;

    private AssetFeedScoringModel(Builder builder) {
        this.maxRetries = getOrDefault(builder.maxRetries, 2);
        this.modelName = getOrDefault(builder.modelName, DEFAULT_MODEL_NAME);
        this.defaultRequestParameters =
                ScoringRequestParameters.builder().modelName(modelName).build();
        this.listeners = copy(builder.listeners);
        this.client = new AssetFeedClient(
                builder.httpClientBuilder,
                builder.baseUrl,
                builder.apiKey,
                builder.timeout,
                builder.logRequests,
                builder.logResponses,
                builder.logger,
                builder.customHeaders);
    }

    @Override
    public ScoringRequestParameters defaultRequestParameters() {
        return defaultRequestParameters;
    }

    @Override
    public List<ScoringModelListener> listeners() {
        return listeners;
    }

    @Override
    public ModelProvider provider() {
        return ModelProvider.OTHER;
    }

    @Override
    public Response<List<Double>> scoreAll(List<TextSegment> segments, String query) {
        ensureNotNull(segments, "segments");
        ScoringResponse response = score(ScoringRequest.builder()
                .documents(segments.stream().map(TextSegment::text).toList())
                .query(query)
                .build());
        return Response.from(response.scores(), response.tokenUsage());
    }

    @Override
    public ScoringResponse doScore(ScoringRequest scoringRequest) {
        List<String> documents = scoringRequest.documents();
        if (documents.size() > MAX_DOCUMENTS) {
            throw illegalArgument(
                    "AssetFeed rerank accepts at most %s documents per request, but got %s",
                    MAX_DOCUMENTS, documents.size());
        }
        String model = getOrDefault(scoringRequest.modelName(), modelName);
        AssetFeedClient.RerankRequest request =
                new AssetFeedClient.RerankRequest(model, scoringRequest.query(), documents);

        AssetFeedClient.RerankResponse response = withRetryMappingExceptions(() -> client.rerank(request), maxRetries);

        List<AssetFeedClient.RerankResponse.RerankResult> results = response.getResults();
        if (results == null || results.size() != documents.size()) {
            throw new InternalServerException(format(
                    "Re-ranking failed: expected %s scores, but got %s",
                    documents.size(), results == null ? 0 : results.size()));
        }

        List<Double> scores = new ArrayList<>(Collections.nCopies(documents.size(), null));
        for (AssetFeedClient.RerankResponse.RerankResult result : results) {
            Integer index = result.getIndex();
            if (index == null || index < 0 || index >= documents.size()) {
                throw new InternalServerException(
                        format("Re-ranking failed: got an out-of-range document index: %s", index));
            }
            if (scores.get(index) != null) {
                throw new InternalServerException(
                        format("Re-ranking failed: got a duplicate document index: %s", index));
            }
            if (result.getRelevanceScore() == null) {
                throw new InternalServerException(
                        format("Re-ranking failed: got no relevance score for document index: %s", index));
            }
            scores.set(index, result.getRelevanceScore());
        }

        return ScoringResponse.builder()
                .scores(scores)
                .modelName(getOrDefault(response.getModel(), model))
                .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {

        private HttpClientBuilder httpClientBuilder;
        private Map<String, String> customHeaders;
        private String baseUrl;
        private Duration timeout;
        private Integer maxRetries;
        private String apiKey;
        private String modelName;
        private Boolean logRequests;
        private Boolean logResponses;
        private Logger logger;
        private List<ScoringModelListener> listeners;

        public Builder httpClientBuilder(HttpClientBuilder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

        public Builder customHeaders(Map<String, String> customHeaders) {
            this.customHeaders = customHeaders;
            return this;
        }

        /**
         * Defaults to {@code "https://api.assetfeed.com/api/v1/models/"}.
         */
        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        /**
         * Defaults to {@code 2}.
         */
        public Builder maxRetries(Integer maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        /**
         * The AssetFeed API key, sent as a bearer token.
         */
        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        /**
         * Defaults to {@code "assetfeed/assetfeed-rerank-v1"}.
         */
        public Builder modelName(String modelName) {
            this.modelName = ensureNotBlank(modelName, "modelName");
            return this;
        }

        public Builder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        public Builder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        public Builder logger(Logger logger) {
            this.logger = logger;
            return this;
        }

        public Builder listeners(List<ScoringModelListener> listeners) {
            this.listeners = listeners;
            return this;
        }

        public AssetFeedScoringModel build() {
            return new AssetFeedScoringModel(this);
        }
    }
}
