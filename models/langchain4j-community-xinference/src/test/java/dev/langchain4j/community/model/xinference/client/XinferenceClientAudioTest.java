package dev.langchain4j.community.model.xinference.client;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.community.model.xinference.client.audio.SpeechRequest;
import dev.langchain4j.community.model.xinference.client.audio.TranscriptionResponse;
import dev.langchain4j.community.model.xinference.client.utils.JsonUtil;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import okhttp3.MultipartBody;
import okio.Buffer;
import org.junit.jupiter.api.Test;

class XinferenceClientAudioTest {

    @Test
    void should_build_transcription_multipart() throws IOException {
        MultipartBody body = XinferenceClient.toTranscriptionMultipart(
                "whisper-model", new byte[] {1, 2, (byte) 255}, "audio.wav", "audio/wav", "en", "greeting", 0.5, null);

        Buffer buffer = new Buffer();
        body.writeTo(buffer);
        byte[] bytes = buffer.readByteArray();
        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        assertThat(body.contentType().toString()).startsWith("multipart/form-data");
        assertThat(text)
                .contains("name=\"model\"")
                .contains("whisper-model")
                .contains("name=\"file\"; filename=\"audio.wav\"")
                .contains("name=\"language\"")
                .contains("name=\"prompt\"")
                .contains("name=\"temperature\"")
                .contains("0.5")
                .doesNotContain("name=\"kwargs\"");
        assertThat(bytes).containsSequence(new byte[] {1, 2, (byte) 255});
    }

    @Test
    void should_serialize_speech_request_as_snake_case_json() {
        String json = JsonUtil.toJson(
                SpeechRequest.builder()
                        .model("tts-model")
                        .input("hello")
                        .voice("echo")
                        .responseFormat("wav")
                        .speed(1.25)
                        .stream(false)
                        .build());

        assertThat(json)
                .contains("\"model\" : \"tts-model\"")
                .contains("\"input\" : \"hello\"")
                .contains("\"voice\" : \"echo\"")
                .contains("\"response_format\" : \"wav\"")
                .contains("\"speed\" : 1.25")
                .contains("\"stream\" : false")
                .doesNotContain("kwargs");
    }

    @Test
    void should_deserialize_transcription_response() {
        TranscriptionResponse response =
                JsonUtil.toObject("{\"text\":\"hello world\",\"extra\":1}", TranscriptionResponse.class);

        assertThat(response.getText()).isEqualTo("hello world");
    }
}
