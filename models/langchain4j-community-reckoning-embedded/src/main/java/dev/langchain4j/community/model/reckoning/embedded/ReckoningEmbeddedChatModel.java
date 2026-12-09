package dev.langchain4j.community.model.reckoning.embedded;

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
import io.teknek.reckoning.generator.GeneratorParameters;
import io.teknek.reckoning.model.AbstractModel;
import io.teknek.reckoning.model.AutoModelForCausaLm;
import io.teknek.reckoning.model.CausalLanguageModel;
import io.teknek.reckoning.model.DefaultCausalLanguageModel;
import io.teknek.reckoning.safetensors.fetch.ModelFetcher;
import io.teknek.reckoning.safetensors.prompt.Function;
import io.teknek.reckoning.safetensors.prompt.PromptSupport;
import io.teknek.reckoning.safetensors.prompt.Tool;
import io.teknek.reckoning.safetensors.prompt.ToolCall;
import io.teknek.reckoning.safetensors.prompt.ToolResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ReckoningEmbeddedChatModel implements ChatModel {

    private final AbstractModel model;
    private final CausalLanguageModel generator;
    private final String modelName;
    private final ChatRequestParameters defaults;
    private final Map<String, Object> templateArgs;

    private ReckoningEmbeddedChatModel(
            AbstractModel model,
            String modelName,
            ChatRequestParameters defaultRequestParameters,
            Map<String, Object> templateArgs) {
        this.model = model;
        this.generator = DefaultCausalLanguageModel.local(model);
        this.modelName = modelName;
        this.defaults = defaultRequestParameters;
        this.templateArgs = Map.copyOf(templateArgs);
    }

    public static ReckoningEmbeddedChatModel fromPretrained(String owner, String name) {
        return fromPretrained(owner, name, ChatRequestParameters.builder().build());
    }

    public static ReckoningEmbeddedChatModel fromPretrained(
            String owner, String name, ChatRequestParameters defaultRequestParameters) {
        return fromPretrained(owner, name, defaultRequestParameters, Map.of());
    }

    public static ReckoningEmbeddedChatModel fromPretrained(
            String owner,
            String name,
            ChatRequestParameters defaultRequestParameters,
            Map<String, Object> templateArgs) {
        ModelFetcher fetcher = new ModelFetcher(owner, name).withDownload(false);
        AbstractModel model =
                AutoModelForCausaLm.newBuilder(fetcher).withDownload(false).buildLocalTransformerModel();
        return new ReckoningEmbeddedChatModel(model, fetcher.name(), defaultRequestParameters, templateArgs);
    }

    @Override
    public synchronized ChatResponse doChat(ChatRequest request) {
        PromptSupport.Builder prompt = model.promptSupport().orElseThrow().builder();
        if (!templateArgs.isEmpty()) {
            prompt.addTemplateArgs(templateArgs);
        }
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
                if (assistant.text() != null) {
                    prompt.addAssistantMessage(assistant.text());
                }
                for (ToolExecutionRequest toolCall : assistant.toolExecutionRequests()) {
                    prompt.addToolCall(
                            new ToolCall(toolCall.name(), toolCall.id(), parseArguments(toolCall.arguments())));
                }
            } else if (message instanceof dev.langchain4j.data.message.ToolExecutionResultMessage toolResult) {
                if (!toolResult.hasSingleText()) {
                    throw new UnsupportedFeatureException("Only text tool results are supported by embedded Reckoning");
                }
                prompt.addToolResult(ToolResult.from(toolResult.toolName(), toolResult.id(), toolResult.text()));
            } else {
                throw new IllegalArgumentException("Unsupported embedded message: " + message.type());
            }
        }
        ChatRequestParameters parameters = request.parameters();
        if (parameters.modelName() != null) {
            throw new UnsupportedFeatureException("modelName is not supported by embedded Reckoning");
        }
        if (parameters.toolChoice() != null) {
            throw new UnsupportedFeatureException(
                    "ToolChoice." + parameters.toolChoice() + " is not supported by embedded Reckoning");
        }
        if (parameters.frequencyPenalty() != null || parameters.presencePenalty() != null) {
            throw new UnsupportedFeatureException(
                    "frequencyPenalty and presencePenalty are not supported by embedded Reckoning");
        }
        List<ToolSpecification> toolSpecifications = parameters.toolSpecifications();
        GeneratorParameters generationParameters = new GeneratorParameters()
                .withTemperature(
                        parameters.temperature() == null
                                ? 0.0f
                                : parameters.temperature().floatValue())
                .withTopP(parameters.topP() == null ? 1.0f : parameters.topP().floatValue());
        if (parameters instanceof ReckoningChatRequestParameters reckoning) {
            if (reckoning.seed() != null) generationParameters.withSeed(reckoning.seed());
            if (reckoning.logProbs() != null) generationParameters.withLogProbs(reckoning.logProbs());
            if (reckoning.topLogProbs() != null) generationParameters.withTopLogProbs(reckoning.topLogProbs());
            if (reckoning.guidedChoice() != null) generationParameters.withGuidedChoice(reckoning.guidedChoice());
            if (reckoning.guidedRegex() != null) generationParameters.withGuidedRegex(reckoning.guidedRegex());
            if (reckoning.xtcThreshold() != null)
                generationParameters.withXtcThreshold(reckoning.xtcThreshold().floatValue());
            if (reckoning.xtcProbability() != null)
                generationParameters.withXtcProbability(
                        reckoning.xtcProbability().floatValue());
            if (reckoning.uniformTopP() != null)
                generationParameters.withUniformTopP(reckoning.uniformTopP().floatValue());
            if (reckoning.includeStopStrInOutput() != null) {
                generationParameters.withIncludeStopStrInOutput(reckoning.includeStopStrInOutput());
            }
        }
        if (!parameters.stopSequences().isEmpty()) {
            generationParameters.withStopWords(parameters.stopSequences());
        }
        if (parameters.maxOutputTokens() != null) {
            generationParameters.withMaxTokens(parameters.maxOutputTokens());
        }
        if (parameters.responseFormat() != null) {
            if (parameters.responseFormat().type() != ResponseFormatType.JSON) {
                throw new UnsupportedFeatureException("Only JSON response format is supported by embedded Reckoning");
            }
            if (parameters.responseFormat().jsonSchema() == null) {
                throw new UnsupportedFeatureException(
                        "JSON response format without a schema is not supported by embedded Reckoning");
            }
            String schema = Json.toJson(JsonSchemaElementUtils.toMap(
                    parameters.responseFormat().jsonSchema().rootElement()));
            generationParameters.withGuidedJson(schema);
        }
        io.teknek.reckoning.safetensors.prompt.PromptContext promptContext = toolSpecifications.isEmpty()
                ? prompt.build()
                : prompt.build(toolSpecifications.stream()
                        .map(ReckoningEmbeddedChatModel::toTool)
                        .toList());
        io.teknek.reckoning.generator.Response response = generator.generate(
                UUID.randomUUID(),
                promptContext,
                generationParameters,
                new io.teknek.reckoning.model.DoNothingGenerateEvent());
        if (Boolean.getBoolean("reckoning.debug.tools")) {
            System.out.println("RECKONING_TOOL_PARSER="
                    + model.getToolCallParser().getClass().getName());
            System.out.println(
                    "RECKONING_TOOL_PROMPT=" + promptContext.getPrompt().replace("\n", "\\n"));
            System.out.println("RECKONING_TOOL_RAW_RESPONSE=" + response.responseTextWithSpecialTokens);
            System.out.println("RECKONING_TOOL_CALLS=" + response.toolCalls);
        }
        AiMessage aiMessage = toAiMessage(response);
        if (Boolean.getBoolean("reckoning.debug.tools")) {
            aiMessage = aiMessage.toBuilder()
                    .attributes(Map.of(
                            "reckoning.tool_parser",
                                    model.getToolCallParser().getClass().getName(),
                            "reckoning.tool_prompt", promptContext.getPrompt(),
                            "reckoning.raw_response", response.responseTextWithSpecialTokens,
                            "reckoning.tool_calls", response.toolCalls.toString()))
                    .build();
        }
        return ChatResponse.builder()
                .aiMessage(aiMessage)
                .metadata(ChatResponseMetadata.builder().modelName(modelName).build())
                .build();
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return defaults;
    }

    private static Tool toTool(ToolSpecification specification) {
        Function.Builder function = Function.builder().name(specification.name());
        if (specification.description() != null) {
            function.description(specification.description());
        }
        if (specification.parameters() != null) {
            for (Map.Entry<String, dev.langchain4j.model.chat.request.json.JsonSchemaElement> property :
                    specification.parameters().properties().entrySet()) {
                function.addParameter(
                        property.getKey(),
                        dev.langchain4j.internal.JsonSchemaElementUtils.toMap(property.getValue()),
                        specification.parameters().required().contains(property.getKey()));
            }
        }
        return Tool.from(function.build());
    }

    private static LinkedHashMap<String, Object> parseArguments(String arguments) {
        try {
            return io.teknek.reckoning.JsonUtils.om.readValue(arguments, LinkedHashMap.class);
        } catch (java.io.IOException e) {
            throw new UnsupportedFeatureException("Invalid tool arguments: " + e.getMessage());
        }
    }

    private static AiMessage toAiMessage(io.teknek.reckoning.generator.Response response) {
        List<ToolExecutionRequest> requests = response.toolCalls.stream()
                .map(call -> ToolExecutionRequest.builder()
                        .id(call.getId())
                        .name(call.getName())
                        .arguments(io.teknek.reckoning.JsonUtils.om
                                .valueToTree(call.getParameters())
                                .toString())
                        .build())
                .toList();
        if (requests.isEmpty()) {
            return AiMessage.builder()
                    .text(response.responseText)
                    .thinking(response.reasoning)
                    .attributes(Map.of("logprobs", response.samplerReturns))
                    .build();
        }
        if (response.responseText == null || response.responseText.isBlank()) {
            return AiMessage.builder()
                    .thinking(response.reasoning)
                    .toolExecutionRequests(requests)
                    .attributes(Map.of("logprobs", response.samplerReturns))
                    .build();
        }
        return AiMessage.builder()
                .text(response.responseText)
                .thinking(response.reasoning)
                .toolExecutionRequests(requests)
                .attributes(Map.of("logprobs", response.samplerReturns))
                .build();
    }

    public void close() {
        try {
            generator.close();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
