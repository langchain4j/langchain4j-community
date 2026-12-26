package dev.langchain4j.community.model.xinference.client.audio;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.fasterxml.jackson.databind.annotation.JsonPOJOBuilder;

@JsonDeserialize(builder = SpeechRequest.Builder.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public final class SpeechRequest {
    private final String model;
    private final String input;
    private final String voice;
    private final String responseFormat;
    private final Double speed;
    private final Boolean stream;
    private final String kwargs;

    private SpeechRequest(Builder builder) {
        model = builder.model;
        input = builder.input;
        voice = builder.voice;
        responseFormat = builder.responseFormat;
        speed = builder.speed;
        stream = builder.stream;
        kwargs = builder.kwargs;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String getModel() {
        return model;
    }

    public String getInput() {
        return input;
    }

    public String getVoice() {
        return voice;
    }

    public String getResponseFormat() {
        return responseFormat;
    }

    public Double getSpeed() {
        return speed;
    }

    public Boolean getStream() {
        return stream;
    }

    public String getKwargs() {
        return kwargs;
    }

    @JsonPOJOBuilder(withPrefix = "")
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public static final class Builder {
        private String model;
        private String input;
        private String voice;
        private String responseFormat;
        private Double speed;
        private Boolean stream;
        private String kwargs;

        private Builder() {}

        public Builder model(String val) {
            model = val;
            return this;
        }

        public Builder input(String val) {
            input = val;
            return this;
        }

        public Builder voice(String val) {
            voice = val;
            return this;
        }

        public Builder responseFormat(String val) {
            responseFormat = val;
            return this;
        }

        public Builder speed(Double val) {
            speed = val;
            return this;
        }

        public Builder stream(Boolean val) {
            stream = val;
            return this;
        }

        public Builder kwargs(String val) {
            kwargs = val;
            return this;
        }

        public SpeechRequest build() {
            return new SpeechRequest(this);
        }
    }
}
