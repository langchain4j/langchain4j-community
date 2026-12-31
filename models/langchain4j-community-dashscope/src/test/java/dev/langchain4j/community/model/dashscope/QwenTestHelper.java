package dev.langchain4j.community.model.dashscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import dev.langchain4j.data.audio.Audio;
import dev.langchain4j.data.image.Image;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.AudioContent;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.message.VideoContent;
import dev.langchain4j.data.video.Video;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.provider.Arguments;

class QwenTestHelper {

    /**
     * The default text/chat model used across integration tests: a cheap, current-generation
     * workhorse. Update this (and the providers below) when a newer generation becomes the
     * primary test model.
     */
    public static final String TEST_TEXT_MODEL_NAME = QwenModelName.QWEN3_8_FLASH;

    /**
     * The default multimodal (image/video understanding) model used across integration tests.
     */
    public static final String TEST_MULTIMODAL_MODEL_NAME = QwenModelName.QWEN3_VL_PLUS;

    public static Stream<Arguments> languageModelNameProvider() {
        // QwenLanguageModel uses the legacy text-generation API, which qwen3.8/qwen4 models do not serve
        return Stream.of(Arguments.of(QwenModelName.QWEN3_7_MAX));
    }

    public static Stream<Arguments> nonMultimodalChatModelNameProvider() {
        return Stream.of(Arguments.of(TEST_TEXT_MODEL_NAME), Arguments.of(QwenModelName.QWEN4_MAX));
    }

    public static Stream<Arguments> reasoningChatModelNameProvider() {
        // Only streaming output is supported.
        return Stream.of(Arguments.of(TEST_TEXT_MODEL_NAME), Arguments.of(QwenModelName.QWEN4_MAX));
    }

    public static Stream<Arguments> functionCallChatModelNameProvider() {
        // Hybrid-thinking models (like qwen3.8-flash) reject ToolChoice.REQUIRED while thinking is
        // enabled and may skip AUTO tool calls while thinking is disabled, so tool tests use the
        // flagship model with thinking disabled instead.
        return Stream.of(Arguments.of(QwenModelName.QWEN4_MAX));
    }

    public static Stream<Arguments> codeInterpreterModelNameProvider() {
        // qwen3.8/qwen4 models do not support the code_interpreter tool yet
        return Stream.of(Arguments.of(QwenModelName.QWEN3_7_MAX));
    }

    public static Stream<Arguments> searchingChatModelNameProvider() {
        // search_options are currently only forwarded on the text-generation path
        // (see QwenHelper#toMultiModalConversationParam), so use a text-routed model here
        return Stream.of(Arguments.of(QwenModelName.QWEN3_7_MAX));
    }

    public static Stream<Arguments> multimodalChatModelNameProvider() {
        return Stream.of(
                Arguments.of(TEST_TEXT_MODEL_NAME),
                Arguments.of(TEST_MULTIMODAL_MODEL_NAME),
                Arguments.of(QwenModelName.QWEN4_MAX));
    }

    public static Stream<Arguments> mtChatModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.QWEN_MT_FLASH));
    }

    public static Stream<Arguments> asrChatModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.QWEN3_ASR_FLASH));
    }

    public static Stream<Arguments> ttsChatModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.QWEN3_TTS_FLASH));
    }

    public static Stream<Arguments> embeddingModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.TEXT_EMBEDDING_V3), Arguments.of(QwenModelName.TEXT_EMBEDDING_V4));
    }

    public static Stream<Arguments> scoringModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.GTE_RERANK_V2), Arguments.of(QwenModelName.QWEN3_RERANK));
    }

    public static Stream<Arguments> imageModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.QWEN_IMAGE_3_0), Arguments.of(QwenModelName.QWEN_IMAGE_3_5));
    }

    public static Stream<Arguments> imageEditModelNameProvider() {
        return Stream.of(Arguments.of(QwenModelName.QWEN_IMAGE_3_0), Arguments.of(QwenModelName.QWEN_IMAGE_3_5));
    }

    public static String apiKey() {
        return System.getenv("DASHSCOPE_API_KEY");
    }

    public static List<ChatMessage> chatMessages() {
        List<ChatMessage> messages = new LinkedList<>();
        messages.add(SystemMessage.from("Your name is Jack." + " You like to answer other people's questions briefly."
                + " It's rainy today."
                + " Your reply should end with \"That's all!\"."));
        messages.add(UserMessage.from("Hello. What's your name?"));
        messages.add(AiMessage.from("Jack. That's all!"));
        messages.add(UserMessage.from("How about the weather today?"));
        return messages;
    }

    public static List<ChatMessage> multimodalChatMessagesWithImageUrl() {
        Image image = Image.builder()
                .url("https://dashscope.oss-cn-beijing.aliyuncs.com/images/dog_and_girl.jpeg")
                .build();
        ImageContent imageContent = ImageContent.from(image);
        TextContent textContent = TextContent.from("What animal is in the picture?");
        return Collections.singletonList(UserMessage.from(imageContent, textContent));
    }

    public static List<ChatMessage> multimodalChatMessagesWithImageData() {
        Image image = Image.builder()
                .base64Data(multimodalImageData())
                .mimeType("image/jpeg")
                .build();
        ImageContent imageContent = ImageContent.from(image);
        TextContent textContent = TextContent.from("What animal is in the picture?");
        return Collections.singletonList(UserMessage.from(imageContent, textContent));
    }

    public static String multimodalImageData() {
        return getBase64DataFromResource("/parrot.jpg");
    }

    public static List<ChatMessage> multimodalChatMessagesWithAudioUrl() {
        Audio audio = Audio.builder()
                .url("https://dashscope.oss-cn-beijing.aliyuncs.com/audios/welcome.mp3")
                .build();
        AudioContent audioContent = AudioContent.from(audio);
        SystemMessage systemMessage =
                SystemMessage.from("What is this audio saying? Please note that the audio language is Chinese.");
        return List.of(systemMessage, UserMessage.from(audioContent));
    }

    public static List<ChatMessage> multimodalChatMessagesWithAudioData() {
        Audio audio = Audio.builder()
                .base64Data(multimodalAudioData())
                .mimeType("audio/mp3")
                .build();
        AudioContent audioContent = AudioContent.from(audio);
        SystemMessage systemMessage =
                SystemMessage.from("What is this audio saying? Please note that the audio language is Chinese.");
        return List.of(systemMessage, UserMessage.from(audioContent));
    }

    public static String multimodalAudioData() {
        return getBase64DataFromResource("/welcome.mp3");
    }

    public static List<ChatMessage> multimodalChatMessagesWithVideoUrl() {
        Video video = Video.builder()
                .url("https://cdn.wanx.aliyuncs.com/upload/commons/parrot.mp4")
                .build();
        VideoContent videoContent = VideoContent.from(video);
        TextContent textContent = TextContent.from("What animal is in the video?");
        return Collections.singletonList(UserMessage.from(videoContent, textContent));
    }

    public static List<ChatMessage> multimodalChatMessagesWithVideoData() {
        Video video = Video.builder()
                .base64Data(multimodalVideoData())
                .mimeType("video/mp4")
                .build();
        VideoContent videoContent = VideoContent.from(video);
        TextContent textContent = TextContent.from("What animal is in the video?");
        return Collections.singletonList(UserMessage.from(videoContent, textContent));
    }

    public static String multimodalVideoData() {
        return getBase64DataFromResource("/parrot.mp4");
    }

    static String getBase64DataFromResource(String path) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream in = QwenTestHelper.class.getResourceAsStream(path)) {
            assertThat(in).isNotNull();
            byte[] data = new byte[512];
            int n;
            while ((n = in.read(data)) != -1) {
                buffer.write(data, 0, n);
            }
        } catch (IOException e) {
            fail("", e.getMessage());
        }

        return Base64.getEncoder().encodeToString(buffer.toByteArray());
    }

    public static List<ChatMessage> textToImageChatMessages() {
        TextContent textContent = TextContent.from("Draw a parrot.");
        return Collections.singletonList(UserMessage.from(textContent));
    }

    public static List<ChatMessage> textToImageChatMessagesWithImageUrl() {
        Image image = Image.builder()
                .url("https://dashscope.oss-cn-beijing.aliyuncs.com/images/dog_and_girl.jpeg")
                .build();
        ImageContent imageContent = ImageContent.from(image);
        TextContent textContent = TextContent.from("Change the background.");
        return Collections.singletonList(UserMessage.from(imageContent, textContent));
    }
}
