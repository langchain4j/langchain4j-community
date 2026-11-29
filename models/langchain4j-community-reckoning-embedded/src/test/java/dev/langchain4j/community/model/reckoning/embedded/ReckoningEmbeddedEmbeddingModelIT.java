package dev.langchain4j.community.model.reckoning.embedded;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.common.AbstractEmbeddingModelIT;
import dev.langchain4j.model.embedding.listener.EmbeddingModelListener;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "RECKONING_IT", matches = "true")
class ReckoningEmbeddedEmbeddingModelIT extends AbstractEmbeddingModelIT {

    private ReckoningEmbeddedEmbeddingModel model;

    @BeforeAll
    void loadCachedModel() {
        model = ReckoningEmbeddedEmbeddingModel.fromPretrained("sentence-transformers", "all-MiniLM-L6-v2-JQ4");
    }

    @AfterAll
    void closeModel() {
        if (model != null) {
            model.close();
        }
    }

    @Override
    protected List<EmbeddingModel> models() {
        return List.of(model);
    }

    @Override
    protected EmbeddingModel modelWith(EmbeddingModelListener listener) {
        return model.addListener(listener);
    }

    @Override
    protected boolean supportsInputTypeParameter() {
        return false;
    }

    @Override
    protected boolean supportsDimensionsParameter() {
        return false;
    }

    @Override
    protected boolean supportsImageInput() {
        return false;
    }

    @Override
    protected boolean assertTokenUsage() {
        return false;
    }
}
