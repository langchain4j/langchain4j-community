package dev.langchain4j.community.model.reckoning.embedded;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.UnsupportedFeatureException;
import dev.langchain4j.internal.Json;
import dev.langchain4j.internal.JsonSchemaElementUtils;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import io.teknek.reckoning.generator.GeneratorParameters;
import io.teknek.reckoning.model.AbstractModel;
import io.teknek.reckoning.model.AutoModelForCausaLm;
import io.teknek.reckoning.model.CausalLanguageModel;
import io.teknek.reckoning.model.DefaultCausalLanguageModel;
import io.teknek.reckoning.safetensors.fetch.ModelFetcher;
import io.teknek.reckoning.safetensors.prompt.PromptSupport;
import java.util.UUID;

public final class ReckoningEmbeddedChatModel implements ChatModel {

    private final AbstractModel model;
    private final CausalLanguageModel generator;
    private final String modelName;
    private final ChatRequestParameters defaults;

    private ReckoningEmbeddedChatModel(AbstractModel model, String modelName) {
        this.model = model;
        this.generator = DefaultCausalLanguageModel.local(model);
        this.modelName = modelName;
        this.defaults = ChatRequestParameters.builder().build();
    }

    public static ReckoningEmbeddedChatModel fromPretrained(String owner, String name) {
        ModelFetcher fetcher = new ModelFetcher(owner, name).withDownload(false);
        AbstractModel model =
                AutoModelForCausaLm.newBuilder(fetcher).withDownload(false).buildLocalTransformerModel();
        return new ReckoningEmbeddedChatModel(model, fetcher.name());
    }

    @Override
    public synchronized ChatResponse doChat(ChatRequest request) {
        PromptSupport.Builder prompt = model.promptSupport().orElseThrow().builder();
        for (ChatMessage message : request.messages()) {
            if (message instanceof SystemMessage system) {
                prompt.addSystemMessage(system.text());
            } else if (message instanceof UserMessage user) {
                if (!user.hasSingleText()) {
                    throw new UnsupportedFeatureException(
                            "image and multimodal messages are not supported by embedded Reckoning");
                }
                prompt.addUserMessage(user.singleText());
            } else if (message instanceof AiMessage assistant) {
                prompt.addAssistantMessage(assistant.text());
            } else {
                throw new IllegalArgumentException("Unsupported embedded message: " + message.type());
            }
        }
        ChatRequestParameters parameters = request.parameters();
        if (parameters.modelName() != null) {
            throw new UnsupportedFeatureException("modelName is not supported by embedded Reckoning");
        }
        if (!parameters.stopSequences().isEmpty()) {
            throw new UnsupportedFeatureException("stopSequences is not supported by embedded Reckoning");
        }
        if (!parameters.toolSpecifications().isEmpty()) {
            throw new UnsupportedFeatureException("tools are not supported by embedded Reckoning");
        }
        GeneratorParameters generationParameters = new GeneratorParameters()
                .withTemperature(
                        parameters.temperature() == null
                                ? 0.0f
                                : parameters.temperature().floatValue())
                .withTopP(parameters.topP() == null ? 1.0f : parameters.topP().floatValue())
                .withMaxTokens(5);
        if (parameters.maxOutputTokens() != null) {
            generationParameters.withMaxTokens(parameters.maxOutputTokens());
        }
        if (parameters.responseFormat() != null) {
            if (parameters.responseFormat().type() != ResponseFormatType.JSON) {
                throw new UnsupportedFeatureException("Only JSON response format is supported by embedded Reckoning");
            }
            String schema = parameters.responseFormat().jsonSchema() == null
                    ? "{\"type\":\"object\"}"
                    : Json.toJson(JsonSchemaElementUtils.toMap(
                            parameters.responseFormat().jsonSchema().rootElement()));
            generationParameters.withGuidedJson(schema);
        }
        io.teknek.reckoning.generator.Response response = generator.generate(
                UUID.randomUUID(),
                prompt.build(),
                generationParameters,
                new io.teknek.reckoning.model.DoNothingGenerateEvent());
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(response.responseText))
                .metadata(ChatResponseMetadata.builder().modelName(modelName).build())
                .build();
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return defaults;
    }

    public void close() {
        try {
            generator.close();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
