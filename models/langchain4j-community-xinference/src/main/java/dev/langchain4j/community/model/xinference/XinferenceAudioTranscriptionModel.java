package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.internal.RetryUtils.withRetry;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;

import dev.langchain4j.Experimental;
import dev.langchain4j.community.model.xinference.client.XinferenceClient;
import dev.langchain4j.community.model.xinference.client.audio.TranscriptionResponse;
import dev.langchain4j.model.audio.AudioTranscriptionModel;
import dev.langchain4j.model.audio.AudioTranscriptionRequest;
import dev.langchain4j.model.audio.AudioTranscriptionResponse;
import java.net.Proxy;
import java.time.Duration;
import java.util.Map;

/**
 * Xinference audio transcription (speech-to-text) model, backed by the OpenAI-compatible
 * {@code POST v1/audio/transcriptions} endpoint.
 * <p>
 * The audio content must be given as binary or base64 data, for example
 * {@code Audio.builder().binaryData(bytes).mimeType("audio/wav").build()}. Audio given by URL is not supported.
 */
@Experimental
public class XinferenceAudioTranscriptionModel implements AudioTranscriptionModel {
    private final XinferenceClient client;
    private final String modelName;
    private final String language;
    private final String prompt;
    private final Double temperature;
    private final String kwargs;
    private final Integer maxRetries;

    public XinferenceAudioTranscriptionModel(
            String baseUrl,
            String apiKey,
            String modelName,
            String language,
            String prompt,
            Double temperature,
            String kwargs,
            Integer maxRetries,
            Duration timeout,
            Proxy proxy,
            Boolean logRequests,
            Boolean logResponses,
            Map<String, String> customHeaders) {
        timeout = getOrDefault(timeout, Duration.ofSeconds(60));
        this.client = XinferenceClient.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .callTimeout(timeout)
                .connectTimeout(timeout)
                .readTimeout(timeout)
                .writeTimeout(timeout)
                .proxy(proxy)
                .logRequests(logRequests)
                .logResponses(logResponses)
                .customHeaders(customHeaders)
                .build();
        this.modelName = ensureNotBlank(modelName, "modelName");
        this.language = language;
        this.prompt = prompt;
        this.temperature = temperature;
        this.kwargs = kwargs;
        this.maxRetries = getOrDefault(maxRetries, 3);
    }

    XinferenceAudioTranscriptionModel(
            XinferenceClient client,
            String modelName,
            String language,
            String prompt,
            Double temperature,
            String kwargs,
            Integer maxRetries) {
        this.client = client;
        this.modelName = ensureNotBlank(modelName, "modelName");
        this.language = language;
        this.prompt = prompt;
        this.temperature = temperature;
        this.kwargs = kwargs;
        this.maxRetries = getOrDefault(maxRetries, 3);
    }

    public static XinferenceAudioTranscriptionModelBuilder builder() {
        return new XinferenceAudioTranscriptionModelBuilder();
    }

    @Override
    public AudioTranscriptionResponse transcribe(AudioTranscriptionRequest request) {
        if (request == null || request.audio() == null) {
            throw new IllegalArgumentException("Request and audio are required");
        }
        byte[] audioBytes = AudioUtils.audioByteArray(request.audio());
        String fileName = AudioUtils.audioFileName(request.audio());
        String mimeType = getOrDefault(request.audio().mimeType(), "application/octet-stream");
        TranscriptionResponse response = withRetry(
                () -> client.transcriptions(
                                modelName,
                                audioBytes,
                                fileName,
                                mimeType,
                                getOrDefault(request.language(), language),
                                getOrDefault(request.prompt(), prompt),
                                getOrDefault(request.temperature(), temperature),
                                kwargs)
                        .execute(),
                maxRetries);
        return AudioTranscriptionResponse.from(response == null ? null : response.getText());
    }

    public static class XinferenceAudioTranscriptionModelBuilder {
        private String baseUrl;
        private String apiKey;
        private String modelName;
        private String language;
        private String prompt;
        private Double temperature;
        private String kwargs;
        private Integer maxRetries;
        private Duration timeout;
        private Proxy proxy;
        private Boolean logRequests;
        private Boolean logResponses;
        private Map<String, String> customHeaders;

        public XinferenceAudioTranscriptionModelBuilder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder language(String language) {
            this.language = language;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder prompt(String prompt) {
            this.prompt = prompt;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder temperature(Double temperature) {
            this.temperature = temperature;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder kwargs(String kwargs) {
            this.kwargs = kwargs;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder maxRetries(Integer maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder proxy(Proxy proxy) {
            this.proxy = proxy;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        public XinferenceAudioTranscriptionModelBuilder customHeaders(Map<String, String> customHeaders) {
            this.customHeaders = customHeaders;
            return this;
        }

        public XinferenceAudioTranscriptionModel build() {
            return new XinferenceAudioTranscriptionModel(
                    baseUrl,
                    apiKey,
                    modelName,
                    language,
                    prompt,
                    temperature,
                    kwargs,
                    maxRetries,
                    timeout,
                    proxy,
                    logRequests,
                    logResponses,
                    customHeaders);
        }
    }
}
