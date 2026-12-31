package dev.langchain4j.community.model.dashscope;

import static dev.langchain4j.community.model.dashscope.QwenHelper.GENERATED_AUDIOS_KEY;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.TEST_TEXT_MODEL_NAME;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.apiKey;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.functionCallChatModelNameProvider;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.getBase64DataFromResource;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalAudioData;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatMessagesWithAudioData;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatMessagesWithAudioUrl;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatMessagesWithImageData;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatMessagesWithImageUrl;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatMessagesWithVideoData;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatMessagesWithVideoUrl;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.multimodalChatModelNameProvider;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.nonMultimodalChatModelNameProvider;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.textToImageChatMessages;
import static dev.langchain4j.community.model.dashscope.QwenTestHelper.textToImageChatMessagesWithImageUrl;
import static dev.langchain4j.data.message.ToolExecutionResultMessage.from;
import static dev.langchain4j.data.message.UserMessage.userMessage;
import static dev.langchain4j.internal.Json.toJson;
import static dev.langchain4j.internal.JsonSchemaElementUtils.toMap;
import static dev.langchain4j.model.chat.request.ToolChoice.REQUIRED;
import static dev.langchain4j.model.output.FinishReason.STOP;
import static dev.langchain4j.model.output.FinishReason.TOOL_EXECUTION;
import static java.util.Arrays.asList;
import static java.util.Collections.singletonList;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.audio.Audio;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.AudioContent;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.common.AbstractChatModelIT;
import dev.langchain4j.model.chat.common.ChatResponseAndStreamingMetadata;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import dev.langchain4j.model.output.TokenUsage;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@EnabledIfEnvironmentVariable(named = "DASHSCOPE_API_KEY", matches = ".+")
class QwenChatModelIT extends AbstractChatModelIT {

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#nonMultimodalChatModelNameProvider")
    void should_send_non_multimodal_messages_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(QwenTestHelper.chatMessages());

        assertThat(response.aiMessage().text()).containsIgnoringCase("rain");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#nonMultimodalChatModelNameProvider")
    void should_answer_async(String modelName) throws Exception {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chatAsync(QwenTestHelper.chatMessages()).get(120, SECONDS);

        assertThat(response.aiMessage().text()).containsIgnoringCase("rain");
        assertThat(response.tokenUsage().inputTokenCount()).isPositive();
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#nonMultimodalChatModelNameProvider")
    void should_send_non_multimodal_messages_and_receive_response_by_customized_request(String modelName) {
        QwenChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        model.setGenerationParamCustomizer(
                generationParamBuilder -> generationParamBuilder.stopStrings(List.of("Rainy", "rainy")));
        model.setMultimodalConversationParamCustomizer(multimodalConversationParamBuilder ->
                multimodalConversationParamBuilder.parameter("stop", List.of("Rainy", "rainy")));

        ChatResponse response = model.chat(QwenTestHelper.chatMessages());

        // it should generate "rain" but is stopped
        assertThat(response.aiMessage().text()).doesNotContainIgnoringCase("rain");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#functionCallChatModelNameProvider")
    void should_call_function_with_no_argument_then_answer(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        String toolName = "getCurrentDateAndTime";
        ToolSpecification noArgToolSpec = ToolSpecification.builder()
                .name(toolName)
                .description("Get the current date and time")
                .build();

        UserMessage userMessage = UserMessage.from("What time is it?");

        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(userMessage)
                .toolSpecifications(singletonList(noArgToolSpec))
                .build());

        assertThat(response.aiMessage().toolExecutionRequests()).hasSize(1);
        ToolExecutionRequest toolExecutionRequest =
                response.aiMessage().toolExecutionRequests().get(0);
        assertThat(toolExecutionRequest.name()).isEqualTo(toolName);
        assertThat(toolExecutionRequest.arguments()).isEqualTo("{}");
        assertThat(response.finishReason()).isEqualTo(TOOL_EXECUTION);

        ToolExecutionResultMessage toolExecutionResultMessage = from(toolExecutionRequest, "10 o'clock");
        List<ChatMessage> messages = asList(userMessage, response.aiMessage(), toolExecutionResultMessage);

        ChatResponse secondResponse = model.chat(ChatRequest.builder()
                .messages(messages)
                .toolSpecifications(singletonList(noArgToolSpec))
                .build());

        AiMessage secondAiMessage = secondResponse.aiMessage();
        assertThat(secondAiMessage.text()).contains("10");
        assertThat(secondAiMessage.toolExecutionRequests()).isEmpty();

        TokenUsage secondTokenUsage = secondResponse.tokenUsage();
        assertThat(secondTokenUsage.inputTokenCount()).isPositive();
        assertThat(secondTokenUsage.outputTokenCount()).isPositive();
        assertThat(secondTokenUsage.totalTokenCount())
                .isEqualTo(secondTokenUsage.inputTokenCount() + secondTokenUsage.outputTokenCount());
        assertThat(secondResponse.finishReason()).isEqualTo(STOP);
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#functionCallChatModelNameProvider")
    void should_call_function_with_argument_then_answer(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        String toolName = "getCurrentWeather";
        ToolSpecification hasArgToolSpec = ToolSpecification.builder()
                .name(toolName)
                .description("Query the weather of a specified city")
                .parameters(
                        JsonObjectSchema.builder().addStringProperty("cityName").build())
                .build();

        UserMessage userMessage = UserMessage.from("Weather in Beijing?");

        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(userMessage)
                .toolSpecifications(singletonList(hasArgToolSpec))
                .build());

        assertThat(response.aiMessage().toolExecutionRequests()).hasSize(1);
        ToolExecutionRequest toolExecutionRequest =
                response.aiMessage().toolExecutionRequests().get(0);
        assertThat(toolExecutionRequest.name()).isEqualTo(toolName);
        assertThat(toolExecutionRequest.arguments()).contains("Beijing");
        assertThat(response.finishReason()).isEqualTo(TOOL_EXECUTION);

        ToolExecutionResultMessage toolExecutionResultMessage = from(toolExecutionRequest, "rainy");
        List<ChatMessage> messages = asList(userMessage, response.aiMessage(), toolExecutionResultMessage);

        ChatResponse secondResponse = model.chat(ChatRequest.builder()
                .messages(messages)
                .toolSpecifications(singletonList(hasArgToolSpec))
                .build());

        AiMessage secondAiMessage = secondResponse.aiMessage();
        assertThat(secondAiMessage.text()).contains("rain");
        assertThat(secondAiMessage.toolExecutionRequests()).isEmpty();

        TokenUsage secondTokenUsage = secondResponse.tokenUsage();
        assertThat(secondTokenUsage.inputTokenCount()).isPositive();
        assertThat(secondTokenUsage.outputTokenCount()).isPositive();
        assertThat(secondTokenUsage.totalTokenCount())
                .isEqualTo(secondTokenUsage.inputTokenCount() + secondTokenUsage.outputTokenCount());
        assertThat(secondResponse.finishReason()).isEqualTo(STOP);
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#functionCallChatModelNameProvider")
    void should_call_must_be_executed_call_function(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        String toolName = "getCurrentWeather";
        ToolSpecification mustBeExecutedTool = ToolSpecification.builder()
                .name(toolName)
                .description("Query the weather of a specified city")
                .parameters(
                        JsonObjectSchema.builder().addStringProperty("cityName").build())
                .build();

        // not related to tools
        UserMessage userMessage = UserMessage.from("How many students in the classroom?");

        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(userMessage)
                .parameters(QwenChatRequestParameters.builder()
                        .toolSpecifications(mustBeExecutedTool)
                        .toolChoice(REQUIRED)
                        .enableThinking(false)
                        .build())
                .build());

        assertThat(response.aiMessage().text()).isBlank();
        assertThat(response.aiMessage().toolExecutionRequests()).hasSize(1);
        ToolExecutionRequest toolExecutionRequest =
                response.aiMessage().toolExecutionRequests().get(0);
        assertThat(toolExecutionRequest.name()).isEqualTo(toolName);
        assertThat(toolExecutionRequest.arguments()).hasSizeGreaterThan(0);
        assertThat(response.finishReason()).isEqualTo(TOOL_EXECUTION);
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#functionCallChatModelNameProvider")
    void should_call_must_be_executed_call_function_with_argument_then_answer(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        String toolName = "calculator";
        ToolSpecification calculator = ToolSpecification.builder()
                .name(toolName)
                .description("returns a sum of two numbers")
                .parameters(JsonObjectSchema.builder()
                        .addIntegerProperty("first")
                        .addIntegerProperty("second")
                        .build())
                .build();

        UserMessage userMessage = userMessage("2+2=?");

        ChatResponse response = model.chat(ChatRequest.builder()
                .messages(singletonList(userMessage))
                .toolSpecifications(calculator)
                .build());

        AiMessage aiMessage = response.aiMessage();
        assertThat(aiMessage.toolExecutionRequests()).hasSize(1);

        ToolExecutionRequest toolExecutionRequest =
                aiMessage.toolExecutionRequests().get(0);
        assertThat(toolExecutionRequest.id()).isNotNull();
        assertThat(toolExecutionRequest.name()).isEqualTo(toolName);
        assertThat(toolExecutionRequest.arguments()).isEqualToIgnoringWhitespace("{\"first\": 2, \"second\": 2}");

        TokenUsage tokenUsage = response.tokenUsage();
        assertThat(tokenUsage.inputTokenCount()).isPositive();
        assertThat(tokenUsage.outputTokenCount()).isPositive();
        assertThat(tokenUsage.totalTokenCount())
                .isEqualTo(tokenUsage.inputTokenCount() + tokenUsage.outputTokenCount());
        assertThat(response.finishReason()).isEqualTo(TOOL_EXECUTION);

        ToolExecutionResultMessage toolExecutionResultMessage = from(toolExecutionRequest, "4");
        List<ChatMessage> messages = asList(userMessage, aiMessage, toolExecutionResultMessage);

        ChatResponse secondResponse = model.chat(ChatRequest.builder()
                .messages(messages)
                .toolSpecifications(singletonList(calculator))
                .build());

        AiMessage secondAiMessage = secondResponse.aiMessage();
        assertThat(secondAiMessage.text()).contains("4");
        assertThat(secondAiMessage.toolExecutionRequests()).isEmpty();

        TokenUsage secondTokenUsage = secondResponse.tokenUsage();
        assertThat(secondTokenUsage.inputTokenCount()).isPositive();
        assertThat(secondTokenUsage.outputTokenCount()).isPositive();
        assertThat(secondTokenUsage.totalTokenCount())
                .isEqualTo(secondTokenUsage.inputTokenCount() + secondTokenUsage.outputTokenCount());
        assertThat(secondResponse.finishReason()).isEqualTo(STOP);
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#multimodalChatModelNameProvider")
    void should_send_multimodal_image_url_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(multimodalChatMessagesWithImageUrl());

        assertThat(response.aiMessage().text()).containsIgnoringCase("dog");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#multimodalChatModelNameProvider")
    void should_send_multimodal_image_data_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(multimodalChatMessagesWithImageData());

        assertThat(response.aiMessage().text()).containsIgnoringCase("parrot");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#asrChatModelNameProvider")
    void should_send_multimodal_audio_url_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(multimodalChatMessagesWithAudioUrl());

        assertThat(response.aiMessage().text()).containsIgnoringCase("阿里云");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#asrChatModelNameProvider")
    void should_send_multimodal_audio_data_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(multimodalChatMessagesWithAudioData());

        assertThat(response.aiMessage().text()).containsIgnoringCase("阿里云");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#asrChatModelNameProvider")
    void should_respect_language_parameter_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        // Use only the language hint; omit the system prompt.
        Audio audio = Audio.builder()
                .base64Data(multimodalAudioData())
                .mimeType("audio/mp3")
                .build();
        AudioContent audioContent = AudioContent.from(audio);
        List<ChatMessage> messages = Collections.singletonList(UserMessage.from(audioContent));
        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .asrOptions(QwenChatRequestParameters.AsrOptions.builder()
                        .language("zh")
                        .build())
                .build();
        ChatRequest chatRequest =
                ChatRequest.builder().messages(messages).parameters(parameters).build();
        ChatResponse response = model.chat(chatRequest);

        assertThat(response.aiMessage().text()).containsIgnoringCase("阿里云");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#asrChatModelNameProvider")
    void should_respect_enable_itn_parameter_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        Audio audio = Audio.builder()
                .base64Data(getBase64DataFromResource("/5dollars.mp3"))
                .mimeType("audio/mp3")
                .build();
        AudioContent audioContent = AudioContent.from(audio);
        List<ChatMessage> messages = Collections.singletonList(UserMessage.from(audioContent));

        // ITN is not enabled
        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .asrOptions(QwenChatRequestParameters.AsrOptions.builder()
                        .language("en")
                        .enableItn(false)
                        .build())
                .build();
        ChatRequest chatRequest =
                ChatRequest.builder().messages(messages).parameters(parameters).build();
        ChatResponse response = model.chat(chatRequest);

        assertThat(response.aiMessage().text()).containsAnyOf("5 dollars", "five dollars");

        // ITN is enabled
        parameters = QwenChatRequestParameters.builder()
                .asrOptions(QwenChatRequestParameters.AsrOptions.builder()
                        .language("en")
                        .enableItn(true)
                        .build())
                .build();
        chatRequest =
                ChatRequest.builder().messages(messages).parameters(parameters).build();
        response = model.chat(chatRequest);

        assertThat(response.aiMessage().text()).contains("$5");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#ttsChatModelNameProvider")
    void should_send_text_and_receive_audio(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .ttsOptions(QwenChatRequestParameters.TtsOptions.builder()
                        .voice("Cherry")
                        .languageType("English")
                        .instructions(
                                "Speak quickly with a clear rising intonation, suitable for promoting fashion items.")
                        .optimizeInstructions(true)
                        .build())
                .build();

        ChatRequest request = ChatRequest.builder()
                .messages(UserMessage.from("Today is a wonderful day to build something people love!"))
                .parameters(parameters)
                .build();

        ChatResponse response = model.chat(request);

        assertThat((List<Audio>) response.aiMessage().attributes().get(GENERATED_AUDIOS_KEY))
                .hasSize(1);
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#multimodalChatModelNameProvider")
    void should_send_multimodal_video_url_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(multimodalChatMessagesWithVideoUrl());

        assertThat(response.aiMessage().text()).containsIgnoringCase("parrot");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#multimodalChatModelNameProvider")
    void should_send_multimodal_video_data_and_receive_response(String modelName) {
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        ChatResponse response = model.chat(multimodalChatMessagesWithVideoData());

        assertThat(response.aiMessage().text()).containsIgnoringCase("parrot");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#imageModelNameProvider")
    void should_send_prompt_and_receive_image(String modelName) {
        ChatModel model = QwenChatModel.builder()
                .apiKey(apiKey())
                .modelName(modelName)
                .isMultimodalModel(true)
                .build();

        ChatResponse response = model.chat(textToImageChatMessages());

        assertThat(response.aiMessage().images()).isNotEmpty();
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#imageEditModelNameProvider")
    void should_send_image_and_receive_image(String modelName) {
        ChatModel model = QwenChatModel.builder()
                .apiKey(apiKey())
                .modelName(modelName)
                .isMultimodalModel(true)
                .build();

        ChatResponse response = model.chat(textToImageChatMessagesWithImageUrl());

        assertThat(response.aiMessage().images()).isNotEmpty();
    }

    @Test
    void should_sanitize_messages() {
        ToolExecutionRequest toolExecutionRequest =
                ToolExecutionRequest.builder().build();
        List<ChatMessage> messages = new LinkedList<>();

        // 1. System message should be the first message.
        // 2. First non-system message must be a user message.
        // 3. User message should follow a normal system/AI message.
        // 4. Tool execution result should follow a tool execution request message.
        // 5. AI message should follow a user/tool_execution_result message.
        // 6. Last message in the message list should be a user message. This serves as the model query/input for the
        // current round.

        messages.add(SystemMessage.from("System message 1, which should be discarded"));
        messages.add(SystemMessage.from("System message 2"));

        messages.add(AiMessage.from("AI message 1, which should be discarded"));
        messages.add(ToolExecutionResultMessage.from(
                toolExecutionRequest, "Tool execution result 1, which should be discards"));
        messages.add(UserMessage.from("User message 1, which should be discarded"));
        messages.add(UserMessage.from("User message 2"));

        messages.add(AiMessage.from("AI message 2, which should be discarded"));
        messages.add(AiMessage.from(
                "AI message 3, a tool execution request", Collections.singletonList(toolExecutionRequest)));

        messages.add(ToolExecutionResultMessage.from(
                toolExecutionRequest, "Tool execution result 2, which should be discards"));
        messages.add(ToolExecutionResultMessage.from(toolExecutionRequest, "Tool execution result 3"));

        messages.add(AiMessage.from("AI message 4"));

        messages.add(UserMessage.from("User message 5, which should be discards"));
        messages.add(AiMessage.from(
                "AI message 5, a tool execution request,"
                        + " which can't be followed by a user message, should be discards",
                Collections.singletonList(toolExecutionRequest)));
        messages.add(UserMessage.from("User message 6"));

        messages.add(AiMessage.from("AI message 6, which should be discards"));

        // The result should be in the following order:
        // 1. System message
        // 2. User message
        // 3. AI message
        // 4. Tool execution result message
        // 5. AI message
        // 6. User message
        List<ChatMessage> sanitizedMessages = QwenHelper.sanitizeMessages(messages);
        assertThat(sanitizedMessages).hasSize(6);

        assertThat(sanitizedMessages.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(((SystemMessage) sanitizedMessages.get(0)).text()).isEqualTo("System message 2");

        assertThat(sanitizedMessages.get(1)).isInstanceOf(UserMessage.class);
        assertThat(((UserMessage) sanitizedMessages.get(1)).singleText()).isEqualTo("User message 2");

        assertThat(sanitizedMessages.get(2)).isInstanceOf(AiMessage.class);
        assertThat(((AiMessage) sanitizedMessages.get(2)).text()).isEqualTo("AI message 3, a tool execution request");

        assertThat(sanitizedMessages.get(3)).isInstanceOf(ToolExecutionResultMessage.class);
        assertThat(((ToolExecutionResultMessage) sanitizedMessages.get(3)).text())
                .isEqualTo("Tool execution result 3");

        assertThat(sanitizedMessages.get(4)).isInstanceOf(AiMessage.class);
        assertThat(((AiMessage) sanitizedMessages.get(4)).text()).isEqualTo("AI message 4");

        assertThat(sanitizedMessages.get(5)).isInstanceOf(UserMessage.class);
        assertThat(((UserMessage) sanitizedMessages.get(5)).singleText()).isEqualTo("User message 6");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#searchingChatModelNameProvider")
    void should_send_messages_and_receive_response_by_searching(String modelName) {
        // given
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .enableSearch(true)
                .searchOptions(QwenChatRequestParameters.SearchOptions.builder()
                        .citationFormat("[<number>]")
                        .enableCitation(true)
                        .enableSource(true)
                        .forcedSearch(true)
                        .searchStrategy("standard")
                        .build())
                .build();

        ChatRequest chatRequest = ChatRequest.builder()
                .messages(UserMessage.from("What is the weather of Beijing?"))
                .parameters(parameters)
                .build();

        // when
        ChatResponse chatResponse = model.chat(chatRequest);

        // then
        assertThat(chatResponse).isNotNull();
        assertThat(chatResponse.metadata()).isNotNull();
        assertThat(chatResponse.metadata()).isInstanceOf(QwenChatResponseMetadata.class);

        QwenChatResponseMetadata metadata = (QwenChatResponseMetadata) chatResponse.metadata();
        assertThat(metadata.searchInfo()).isNotNull();
        assertThat(metadata.searchInfo().searchResults()).isNotEmpty();
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#mtChatModelNameProvider")
    void should_translate_messages_and_receive_response(String modelName) {
        // given
        ChatModel model =
                QwenChatModel.builder().apiKey(apiKey()).modelName(modelName).build();

        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .translationOptions(QwenChatRequestParameters.TranslationOptions.builder()
                        .sourceLang("English")
                        .targetLang("Chinese")
                        .terms(singletonList(QwenChatRequestParameters.TranslationOptionTerm.builder()
                                .source("memory")
                                .target("内存")
                                .build()))
                        .domains(
                                "The sentence is from Ali Cloud IT domain. It mainly involves computer-related software development and usage methods, including many terms related to computer software and hardware. Pay attention to professional troubleshooting terminologies and sentence patterns when translating. Translate into this IT domain style.")
                        .build())
                .build();

        ChatRequest chatRequest = ChatRequest.builder()
                .messages(UserMessage.from("my memory"))
                .parameters(parameters)
                .build();

        // when
        ChatResponse chatResponse = model.chat(chatRequest);

        // then
        assertThat(chatResponse).isNotNull();
        assertThat(chatResponse.aiMessage().text().trim()).isEqualTo("我的内存");
    }

    @ParameterizedTest
    @MethodSource("dev.langchain4j.community.model.dashscope.QwenTestHelper#functionCallChatModelNameProvider")
    void should_respect_parallelToolCalls_parameter(String modelName) {

        // given
        ToolSpecification toolSpecification = ToolSpecification.builder()
                .name("add")
                .description("adds two numbers")
                .parameters(JsonObjectSchema.builder()
                        .addIntegerProperty("a")
                        .addNumberProperty("b")
                        .required("a", "b")
                        .build())
                .build();

        ChatRequest.Builder chatRequestBuilder =
                ChatRequest.builder().messages(UserMessage.from("How much is 2+2 and 3+3?"));

        ChatModel model = QwenChatModel.builder()
                .apiKey(apiKey())
                .modelName(modelName)
                .defaultRequestParameters(QwenChatRequestParameters.builder()
                        .temperature(0.0d)
                        .enableSanitizeMessages(false)
                        .toolChoice(REQUIRED)
                        .enableThinking(false)
                        .build())
                .build();

        // when parallelToolCalls = true
        QwenChatRequestParameters qwenParameters = QwenChatRequestParameters.builder()
                .toolSpecifications(toolSpecification)
                .parallelToolCalls(true)
                .build();
        ChatRequest chatRequest = chatRequestBuilder.parameters(qwenParameters).build();
        ChatResponse chatResponse = model.chat(chatRequest);
        // then
        assertThat(chatResponse.aiMessage().toolExecutionRequests()).hasSize(2);
    }

    @Override
    protected List<ChatModel> models() {
        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .temperature(0.0d)
                .enableSanitizeMessages(false)
                .build();

        return nonMultimodalChatModelNameProvider()
                .map(Arguments::get)
                .map(modelNames -> modelNames[0])
                .map(modelName -> QwenChatModel.builder()
                        .apiKey(apiKey())
                        .modelName((String) modelName)
                        .defaultRequestParameters(parameters)
                        .build())
                .collect(Collectors.toList());
    }

    @Override
    protected List<ChatModel> modelsSupportingTools() {
        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .temperature(0.0d)
                .enableSanitizeMessages(false)
                .parallelToolCalls(true)
                // thinking mode rejects ToolChoice.REQUIRED (object tool_choice) on qwen3.x models
                .enableThinking(false)
                .build();

        return functionCallChatModelNameProvider()
                .map(Arguments::get)
                .map(modelNames -> modelNames[0])
                .map(modelName -> QwenChatModel.builder()
                        .apiKey(apiKey())
                        .modelName((String) modelName)
                        .defaultRequestParameters(parameters)
                        .build())
                .collect(Collectors.toList());
    }

    @Override
    protected List<ChatModel> modelsSupportingStructuredOutputs() {
        QwenChatRequestParameters parameters = QwenChatRequestParameters.builder()
                .temperature(0.0d)
                .enableSanitizeMessages(false)
                .enableThinking(true)
                .build();

        return functionCallChatModelNameProvider()
                .map(Arguments::get)
                .map(modelNames -> modelNames[0])
                .map(modelName -> QwenChatModel.builder()
                        .apiKey(apiKey())
                        .modelName((String) modelName)
                        .defaultRequestParameters(parameters)
                        .build())
                .collect(Collectors.toList());
    }

    @Override
    protected List<ChatModel> modelsSupportingImageInputs() {
        return multimodalChatModelNameProvider()
                .map(Arguments::get)
                .map(modelNames -> modelNames[0])
                .map(modelName -> QwenChatModel.builder()
                        .apiKey(apiKey())
                        .modelName((String) modelName)
                        .temperature(0.0f)
                        .build())
                .collect(Collectors.toList());
    }

    @Override
    protected ChatModel createModelWith(ChatRequestParameters parameters) {
        QwenChatModel.QwenChatModelBuilder qwenChatModelBuilder =
                QwenChatModel.builder().apiKey(apiKey()).defaultRequestParameters(parameters);
        if (parameters.modelName() == null) {
            qwenChatModelBuilder.modelName(TEST_TEXT_MODEL_NAME);
        }
        return qwenChatModelBuilder.build();
    }

    @Override
    protected String customModelName() {
        return "qwen3.7-max-2026-05-20";
    }

    @Override
    protected ChatRequestParameters createIntegrationSpecificParameters(int maxOutputTokens) {
        return QwenChatRequestParameters.builder()
                .maxOutputTokens(maxOutputTokens)
                .build();
    }

    @Override
    protected String catImageUrl() {
        return "https://cdn.wanx.aliyuncs.com/upload/commons/Felis_silvestris_silvestris_small_gradual_decrease_of_quality.png";
    }

    @Override
    protected String diceImageUrl() {
        return "https://cdn.wanx.aliyuncs.com/upload/commons/PNG_transparency_demonstration_1.png";
    }

    @Override
    protected Class<? extends ChatResponseMetadata> chatResponseMetadataType(ChatModel model) {
        return QwenChatResponseMetadata.class;
    }

    @Override
    protected Class<? extends TokenUsage> tokenUsageType(ChatModel model) {
        return QwenTokenUsage.class;
    }

    @Override
    protected ChatResponseAndStreamingMetadata chat(ChatModel chatModel, ChatRequest chatRequest) {
        ChatRequestParameters parameters = chatRequest.parameters();
        if (parameters.responseFormat() != null
                && ResponseFormatType.JSON == parameters.responseFormat().type()
                && parameters.responseFormat().jsonSchema() != null) {
            // The 'messages' must contain the key word 'json' in some form to use 'response_format' of type
            // 'json_schema' for now
            List<ChatMessage> messages = chatRequest.messages();
            List<ChatMessage> testMessages = new LinkedList<>();
            boolean hasKeyWord = messages.stream().anyMatch(message -> {
                if (message instanceof SystemMessage systemMessage) {
                    return systemMessage.text().toLowerCase().contains("json");
                } else if (message instanceof UserMessage userMessage) {
                    return userMessage.contents().stream()
                            .filter(TextContent.class::isInstance)
                            .map(TextContent.class::cast)
                            .anyMatch(textContent ->
                                    textContent.text().toLowerCase().contains("json"));
                }
                return false;
            });

            String extraPrompt = "Response as json schema: "
                    + toJson(toMap(parameters.responseFormat().jsonSchema().rootElement()));
            if (hasKeyWord) {
                testMessages.addAll(messages);
            } else if (messages.get(0) instanceof SystemMessage systemMessage) {
                SystemMessage newSystemMessage = SystemMessage.from(systemMessage.text() + "\n" + extraPrompt);
                testMessages.add(newSystemMessage);
                testMessages.addAll(messages.subList(1, messages.size()));
            } else {
                testMessages.add(SystemMessage.from(extraPrompt));
                testMessages.addAll(messages);
            }
            chatRequest = ChatRequest.builder()
                    .messages(testMessages)
                    .parameters(parameters)
                    .build();
        }

        return super.chat(chatModel, chatRequest);
    }

    @Override
    protected boolean supportsToolsAndJsonResponseFormatWithSchema() {
        return false;
    }

    @Disabled("qwen does not support both tool calls and JSON response format yet")
    @Override
    protected void should_execute_a_tool_then_answer_respecting_JSON_response_format_with_schema(ChatModel model) {
        super.should_execute_a_tool_then_answer_respecting_JSON_response_format_with_schema(model);
    }
}
