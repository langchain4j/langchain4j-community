package dev.langchain4j.community.model.imagineart;

import static dev.langchain4j.community.model.imagineart.ImagineArtClient.DEFAULT_BASE_URL;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.spi.ServiceHelper.loadFactories;
import static java.time.Duration.ofSeconds;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.community.model.imagineart.spi.ImagineArtImageModelBuilderFactory;
import dev.langchain4j.data.image.Image;
import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.model.image.ImageModel;
import dev.langchain4j.model.output.Response;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;

/**
 * An {@link ImageModel} backed by the ImagineArt image generation API.
 *
 * <p>ImagineArt generations are asynchronous: {@link #generate(String)} submits the prompt to
 * {@code POST /image/generate}, then polls {@code GET /generations/{id}/status} until the generation
 * completes, fails, or {@code maxPollTime} runs out. The returned {@link Image} carries the signed
 * image URL from the completed generation; those URLs expire, so download anything you want to keep.
 *
 * <p>The default model is {@code imagineart-2.0}. Other text-to-image models from the ImagineArt
 * catalog can be selected with {@link Builder#modelName(String)}, and model-specific inputs such as
 * {@code style} or {@code resolution} can be passed with {@link Builder#customParameters(Map)}.
 *
 * <p>{@link #edit(Image, String)} sends the source image as {@code image_urls}, which the ImagineArt
 * edit models (for example {@code gpt-image-2.0-edit}) accept, so the source image must have a URL.
 */
public class ImagineArtImageModel implements ImageModel {

    private final ImagineArtClient client;
    private final String modelName;
    private final String aspectRatio;
    private final Map<String, Object> customParameters;
    private final Duration pollInterval;
    private final Duration maxPollTime;

    public ImagineArtImageModel(Builder builder) {
        this.modelName = getOrDefault(builder.modelName, "imagineart-2.0");
        this.aspectRatio = builder.aspectRatio;
        this.customParameters = getOrDefault(builder.customParameters, Map.of());
        this.pollInterval = getOrDefault(builder.pollInterval, ofSeconds(3));
        this.maxPollTime = getOrDefault(builder.maxPollTime, ofSeconds(600));

        this.client = ImagineArtClient.builder()
                .httpClientBuilder(builder.httpClientBuilder)
                .baseUrl(getOrDefault(builder.baseUrl, DEFAULT_BASE_URL))
                .apiKey(ensureNotBlank(builder.apiKey, "apiKey"))
                .timeout(getOrDefault(builder.timeout, ofSeconds(60)))
                .logRequests(getOrDefault(builder.logRequests, false))
                .logResponses(getOrDefault(builder.logResponses, false))
                .logger(builder.logger)
                .build();
    }

    @Override
    public Response<Image> generate(String prompt) {
        return Response.from(doGenerate(prompt, null).get(0));
    }

    @Override
    public Response<List<Image>> generate(String prompt, int n) {
        List<Image> images = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            images.addAll(doGenerate(prompt, null));
        }
        return Response.from(images);
    }

    @Override
    public Response<Image> edit(Image image, String prompt) {
        if (image.url() == null) {
            throw new IllegalArgumentException(
                    "ImagineArt edit models take image URLs, so the source image must have a URL");
        }
        return Response.from(doGenerate(prompt, List.of(image.url().toString())).get(0));
    }

    private List<Image> doGenerate(String prompt, List<String> imageUrls) {
        Map<String, Object> input = new LinkedHashMap<>(customParameters);
        input.put("prompt", ensureNotBlank(prompt, "prompt"));
        if (aspectRatio != null) {
            input.putIfAbsent("aspect_ratio", aspectRatio);
        }
        if (imageUrls != null) {
            input.put("image_urls", imageUrls);
        }

        JsonNode generation = client.generate(Map.of("model", modelName, "input", input));
        long deadline = System.nanoTime() + maxPollTime.toNanos();

        while (!isTerminal(generation)) {
            String generationId = textOf(generation, "id");
            if (generationId == null) {
                throw new IllegalStateException("ImagineArt did not return a generation id");
            }
            if (System.nanoTime() >= deadline) {
                throw new IllegalStateException(
                        "ImagineArt generation " + generationId + " did not finish within " + maxPollTime);
            }
            sleep();
            generation = client.status(generationId);
        }

        if ("failed".equals(textOf(generation, "status"))) {
            String detail = textOf(generation, "error");
            throw new IllegalStateException("ImagineArt generation " + textOf(generation, "id") + " failed"
                    + (detail != null ? ": " + detail : ""));
        }

        List<Image> images = new ArrayList<>();
        JsonNode imageNodes = generation.get("images");
        if (imageNodes != null) {
            for (JsonNode imageNode : imageNodes) {
                String url = imageNode.isTextual() ? imageNode.asText() : textOf(imageNode, "url");
                if (url == null) {
                    url = textOf(imageNode, "image_url");
                }
                if (url != null) {
                    images.add(Image.builder().url(url).build());
                }
            }
        }
        if (images.isEmpty()) {
            throw new IllegalStateException("ImagineArt completed the generation without returning any images");
        }
        return images;
    }

    private void sleep() {
        try {
            Thread.sleep(pollInterval.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the ImagineArt generation", e);
        }
    }

    private static boolean isTerminal(JsonNode generation) {
        String status = textOf(generation, "status");
        return "completed".equals(status) || "failed".equals(status);
    }

    private static String textOf(JsonNode node, String field) {
        JsonNode value = node != null ? node.get(field) : null;
        return value != null && value.isTextual() ? value.asText() : null;
    }

    public static Builder builder() {
        for (ImagineArtImageModelBuilderFactory factory : loadFactories(ImagineArtImageModelBuilderFactory.class)) {
            return factory.get();
        }
        return new Builder();
    }

    public static class Builder {

        private HttpClientBuilder httpClientBuilder;
        private String baseUrl;
        private String apiKey;
        private String modelName;
        private String aspectRatio;
        private Map<String, Object> customParameters;
        private Duration timeout;
        private Duration pollInterval;
        private Duration maxPollTime;
        private Boolean logRequests;
        private Boolean logResponses;
        private Logger logger;

        public Builder httpClientBuilder(HttpClientBuilder httpClientBuilder) {
            this.httpClientBuilder = httpClientBuilder;
            return this;
        }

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

        public Builder aspectRatio(String aspectRatio) {
            this.aspectRatio = aspectRatio;
            return this;
        }

        public Builder customParameters(Map<String, Object> customParameters) {
            this.customParameters = customParameters;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Builder pollInterval(Duration pollInterval) {
            this.pollInterval = pollInterval;
            return this;
        }

        public Builder maxPollTime(Duration maxPollTime) {
            this.maxPollTime = maxPollTime;
            return this;
        }

        public Builder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        public Builder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        public Builder logger(Logger logger) {
            this.logger = logger;
            return this;
        }

        public ImagineArtImageModel build() {
            return new ImagineArtImageModel(this);
        }
    }
}
