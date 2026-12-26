package dev.langchain4j.community.model.xinference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.langchain4j.community.model.xinference.client.AsyncResponseHandling;
import dev.langchain4j.community.model.xinference.client.SyncOrAsync;
import dev.langchain4j.community.model.xinference.client.XinferenceClient;
import dev.langchain4j.community.model.xinference.client.audio.SpeechRequest;
import dev.langchain4j.community.model.xinference.client.audio.TranscriptionResponse;
import dev.langchain4j.data.audio.Audio;
import dev.langchain4j.exception.UnsupportedFeatureException;
import dev.langchain4j.model.audio.AudioTranscriptionRequest;
import dev.langchain4j.model.audio.TextToSpeechRequest;
import java.util.Base64;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class XinferenceAudioModelsTest {

    private final XinferenceClient client = mock(XinferenceClient.class);

    @Test
    void should_transcribe_binary_audio() {
        when(client.transcriptions(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(
                        sync(TranscriptionResponse.builder().text("hello world").build()));
        Audio audio = Audio.builder()
                .binaryData(new byte[] {1, 2, (byte) 255})
                .mimeType("audio/wav")
                .build();

        var response = transcriptionModel(null)
                .transcribe(AudioTranscriptionRequest.builder()
                        .audio(audio)
                        .language("en")
                        .prompt("greeting")
                        .temperature(0.5)
                        .build());

        assertThat(response.text()).isEqualTo("hello world");
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        org.mockito.Mockito.verify(client)
                .transcriptions(
                        eq("whisper-model"),
                        bytes.capture(),
                        eq("audio.wav"),
                        eq("audio/wav"),
                        eq("en"),
                        eq("greeting"),
                        eq(0.5),
                        eq(null));
        assertThat(bytes.getValue()).containsExactly(1, 2, (byte) 255);
    }

    @Test
    void should_transcribe_base64_audio_and_use_model_defaults() {
        when(client.transcriptions(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(sync(TranscriptionResponse.builder().text("hi").build()));
        Audio audio = Audio.builder()
                .base64Data(Base64.getEncoder().encodeToString(new byte[] {9, 8, 7}))
                .mimeType("audio/mpeg")
                .build();

        var response = transcriptionModel("zh")
                .transcribe(AudioTranscriptionRequest.builder(audio).build());

        assertThat(response.text()).isEqualTo("hi");
        ArgumentCaptor<byte[]> bytes = ArgumentCaptor.forClass(byte[].class);
        org.mockito.Mockito.verify(client)
                .transcriptions(
                        eq("whisper-model"),
                        bytes.capture(),
                        eq("audio.mp3"),
                        eq("audio/mpeg"),
                        eq("zh"),
                        any(),
                        any(),
                        any());
        assertThat(bytes.getValue()).containsExactly(9, 8, 7);
    }

    @Test
    void should_reject_audio_given_by_url() {
        Audio audio = Audio.builder().url("https://example.com/a.wav").build();

        assertThatThrownBy(() -> transcriptionModel(null)
                        .transcribe(AudioTranscriptionRequest.builder(audio).build()))
                .isExactlyInstanceOf(UnsupportedFeatureException.class)
                .hasMessage(AudioUtils.AUDIO_URL_NOT_SUPPORTED);
        verifyNoInteractions(client);
    }

    @Test
    void should_reject_audio_without_content_and_null_request() {
        assertThatThrownBy(() -> transcriptionModel(null)
                        .transcribe(AudioTranscriptionRequest.builder(
                                        Audio.builder().build())
                                .build()))
                .isExactlyInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> transcriptionModel(null).transcribe(null))
                .isExactlyInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test
    void should_synthesize_speech_and_return_binary_audio() {
        when(client.speech(any())).thenReturn(sync(new byte[] {82, 73, 70, 70, 1, 2, 3}));

        var response = speechModel(null, null)
                .synthesize(TextToSpeechRequest.builder()
                        .text("hello")
                        .voice("echo")
                        .build());

        ArgumentCaptor<SpeechRequest> captor = ArgumentCaptor.forClass(SpeechRequest.class);
        org.mockito.Mockito.verify(client).speech(captor.capture());
        assertThat(captor.getValue().getModel()).isEqualTo("tts-model");
        assertThat(captor.getValue().getInput()).isEqualTo("hello");
        assertThat(captor.getValue().getVoice()).isEqualTo("echo");
        assertThat(captor.getValue().getResponseFormat()).isEqualTo("wav");
        assertThat(captor.getValue().getStream()).isFalse();
        assertThat(response.audio().binaryData()).containsExactly(82, 73, 70, 70, 1, 2, 3);
        assertThat(response.audio().mimeType()).isEqualTo("audio/wav");
    }

    @Test
    void should_use_model_voice_and_response_format_defaults() {
        when(client.speech(any())).thenReturn(sync(new byte[] {1}));

        var response = speechModel("default-voice", "mp3").synthesize("hi");

        ArgumentCaptor<SpeechRequest> captor = ArgumentCaptor.forClass(SpeechRequest.class);
        org.mockito.Mockito.verify(client).speech(captor.capture());
        assertThat(captor.getValue().getVoice()).isEqualTo("default-voice");
        assertThat(captor.getValue().getResponseFormat()).isEqualTo("mp3");
        assertThat(response.audio().mimeType()).isEqualTo("audio/mpeg");
    }

    @Test
    void should_reject_unknown_response_format_and_null_request() {
        assertThatThrownBy(() -> speechModel(null, "xyz"))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("xyz");
        assertThatThrownBy(() -> speechModel(null, null).synthesize((TextToSpeechRequest) null))
                .isExactlyInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    private XinferenceAudioTranscriptionModel transcriptionModel(String language) {
        return new XinferenceAudioTranscriptionModel(client, "whisper-model", language, null, null, null, 1);
    }

    private XinferenceTextToSpeechModel speechModel(String voice, String responseFormat) {
        return new XinferenceTextToSpeechModel(client, "tts-model", voice, responseFormat, null, null, 1);
    }

    private static <T> SyncOrAsync<T> sync(T value) {
        return new SyncOrAsync<>() {
            @Override
            public T execute() {
                return value;
            }

            @Override
            public AsyncResponseHandling onResponse(Consumer<T> responseHandler) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
