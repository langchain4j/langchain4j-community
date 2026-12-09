package dev.langchain4j.community.model.reckoning.embedded;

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
import io.teknek.reckoning.embedding.PoolingType;
import io.teknek.reckoning.model.AbstractModel;
import io.teknek.reckoning.model.AutoModelForEmbeddings;
import io.teknek.reckoning.safetensors.fetch.ModelFetcher;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

public final class ReckoningEmbeddedEmbeddingModel extends DimensionAwareEmbeddingModel {

    private final AbstractModel model;
    private final String modelName;
    private final List<EmbeddingModelListener> listeners;

    private ReckoningEmbeddedEmbeddingModel(
            AbstractModel model, String modelName, List<EmbeddingModelListener> listeners) {
        this.model = model;
        this.modelName = modelName;
        this.listeners = new CopyOnWriteArrayList<>(listeners);
        this.dimension = model.getConfig().embeddingLength;
    }

    public static ReckoningEmbeddedEmbeddingModel fromPretrained(String owner, String name) {
        ModelFetcher fetcher = new ModelFetcher(owner, name).withDownload(false);
        return new ReckoningEmbeddedEmbeddingModel(
                AutoModelForEmbeddings.newBuilder(fetcher).buildLocalEmbeddingModel(), fetcher.name(), List.of());
    }

    public static ReckoningEmbeddedEmbeddingModel fromPretrained(
            String owner, String name, EmbeddingModelListener listener) {
        ModelFetcher fetcher = new ModelFetcher(owner, name).withDownload(false);
        return new ReckoningEmbeddedEmbeddingModel(
                AutoModelForEmbeddings.newBuilder(fetcher).buildLocalEmbeddingModel(),
                fetcher.name(),
                List.of(listener));
    }

    @Override
    public EmbeddingResponse doEmbed(EmbeddingRequest request) {
        List<Embedding> embeddings = request.inputs().stream()
                .map(EmbeddingInput::text)
                .map(text -> Embedding.from(model.embed(text, PoolingType.AVG)))
                .toList();
        return EmbeddingResponse.builder()
                .embeddings(embeddings)
                .metadata(
                        EmbeddingResponseMetadata.builder().modelName(modelName).build())
                .build();
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
        return Response.from(textSegments.stream()
                .map(segment -> Embedding.from(model.embed(segment.text(), PoolingType.AVG)))
                .toList());
    }

    @Override
    public List<EmbeddingModelListener> listeners() {
        return listeners;
    }

    @Override
    public ReckoningEmbeddedEmbeddingModel addListener(EmbeddingModelListener listener) {
        listeners.add(listener);
        return this;
    }

    @Override
    public Set<EmbeddingParameter<?>> supportedParameters() {
        return Set.of();
    }

    @Override
    public Set<ContentType> supportedContentTypes() {
        return Set.of(ContentType.TEXT);
    }

    @Override
    public String modelName() {
        return modelName;
    }

    public void close() {
        model.close();
    }
}
