package dev.langchain4j.community.model.reckoning;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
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
import dev.langchain4j.model.output.FinishReason;
import io.teknek.reckoning.client.model.ChatCompletionMessageToolCall;
import io.teknek.reckoning.client.model.ChatCompletionRequestMessage;
import io.teknek.reckoning.client.model.ChatCompletionTool;
import io.teknek.reckoning.client.model.CreateChatCompletionRequest;
import io.teknek.reckoning.client.model.CreateChatCompletionResponse;
import io.teknek.reckoning.client.model.FunctionObject;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class ReckoningChatModel implements ChatModel {

    private final ReckoningClient client;
    private final String modelName;
    private final ChatRequestParameters defaultRequestParameters;

    private ReckoningChatModel(Builder builder) {
        this.client = new ReckoningClient(builder.connection.build());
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
        if (parameters.modelName() != null && !modelName.equals(parameters.modelName())) {
            throw new UnsupportedFeatureException("A different modelName is not supported by Reckoning");
        }
        if (parameters.frequencyPenalty() != null || parameters.presencePenalty() != null) {
            throw new UnsupportedFeatureException(
                    "frequencyPenalty and presencePenalty are not supported by Reckoning");
        }
        if (parameters.toolChoice() != null) {
            throw new UnsupportedFeatureException("explicit toolChoice is not supported by Reckoning HTTP chat");
        }
        CreateChatCompletionRequest completionRequest = new CreateChatCompletionRequest()
                .model(modelName)
                .messages(messages)
                .temperature(parameters.temperature() == null ? null : BigDecimal.valueOf(parameters.temperature()))
                .topP(parameters.topP() == null ? null : BigDecimal.valueOf(parameters.topP()))
                .topK(parameters.topK() == null ? null : BigDecimal.valueOf(parameters.topK()))
                .maxTokens(parameters.maxOutputTokens());
        if (parameters instanceof ReckoningChatRequestParameters reckoning) {
            completionRequest
                    .seed(reckoning.seed())
                    .logprobs(reckoning.logProbs())
                    .topLogprobs(reckoning.topLogProbs())
                    .guidedRegex(reckoning.guidedRegex())
                    .xtcThreshold(
                            reckoning.xtcThreshold() == null ? null : BigDecimal.valueOf(reckoning.xtcThreshold()))
                    .xtcProbability(
                            reckoning.xtcProbability() == null ? null : BigDecimal.valueOf(reckoning.xtcProbability()))
                    .uniformTopP(reckoning.uniformTopP() == null ? null : BigDecimal.valueOf(reckoning.uniformTopP()));
        }
        if (!parameters.toolSpecifications().isEmpty()) {
            completionRequest.tools(parameters.toolSpecifications().stream()
                    .map(ReckoningChatModel::toTool)
                    .toList());
        }
        if (parameters.responseFormat() != null) {
            if (parameters.responseFormat().type() != ResponseFormatType.JSON) {
                throw new UnsupportedFeatureException("Only JSON response format is supported by Reckoning HTTP chat");
            }
            if (parameters.responseFormat().jsonSchema() == null) {
                throw new UnsupportedFeatureException(
                        "JSON response format without a schema is not supported by Reckoning HTTP chat");
            }
            Map<String, Object> schema = JsonSchemaElementUtils.toMap(
                    parameters.responseFormat().jsonSchema().rootElement());
            completionRequest.guidedJson(schema);
        }
        Map<String, Object> payload = Json.fromJson(Json.toJson(completionRequest), Map.class);
        payload.put(
                "messages",
                request.messages().stream()
                        .map(ReckoningChatModel::toPayloadMessage)
                        .toList());
        if (!parameters.stopSequences().isEmpty()) {
            payload.put("stop", parameters.stopSequences());
        }
        if (parameters instanceof ReckoningChatRequestParameters reckoning) {
            if (reckoning.guidedChoice() != null) payload.put("guided_choice", reckoning.guidedChoice());
            if (reckoning.includeStopStrInOutput() != null) {
                payload.put("include_stop_str_in_output", reckoning.includeStopStrInOutput());
            }
        }
        CreateChatCompletionResponse response =
                ReckoningClient.execute(client.requestApi().createChatCompletion(payload));
        var choice = response.getChoices().get(0);
        String text = choice.getMessage().getContent();
        String reasoning = choice.getMessage().getReasoningContent() != null
                ? choice.getMessage().getReasoningContent()
                : choice.getMessage().getReasoning();
        // Reckoning always returns finish_reason, but compatible OpenAI-style endpoints may omit it.
        FinishReason finishReason = choice.getFinishReason() == null
                ? FinishReason.STOP
                : switch (choice.getFinishReason()) {
                    case STOP -> FinishReason.STOP;
                    case LENGTH -> FinishReason.LENGTH;
                    case TOOL_CALLS, FUNCTION_CALL -> FinishReason.TOOL_EXECUTION;
                    case CONTENT_FILTER -> FinishReason.CONTENT_FILTER;
                };
        AiMessage aiMessage = toAiMessage(
                choice.getMessage().getContent(), choice.getMessage().getToolCalls(), reasoning, choice.getLogprobs());
        return ChatResponse.builder()
                .aiMessage(aiMessage)
                .metadata(ChatResponseMetadata.builder()
                        .modelName(modelName)
                        .finishReason(finishReason)
                        .build())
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
            if (!userMessage.hasSingleText()) {
                throw new UnsupportedFeatureException(
                        "Image and multimodal messages are not supported by Reckoning HTTP chat");
            }
            role = "user";
            content = userMessage.singleText();
        } else if (message instanceof AiMessage aiMessage) {
            if (aiMessage.hasToolExecutionRequests()) {
                List<ChatCompletionMessageToolCall> toolCalls = aiMessage.toolExecutionRequests().stream()
                        .map(tool -> new ChatCompletionMessageToolCall()
                                .id(tool.id())
                                .type("function")
                                .function(new io.teknek.reckoning.client.model.ChatCompletionMessageToolCallFunction()
                                        .name(tool.name())
                                        .arguments(tool.arguments())))
                        .toList();
                return new ChatCompletionRequestMessage()
                        .role("assistant")
                        .toolCalls(toolCalls)
                        .content(aiMessage.text());
            }
            role = "assistant";
            content = aiMessage.text();
        } else if (message instanceof dev.langchain4j.data.message.ToolExecutionResultMessage toolResult) {
            if (!toolResult.hasSingleText()) {
                throw new UnsupportedFeatureException("Only text tool results are supported by Reckoning HTTP chat");
            }
            return new ChatCompletionRequestMessage()
                    .role("tool")
                    .content(toolResult.text())
                    .toolCallId(toolResult.id());
        } else {
            throw new UnsupportedFeatureException("Unsupported Reckoning chat message: " + message.type());
        }
        return new ChatCompletionRequestMessage().role(role).content(content);
    }

    private static Map<String, Object> toPayloadMessage(ChatMessage message) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        if (message instanceof SystemMessage system) {
            payload.put("role", "system");
            payload.put("content", system.text());
        } else if (message instanceof UserMessage user) {
            payload.put("role", "user");
            payload.put("content", user.singleText());
        } else if (message instanceof AiMessage ai) {
            payload.put("role", "assistant");
            payload.put("content", ai.text());
            if (ai.hasToolExecutionRequests()) {
                payload.put(
                        "tool_calls",
                        ai.toolExecutionRequests().stream()
                                .map(tool -> {
                                    Map<String, Object> function = new LinkedHashMap<>();
                                    function.put("name", tool.name());
                                    function.put("arguments", tool.arguments());
                                    Map<String, Object> toolCall = new LinkedHashMap<>();
                                    toolCall.put("id", tool.id());
                                    toolCall.put("type", "function");
                                    toolCall.put("function", function);
                                    return toolCall;
                                })
                                .toList());
            }
        } else if (message instanceof dev.langchain4j.data.message.ToolExecutionResultMessage tool) {
            payload.put("role", "tool");
            payload.put("content", tool.text());
            payload.put("tool_call_id", tool.id());
        } else {
            throw new UnsupportedFeatureException("Unsupported Reckoning chat message: " + message.type());
        }
        return payload;
    }

    private static ChatCompletionTool toTool(ToolSpecification specification) {
        FunctionObject function = new FunctionObject().name(specification.name());
        if (specification.description() != null) {
            function.description(specification.description());
        }
        if (specification.parameters() != null) {
            function.parameters(dev.langchain4j.internal.JsonSchemaElementUtils.toMap(specification.parameters()));
        }
        return new ChatCompletionTool().type("function").function(function);
    }

    private static AiMessage toAiMessage(
            String text, List<ChatCompletionMessageToolCall> toolCalls, String reasoning, Object logprobs) {
        List<ToolExecutionRequest> requests = toolCalls == null
                ? List.of()
                : toolCalls.stream()
                        .map(call -> ToolExecutionRequest.builder()
                                .id(call.getId())
                                .name(call.getFunction().getName())
                                .arguments(call.getFunction().getArguments())
                                .build())
                        .toList();
        if (requests.isEmpty()) {
            return AiMessage.builder()
                    .text(text)
                    .thinking(reasoning)
                    .attributes(logprobsAttributes(logprobs))
                    .build();
        }
        if (text == null || text.isBlank()) {
            return AiMessage.builder()
                    .thinking(reasoning)
                    .toolExecutionRequests(requests)
                    .attributes(logprobsAttributes(logprobs))
                    .build();
        }
        return AiMessage.builder()
                .text(text)
                .thinking(reasoning)
                .toolExecutionRequests(requests)
                .attributes(logprobsAttributes(logprobs))
                .build();
    }

    private static Map<String, Object> logprobsAttributes(Object logprobs) {
        return logprobs == null ? Map.of() : Map.of("logprobs", logprobs);
    }

    public static final class Builder {
        private final ReckoningHttpConfig.Builder connection = ReckoningHttpConfig.builder();
        private String modelName;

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

        public ReckoningChatModel build() {
            return new ReckoningChatModel(this);
        }
    }
}
