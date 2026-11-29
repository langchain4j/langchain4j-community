package dev.langchain4j.community.model.reckoning;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import io.teknek.reckoning.client.model.ChatCompletionRequestMessage;
import io.teknek.reckoning.client.model.CreateChatCompletionRequest;
import io.teknek.reckoning.client.model.CreateChatCompletionResponse;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class ReckoningChatModel implements ChatModel {

    private final ReckoningClient client;
    private final String modelName;
    private final ChatRequestParameters defaultRequestParameters;

    private ReckoningChatModel(Builder builder) {
        this.client = new ReckoningClient(builder.baseUrl, builder.apiKey, builder.timeout);
        this.modelName = Objects.requireNonNull(builder.modelName, "modelName");
        this.defaultRequestParameters =
                ChatRequestParameters.builder().modelName(modelName).build();
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        List<ChatCompletionRequestMessage> messages =
                request.messages().stream().map(ReckoningChatModel::toMessage).toList();
        ChatRequestParameters parameters = request.parameters();
        CreateChatCompletionRequest completionRequest = new CreateChatCompletionRequest()
                .model(modelName)
                .messages(messages)
                .temperature(parameters.temperature() == null ? null : BigDecimal.valueOf(parameters.temperature()))
                .topP(parameters.topP() == null ? null : BigDecimal.valueOf(parameters.topP()))
                .maxTokens(parameters.maxOutputTokens());
        CreateChatCompletionResponse response =
                ReckoningClient.execute(client.chatApi().createChatCompletion(completionRequest));
        String text = response.getChoices().get(0).getMessage().getContent();
        return ChatResponse.builder()
                .aiMessage(AiMessage.from(text))
                .metadata(ChatResponseMetadata.builder().modelName(modelName).build())
                .build();
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return defaultRequestParameters;
    }

    private static ChatCompletionRequestMessage toMessage(ChatMessage message) {
        String role;
        String content;
        if (message instanceof SystemMessage systemMessage) {
            role = "system";
            content = systemMessage.text();
        } else if (message instanceof UserMessage userMessage) {
            role = "user";
            content = userMessage.singleText();
        } else if (message instanceof AiMessage aiMessage) {
            role = "assistant";
            content = aiMessage.text();
        } else {
            throw new IllegalArgumentException("Unsupported Reckoning chat message: " + message.type());
        }
        return new ChatCompletionRequestMessage().role(role).content(content);
    }

    public static final class Builder {
        private String baseUrl = "http://localhost:8080";
        private String apiKey;
        private String modelName;
        private Duration timeout = Duration.ofMinutes(5);

        public Builder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public Builder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public Builder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public ReckoningChatModel build() {
            return new ReckoningChatModel(this);
        }
    }
}
