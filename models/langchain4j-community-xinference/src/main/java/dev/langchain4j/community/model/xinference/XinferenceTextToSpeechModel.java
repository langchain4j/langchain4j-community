package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.internal.RetryUtils.withRetry;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;

import dev.langchain4j.Experimental;
import dev.langchain4j.community.model.xinference.client.XinferenceClient;
import dev.langchain4j.community.model.xinference.client.audio.SpeechRequest;
import dev.langchain4j.data.audio.Audio;
import dev.langchain4j.model.audio.TextToSpeechModel;
import dev.langchain4j.model.audio.TextToSpeechRequest;
import dev.langchain4j.model.audio.TextToSpeechResponse;
import java.net.Proxy;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Xinference text-to-speech model, backed by the OpenAI-compatible {@code POST v1/audio/speech} endpoint.
 * The endpoint returns the synthesized audio as binary content, exposed as {@link Audio} binary data
 * with a MIME type derived from the requested response format.
 */
@Experimental
public class XinferenceTextToSpeechModel implements TextToSpeechModel {
    private final XinferenceClient client;
    private final String modelName;
    private final String voice;
    private final String responseFormat;
    private final Double speed;
    private final String kwargs;
    private final Integer maxRetries;

    public XinferenceTextToSpeechModel(
            String baseUrl,
            String apiKey,
            String modelName,
            String voice,
            String responseFormat,
            Double speed,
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
        this.voice = voice;
        this.responseFormat = getOrDefault(responseFormat, "wav").toLowerCase(Locale.ROOT);
        // Fail fast on an unknown format instead of mislabelling the returned audio.
        AudioUtils.mimeType(this.responseFormat);
        this.speed = speed;
        this.kwargs = kwargs;
        this.maxRetries = getOrDefault(maxRetries, 3);
    }

    XinferenceTextToSpeechModel(
            XinferenceClient client,
            String modelName,
            String voice,
            String responseFormat,
            Double speed,
            String kwargs,
            Integer maxRetries) {
        this.client = client;
        this.modelName = ensureNotBlank(modelName, "modelName");
        this.voice = voice;
        this.responseFormat = getOrDefault(responseFormat, "wav").toLowerCase(Locale.ROOT);
        AudioUtils.mimeType(this.responseFormat);
        this.speed = speed;
        this.kwargs = kwargs;
        this.maxRetries = getOrDefault(maxRetries, 3);
    }

    public static XinferenceTextToSpeechModelBuilder builder() {
        return new XinferenceTextToSpeechModelBuilder();
    }

    @Override
    public TextToSpeechResponse synthesize(TextToSpeechRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request is required");
        }
        SpeechRequest speechRequest = SpeechRequest.builder()
                .model(modelName)
                .input(ensureNotBlank(request.text(), "text"))
                .voice(getOrDefault(request.voice(), voice))
                .responseFormat(responseFormat)
                .speed(speed)
                .stream(false)
                .kwargs(kwargs)
                .build();
        byte[] audioBytes = withRetry(() -> client.speech(speechRequest).execute(), maxRetries);
        Audio audio = Audio.builder()
                .binaryData(audioBytes)
                .mimeType(AudioUtils.mimeType(responseFormat))
                .build();
        return TextToSpeechResponse.from(audio);
    }

    public static class XinferenceTextToSpeechModelBuilder {
        private String baseUrl;
        private String apiKey;
        private String modelName;
        private String voice;
        private String responseFormat;
        private Double speed;
        private String kwargs;
        private Integer maxRetries;
        private Duration timeout;
        private Proxy proxy;
        private Boolean logRequests;
        private Boolean logResponses;
        private Map<String, String> customHeaders;

        public XinferenceTextToSpeechModelBuilder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder voice(String voice) {
            this.voice = voice;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder responseFormat(String responseFormat) {
            this.responseFormat = responseFormat;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder speed(Double speed) {
            this.speed = speed;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder kwargs(String kwargs) {
            this.kwargs = kwargs;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder maxRetries(Integer maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder proxy(Proxy proxy) {
            this.proxy = proxy;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        public XinferenceTextToSpeechModelBuilder customHeaders(Map<String, String> customHeaders) {
            this.customHeaders = customHeaders;
            return this;
        }

        public XinferenceTextToSpeechModel build() {
            return new XinferenceTextToSpeechModel(
                    baseUrl,
                    apiKey,
                    modelName,
                    voice,
                    responseFormat,
                    speed,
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
