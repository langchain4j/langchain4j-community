package dev.langchain4j.community.model.reckoning.embedded;

import io.teknek.reckoning.embedding.PoolingType;
import io.teknek.reckoning.model.AbstractModel;
import io.teknek.reckoning.model.AutoModelForSequenceClassification;
import io.teknek.reckoning.safetensors.fetch.ModelFetcher;
import java.util.Map;
import java.util.Objects;

/**
 * Java 25 embedded adapter for Reckoning sequence-classification models.
 *
 * <p>Classification has no standard LangChain4j model interface, so this
 * adapter intentionally exposes Reckoning's label-score result directly.
 */
public final class ReckoningEmbeddedClassifier implements AutoCloseable {

    private final AbstractModel model;

    private ReckoningEmbeddedClassifier(AbstractModel model) {
        this.model = model;
    }

    public static ReckoningEmbeddedClassifier fromPretrained(String owner, String name) {
        ModelFetcher fetcher = new ModelFetcher(owner, name);
        return new ReckoningEmbeddedClassifier(
                AutoModelForSequenceClassification.fromPretrained(Objects.requireNonNull(fetcher, "fetcher")));
    }

    public Map<String, Float> classify(String text) {
        return model.classify(text, PoolingType.MODEL);
    }

    @Override
    public void close() {
        model.close();
    }
}
