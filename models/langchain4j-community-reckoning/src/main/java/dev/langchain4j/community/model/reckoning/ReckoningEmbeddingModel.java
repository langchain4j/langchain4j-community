package dev.langchain4j.community.model.reckoning;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.message.ContentType;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.DimensionAwareEmbeddingModel;
import dev.langchain4j.model.embedding.listener.EmbeddingModelListener;
import dev.langchain4j.model.embedding.request.EmbeddingInput;
import dev.langchain4j.model.embedding.request.EmbeddingParameter;
import dev.langchain4j.model.embedding.request.EmbeddingRequest;
import dev.langchain4j.model.embedding.response.EmbeddingResponse;
import dev.langchain4j.model.embedding.response.EmbeddingResponseMetadata;
import dev.langchain4j.model.output.Response;
import io.teknek.reckoning.client.model.CreateEmbeddingResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ReckoningEmbeddingModel extends DimensionAwareEmbeddingModel {

    private final ReckoningClient client;
    private final String modelName;
    private final List<EmbeddingModelListener> listeners;

    private ReckoningEmbeddingModel(Builder builder) {
        this.client = new ReckoningClient(builder.connection.build());
        this.modelName = builder.modelName;
        this.listeners = List.copyOf(builder.listeners);
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
        EmbeddingResponse response =
                embed(EmbeddingRequest.builder().textSegments(textSegments).build());
        return Response.from(response.embeddings());
    }

    @Override
    public EmbeddingResponse doEmbed(EmbeddingRequest request) {
        List<String> texts = request.inputs().stream().map(EmbeddingInput::text).toList();
        CreateEmbeddingResponse response = ReckoningClient.execute(client.embeddingApi()
                .createEmbedding(Map.of(
                        "model", modelName,
                        "input", texts)));
        List<Embedding> embeddings = response.getData().stream()
                .map(item -> toEmbedding(item.getEmbedding()))
                .toList();
        if (!embeddings.isEmpty()) {
            dimension = embeddings.get(0).dimension();
        }
        return EmbeddingResponse.builder()
                .embeddings(embeddings)
                .metadata(
                        EmbeddingResponseMetadata.builder().modelName(modelName).build())
                .build();
    }

    @Override
    public List<EmbeddingModelListener> listeners() {
        return listeners;
    }

    @Override
    public Set<EmbeddingParameter<?>> supportedParameters() {
        return Collections.emptySet();
    }

    @Override
    public Set<ContentType> supportedContentTypes() {
        return Set.of(ContentType.TEXT);
    }

    @Override
    public String modelName() {
        return modelName;
    }

    private static Embedding toEmbedding(List<java.math.BigDecimal> values) {
        float[] vector = new float[values.size()];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = values.get(i).floatValue();
        }
        return Embedding.from(vector);
    }

    public static final class Builder {
        private final ReckoningHttpConfig.Builder connection = ReckoningHttpConfig.builder();
        private String modelName;
        private List<EmbeddingModelListener> listeners = List.of();

        public Builder baseUrl(String baseUrl) {
            connection.baseUrl(baseUrl);
            return this;
        }

        public Builder apiKey(String apiKey) {
            connection.apiKey(apiKey);
            return this;
        }

        public Builder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public Builder timeout(Duration timeout) {
            connection.timeout(timeout);
            return this;
        }

        public Builder listeners(List<EmbeddingModelListener> listeners) {
            this.listeners = listeners;
            return this;
        }

        public ReckoningEmbeddingModel build() {
            return new ReckoningEmbeddingModel(this);
        }
    }
}
