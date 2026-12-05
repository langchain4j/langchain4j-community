package dev.langchain4j.community.model.reckoning.embedded;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.common.AbstractChatModelIT;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "reckoning.it", matches = "true")
class ReckoningEmbeddedChatModelIT extends AbstractChatModelIT {

    private ReckoningEmbeddedChatModel model;

    @BeforeAll
    void loadCachedModel() {
        model = ReckoningEmbeddedChatModel.fromPretrained(
                "edwardcapriolo",
                "Qwen3-0.6B-JQ4",
                dev.langchain4j.model.chat.request.ChatRequestParameters.builder()
                        .maxOutputTokens(5)
                        .build());
    }

    @AfterAll
    void closeModel() {
        if (model != null) {
            model.close();
        }
    }

    @Override
    protected List<ChatModel> models() {
        return List.of(model);
    }

    @Override
    protected boolean supportsChatAsync() {
        return false;
    }

    @Override
    protected boolean supportsDefaultRequestParameters() {
        return false;
    }

    @Override
    protected boolean supportsMaxOutputTokensParameter() {
        return true;
    }

    @Override
    protected boolean supportsTools() {
        return true;
    }

    @Override
    protected boolean supportsJsonResponseFormat() {
        return true;
    }

    @Override
    protected boolean supportsJsonResponseFormatWithSchema() {
        return true;
    }

    @Override
    protected boolean supportsJsonResponseFormatWithRawSchema() {
        return true;
    }

    @Override
    protected boolean supportsToolsAndJsonResponseFormatWithSchema() {
        return true;
    }

    @Override
    protected boolean supportsSingleImageInputAsBase64EncodedString() {
        return false;
    }

    @Override
    protected boolean supportsMultipleImageInputsAsBase64EncodedStrings() {
        return false;
    }

    @Override
    protected boolean supportsSingleImageInputAsPublicURL() {
        return false;
    }

    @Override
    protected boolean supportsMultipleImageInputsAsPublicURLs() {
        return false;
    }

    @Override
    protected boolean supportsStopSequencesParameter() {
        return false;
    }

    @Override
    protected boolean supportsModelNameParameter() {
        return false;
    }

    @Override
    protected boolean assertResponseId() {
        return false;
    }

    @Override
    protected boolean assertTokenUsage() {
        return false;
    }

    @Override
    protected boolean assertFinishReason() {
        return false;
    }

    @Override
    protected ChatModel createModelWith(dev.langchain4j.model.chat.request.ChatRequestParameters parameters) {
        return ReckoningEmbeddedChatModel.fromPretrained("edwardcapriolo", "Qwen3-0.6B-JQ4");
    }

    @Override
    protected dev.langchain4j.model.chat.request.ChatRequestParameters createIntegrationSpecificParameters(
            int maxOutputTokens) {
        return dev.langchain4j.model.chat.request.ChatRequestParameters.builder()
                .maxOutputTokens(maxOutputTokens)
                .build();
    }
}
