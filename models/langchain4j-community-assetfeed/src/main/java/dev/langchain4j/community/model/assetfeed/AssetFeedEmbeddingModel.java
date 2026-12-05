package dev.langchain4j.community.model.assetfeed;

import static dev.langchain4j.internal.RetryUtils.withRetryMappingExceptions;
import static dev.langchain4j.internal.Utils.copy;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureGreaterThanZero;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.embedding.DimensionAwareEmbeddingModel;
import dev.langchain4j.model.embedding.listener.EmbeddingModelListener;
import dev.langchain4j.model.embedding.request.EmbeddingInput;
import dev.langchain4j.model.embedding.request.EmbeddingInputType;
import dev.langchain4j.model.embedding.request.EmbeddingParameter;
import dev.langchain4j.model.embedding.request.EmbeddingRequest;
import dev.langchain4j.model.embedding.request.EmbeddingRequestParameters;
import dev.langchain4j.model.embedding.response.EmbeddingResponse;
import dev.langchain4j.model.embedding.response.EmbeddingResponseMetadata;
import dev.langchain4j.model.output.TokenUsage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;

/**
 * An {@link dev.langchain4j.model.embedding.EmbeddingModel} backed by the AssetFeed embeddings API
 * ({@code POST /embeddings}, OpenAI format).
 * <p>
 * Supported dimensions are 1024 (default), 512 and 256. {@code inputType} (query or document) can be set on the
 * builder or per call.
 */
public class AssetFeedEmbeddingModel extends DimensionAwareEmbeddingModel {

    public static final String DEFAULT_MODEL_NAME = "assetfeed/assetfeed-embed-v1";
    static final int DEFAULT_DIMENSIONS = 1024;
    static final int MAX_INPUTS_PER_REQUEST = 64;

    private final AssetFeedClient client;
    private final int maxRetries;
    private final String modelName;
    private final Integer dimensions;
    private final EmbeddingInputType inputType;
    private final int maxSegmentsPerBatch;
    private final List<EmbeddingModelListener> listeners;

    private AssetFeedEmbeddingModel(Builder builder) {
        this.maxRetries = getOrDefault(builder.maxRetries, 2);
        this.modelName = getOrDefault(builder.modelName, DEFAULT_MODEL_NAME);
        this.dimensions = builder.dimensions;
        this.inputType = builder.inputType;
        this.maxSegmentsPerBatch =
                Math.min(getOrDefault(builder.maxSegmentsPerBatch, MAX_INPUTS_PER_REQUEST), MAX_INPUTS_PER_REQUEST);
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
    public Set<EmbeddingParameter<?>> supportedParameters() {
        return Set.of(EmbeddingRequestParameters.DIMENSIONS, EmbeddingRequestParameters.INPUT_TYPE);
    }

    @Override
    public EmbeddingRequestParameters defaultRequestParameters() {
        return EmbeddingRequestParameters.builder()
                .dimensions(dimensions)
                .inputType(inputType)
                .build();
    }

    @Override
    public EmbeddingResponse doEmbed(EmbeddingRequest request) {
        EmbeddingRequestParameters parameters = request.parameters();
        Integer effectiveDimensions = getOrDefault(parameters.dimensions(), dimensions);
        EmbeddingInputType effectiveInputType = getOrDefault(parameters.inputType(), inputType);
        String wireInputType =
                effectiveInputType == null ? null : effectiveInputType.name().toLowerCase();

        List<EmbeddingInput> inputs = request.inputs();
        List<Embedding> embeddings = new ArrayList<>();
        int totalTokens = 0;
        String responseModel = null;

        for (int i = 0; i < inputs.size(); i += maxSegmentsPerBatch) {
            List<String> batch = inputs.subList(i, Math.min(i + maxSegmentsPerBatch, inputs.size())).stream()
                    .map(EmbeddingInput::text)
                    .toList();
            AssetFeedClient.EmbeddingRequest wireRequest =
                    new AssetFeedClient.EmbeddingRequest(modelName, batch, effectiveDimensions, wireInputType);

            AssetFeedClient.EmbeddingResponse response =
                    withRetryMappingExceptions(() -> client.embed(wireRequest), maxRetries);

            if (response.getData() == null || response.getData().size() != batch.size()) {
                throw new InternalServerException("Embedding failed: expected %s embeddings, but got %s"
                        .formatted(
                                batch.size(),
                                response.getData() == null
                                        ? 0
                                        : response.getData().size()));
            }
            response.getData().stream()
                    .sorted(Comparator.comparingInt(AssetFeedClient.EmbeddingResponse.EmbeddingData::getIndex))
                    .map(data -> Embedding.from(data.getEmbedding()))
                    .forEach(embeddings::add);
            if (response.getUsage() != null && response.getUsage().getTotalTokens() != null) {
                totalTokens += response.getUsage().getTotalTokens();
            }
            if (responseModel == null) {
                responseModel = response.getModel();
            }
        }

        return EmbeddingResponse.builder()
                .embeddings(embeddings)
                .metadata(EmbeddingResponseMetadata.builder()
                        .modelName(getOrDefault(responseModel, modelName))
                        .tokenUsage(new TokenUsage(totalTokens))
                        .build())
                .build();
    }

    @Override
    public String modelName() {
        return modelName;
    }

    @Override
    public List<EmbeddingModelListener> listeners() {
        return listeners;
    }

    @Override
    public ModelProvider provider() {
        return ModelProvider.OTHER;
    }

    @Override
    protected Integer knownDimension() {
        return getOrDefault(dimensions, DEFAULT_DIMENSIONS);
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
        private Integer dimensions;
        private EmbeddingInputType inputType;
        private Integer maxSegmentsPerBatch;
        private Boolean logRequests;
        private Boolean logResponses;
        private Logger logger;
        private List<EmbeddingModelListener> listeners;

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
         * Defaults to {@code "assetfeed/assetfeed-embed-v1"}.
         */
        public Builder modelName(String modelName) {
            this.modelName = ensureNotBlank(modelName, "modelName");
            return this;
        }

        /**
         * Output dimensions: 1024 (default), 512 or 256.
         */
        public Builder dimensions(Integer dimensions) {
            this.dimensions = dimensions;
            return this;
        }

        /**
         * Whether inputs are search queries or documents. Not sent when {@code null} (default).
         * Can be overridden per call through {@link EmbeddingRequestParameters#inputType()}.
         */
        public Builder inputType(EmbeddingInputType inputType) {
            this.inputType = inputType;
            return this;
        }

        /**
         * Texts per HTTP request. Defaults to, and is capped at, {@code 64}.
         */
        public Builder maxSegmentsPerBatch(Integer maxSegmentsPerBatch) {
            this.maxSegmentsPerBatch = ensureGreaterThanZero(maxSegmentsPerBatch, "maxSegmentsPerBatch");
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

        public Builder listeners(List<EmbeddingModelListener> listeners) {
            this.listeners = listeners;
            return this;
        }

        public AssetFeedEmbeddingModel build() {
            return new AssetFeedEmbeddingModel(this);
        }
    }
}
