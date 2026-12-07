package dev.langchain4j.community.model.reckoning.embedded;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.common.AbstractChatModelIT;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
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
                        .maxOutputTokens(500)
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

    // 0.6b models have trouble with json & tool calls
    @Override
    protected boolean supportsJsonResponseFormat() {
        return false;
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
    @Disabled("0.6b models have trouble with json & tool calls")
    protected void should_respect_JSON_response_format(ChatModel model) {
    }

    @Override
    @Disabled("0.6b models have trouble with json & tool calls")
    protected void should_respect_JSON_response_format_with_schema(ChatModel model) {
    }

    @Override
    @Disabled("0.6b models have trouble with json & tool calls")
    protected void should_respect_JsonRawSchema_responseFormat(ChatModel model) {
    }

    @Override
    @Disabled("0.6b models have trouble with json & tool calls")
    protected void should_execute_a_tool_then_answer_respecting_JSON_response_format_with_schema(ChatModel model) {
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
        return true;
    }

    @Override
    protected boolean supportsToolChoiceRequired() {
        return false;
    }

    @Override
    protected boolean supportsToolChoiceRequiredWithSingleTool() {
        return false;
    }

    @Override
    protected boolean supportsToolChoiceRequiredWithMultipleTools() {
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
