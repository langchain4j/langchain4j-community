package dev.langchain4j.community.model.reckoning.embedded;

import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.DefaultChatRequestParameters;
import java.util.List;

/** Reckoning-specific sampling controls not present in common LangChain4j parameters. */
public final class ReckoningChatRequestParameters extends DefaultChatRequestParameters {
    private final Integer seed;
    private final Boolean includeStopStrInOutput;
    private final List<String> guidedChoice;
    private final String guidedRegex;
    private final Boolean logProbs;
    private final Integer topLogProbs;
    private final Double xtcThreshold;
    private final Double xtcProbability;
    private final Double uniformTopP;

    private ReckoningChatRequestParameters(Builder<?> builder) {
        super(builder);
        seed = builder.seed;
        includeStopStrInOutput = builder.includeStopStrInOutput;
        guidedChoice = builder.guidedChoice == null ? null : List.copyOf(builder.guidedChoice);
        guidedRegex = builder.guidedRegex;
        logProbs = builder.logProbs;
        topLogProbs = builder.topLogProbs;
        xtcThreshold = builder.xtcThreshold;
        xtcProbability = builder.xtcProbability;
        uniformTopP = builder.uniformTopP;
    }

    public Integer seed() {
        return seed;
    }

    public Boolean includeStopStrInOutput() {
        return includeStopStrInOutput;
    }

    public List<String> guidedChoice() {
        return guidedChoice;
    }

    public String guidedRegex() {
        return guidedRegex;
    }

    public Boolean logProbs() {
        return logProbs;
    }

    public Integer topLogProbs() {
        return topLogProbs;
    }

    public Double xtcThreshold() {
        return xtcThreshold;
    }

    public Double xtcProbability() {
        return xtcProbability;
    }

    public Double uniformTopP() {
        return uniformTopP;
    }

    @Override
    public ChatRequestParameters overrideWith(ChatRequestParameters that) {
        return builder().overrideWith(this).overrideWith(that).build();
    }

    @Override
    public ChatRequestParameters defaultedBy(ChatRequestParameters that) {
        return builder().overrideWith(that).overrideWith(this).build();
    }

    public static Builder<?> builder() {
        return new Builder<>();
    }

    public static final class Builder<T extends Builder<T>> extends DefaultChatRequestParameters.Builder<T> {
        private Integer seed;
        private Boolean includeStopStrInOutput;
        private List<String> guidedChoice;
        private String guidedRegex;
        private Boolean logProbs;
        private Integer topLogProbs;
        private Double xtcThreshold;
        private Double xtcProbability;
        private Double uniformTopP;

        @Override
        public T overrideWith(ChatRequestParameters parameters) {
            super.overrideWith(parameters);
            if (parameters instanceof ReckoningChatRequestParameters that) {
                if (that.seed != null) seed(that.seed);
                if (that.includeStopStrInOutput != null) includeStopStrInOutput(that.includeStopStrInOutput);
                if (that.guidedChoice != null) guidedChoice(that.guidedChoice);
                if (that.guidedRegex != null) guidedRegex(that.guidedRegex);
                if (that.logProbs != null) logProbs(that.logProbs);
                if (that.topLogProbs != null) topLogProbs(that.topLogProbs);
                if (that.xtcThreshold != null) xtcThreshold(that.xtcThreshold);
                if (that.xtcProbability != null) xtcProbability(that.xtcProbability);
                if (that.uniformTopP != null) uniformTopP(that.uniformTopP);
            }
            return (T) this;
        }

        public T seed(Integer value) {
            seed = value;
            return (T) this;
        }

        public T includeStopStrInOutput(Boolean value) {
            includeStopStrInOutput = value;
            return (T) this;
        }

        public T guidedChoice(List<String> value) {
            guidedChoice = value;
            return (T) this;
        }

        public T guidedRegex(String value) {
            guidedRegex = value;
            return (T) this;
        }

        public T logProbs(Boolean value) {
            logProbs = value;
            return (T) this;
        }

        public T topLogProbs(Integer value) {
            topLogProbs = value;
            return (T) this;
        }

        public T xtcThreshold(Double value) {
            xtcThreshold = value;
            return (T) this;
        }

        public T xtcProbability(Double value) {
            xtcProbability = value;
            return (T) this;
        }

        public T uniformTopP(Double value) {
            uniformTopP = value;
            return (T) this;
        }

        public ReckoningChatRequestParameters build() {
            return new ReckoningChatRequestParameters(this);
        }
    }
}
