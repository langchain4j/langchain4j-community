package dev.langchain4j.community.prompt.optimizer;

import static dev.langchain4j.internal.ValidationUtils.ensureBetween;
import static dev.langchain4j.internal.ValidationUtils.ensureGreaterThanZero;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotEmpty;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import dev.langchain4j.Experimental;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds few-shot examples that make a prompt score better on your own data, in the spirit of DSPy's
 * bootstrap few-shot optimizer.
 * <ol>
 *     <li>Scores the instruction alone on the dev examples (the baseline).</li>
 *     <li>Runs the model on the train examples with the instruction alone, and keeps each output that
 *     passes the metric (score at least {@link Builder#demoThreshold(double)}) as a candidate example.</li>
 *     <li>Builds several sets of up to {@link Builder#maxDemos(int)} of these examples, scores each set on
 *     the dev examples, and returns the best. When nothing beats the baseline, the instruction alone is returned.</li>
 * </ol>
 * The run is reproducible for a given {@link Builder#seed(long)} and a deterministic model, and never makes
 * more than {@link Builder#maxModelCalls(int)} model calls.
 *
 * <pre>{@code
 * OptimizedPrompt best = PromptOptimizer.builder()
 *         .chatModel(model)
 *         .instruction("Extract the requested fields from the input as JSON")
 *         .trainExamples(train)
 *         .devExamples(dev)
 *         .metric(Metrics.jsonFields("name", "date"))
 *         .maxModelCalls(200)
 *         .build()
 *         .optimize();
 * }</pre>
 *
 * @param <I> input type
 * @param <O> output type
 */
@Experimental
public final class PromptOptimizer<I, O> {

    private static final Logger log = LoggerFactory.getLogger(PromptOptimizer.class);

    private final ChatModel chatModel;
    private final String instruction;
    private final List<Example<I, O>> trainExamples;
    private final List<Example<I, O>> devExamples;
    private final Metric<I, O> metric;
    private final Function<I, String> inputFormatter;
    private final Function<String, O> outputParser;
    private final int maxModelCalls;
    private final int maxDemos;
    private final int candidates;
    private final double demoThreshold;
    private final long seed;

    private PromptOptimizer(Builder<I, O> builder) {
        this.chatModel = ensureNotNull(builder.chatModel, "chatModel");
        this.instruction = ensureNotBlank(builder.instruction, "instruction");
        this.trainExamples = List.copyOf(ensureNotEmpty(builder.trainExamples, "trainExamples"));
        this.devExamples = List.copyOf(ensureNotEmpty(builder.devExamples, "devExamples"));
        this.metric = ensureNotNull(builder.metric, "metric");
        this.inputFormatter = builder.inputFormatter != null ? builder.inputFormatter : String::valueOf;
        this.outputParser = builder.outputParser != null ? builder.outputParser : stringOutput(trainExamples);
        this.maxModelCalls = ensureGreaterThanZero(builder.maxModelCalls, "maxModelCalls");
        this.maxDemos = ensureGreaterThanZero(builder.maxDemos, "maxDemos");
        this.candidates = ensureGreaterThanZero(builder.candidates, "candidates");
        this.demoThreshold = ensureBetween(builder.demoThreshold, 0.0, 1.0, "demoThreshold");
        this.seed = builder.seed;
        if (maxModelCalls < devExamples.size()) {
            throw new IllegalArgumentException("maxModelCalls (" + maxModelCalls
                    + ") must be at least the number of dev examples (" + devExamples.size()
                    + "), to score the instruction at least once");
        }
    }

    @SuppressWarnings("unchecked")
    private static <I, O> Function<String, O> stringOutput(List<Example<I, O>> examples) {
        for (Example<I, O> example : examples) {
            if (!(example.expected() instanceof String)) {
                throw new IllegalArgumentException(
                        "expected outputs are not Strings: set outputParser to turn the model's text into "
                                + example.expected().getClass().getName());
            }
        }
        return text -> (O) text;
    }

    /**
     * Runs the optimization. Model calls that fail, and outputs that cannot be parsed, score 0.0.
     *
     * @return the best prompt found; at worst the instruction alone
     */
    public OptimizedPrompt optimize() {
        Budget budget = new Budget(maxModelCalls);
        Random random = new Random(seed);

        double baseline = evaluate(instruction, budget);
        Candidate best = new Candidate(List.of(), baseline);
        log.debug("baseline score {}", baseline);

        List<Demo> pool = bootstrap(budget, random);
        for (List<Demo> demos : demoSets(pool, random)) {
            if (budget.remaining() < devExamples.size()) {
                log.debug("model call limit reached, the remaining demo sets are not scored");
                break;
            }
            double score = evaluate(OptimizedPrompt.render(instruction, demos), budget);
            log.debug("{} demos scored {}", demos.size(), score);
            if (score > best.score()) {
                best = new Candidate(demos, score);
            }
        }
        return new OptimizedPrompt(instruction, best.demos(), best.score(), baseline, budget.used());
    }

    /** Runs the train examples zero-shot and keeps the outputs that pass the metric. */
    private List<Demo> bootstrap(Budget budget, Random random) {
        List<Example<I, O>> shuffled = new ArrayList<>(trainExamples);
        Collections.shuffle(shuffled, random);
        int wanted = maxDemos * candidates;
        List<Demo> pool = new ArrayList<>();
        for (Example<I, O> example : shuffled) {
            // keep enough calls to score at least one demo set on the dev examples
            if (pool.size() >= wanted || budget.remaining() <= devExamples.size()) {
                break;
            }
            String input = inputFormatter.apply(example.input());
            String output = call(instruction, input, budget);
            if (output != null && score(example, output) >= demoThreshold) {
                pool.add(new Demo(input, output));
            }
        }
        log.debug("bootstrapped {} demos from {} train examples", pool.size(), trainExamples.size());
        return pool;
    }

    /** The first set takes the bootstrapped demos in order, the others are seeded random draws. No duplicates. */
    private List<List<Demo>> demoSets(List<Demo> pool, Random random) {
        Set<List<Demo>> sets = new LinkedHashSet<>();
        if (pool.isEmpty()) {
            return List.of();
        }
        int size = Math.min(maxDemos, pool.size());
        sets.add(List.copyOf(pool.subList(0, size)));
        for (int attempt = 0; sets.size() < candidates && attempt < candidates * 4; attempt++) {
            List<Demo> copy = new ArrayList<>(pool);
            Collections.shuffle(copy, random);
            sets.add(List.copyOf(copy.subList(0, size)));
        }
        return new ArrayList<>(sets);
    }

    private double evaluate(String systemMessage, Budget budget) {
        double total = 0;
        for (Example<I, O> example : devExamples) {
            String output = call(systemMessage, inputFormatter.apply(example.input()), budget);
            total += output == null ? 0.0 : score(example, output);
        }
        return total / devExamples.size();
    }

    private double score(Example<I, O> example, String output) {
        O parsed;
        try {
            parsed = outputParser.apply(output);
        } catch (RuntimeException e) {
            log.debug("output could not be parsed: {}", e.toString());
            return 0.0;
        }
        double s = metric.score(example, parsed);
        if (Double.isNaN(s)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, s));
    }

    /** One model call, counted against the budget. Returns null when the call fails. */
    private String call(String systemMessage, String input, Budget budget) {
        budget.take();
        try {
            ChatResponse response = chatModel.chat(ChatRequest.builder()
                    .messages(SystemMessage.from(systemMessage), UserMessage.from(input))
                    .build());
            String text = response == null || response.aiMessage() == null
                    ? null
                    : response.aiMessage().text();
            return text == null ? "" : text;
        } catch (RuntimeException e) {
            log.debug("model call failed: {}", e.toString());
            return null;
        }
    }

    private record Candidate(List<Demo> demos, double score) {}

    private static final class Budget {
        private final int max;
        private int used;

        Budget(int max) {
            this.max = max;
        }

        void take() {
            if (used >= max) {
                throw new IllegalStateException("model call limit of " + max + " exceeded");
            }
            used++;
        }

        int remaining() {
            return max - used;
        }

        int used() {
            return used;
        }
    }

    /**
     * Starts a builder. The input and output types are taken from {@link Builder#trainExamples(List)}.
     */
    public static Builder<Object, Object> builder() {
        return new Builder<>();
    }

    /**
     * Builder for {@link PromptOptimizer}.
     *
     * @param <I> input type
     * @param <O> output type
     */
    public static final class Builder<I, O> {

        private ChatModel chatModel;
        private String instruction;
        private List<Example<I, O>> trainExamples;
        private List<Example<I, O>> devExamples;
        private Metric<I, O> metric;
        private Function<I, String> inputFormatter;
        private Function<String, O> outputParser;
        private int maxModelCalls = 200;
        private int maxDemos = 4;
        private int candidates = 6;
        private double demoThreshold = 1.0;
        private long seed;

        private Builder() {}

        /** The model to optimize for. Use the same model, and the same settings, as in production. */
        public Builder<I, O> chatModel(ChatModel chatModel) {
            this.chatModel = chatModel;
            return this;
        }

        /** The task instruction. It starts every prompt; this optimizer does not rewrite it. */
        public Builder<I, O> instruction(String instruction) {
            this.instruction = instruction;
            return this;
        }

        /**
         * Examples to bootstrap few-shot demos from. Sets the input and output types of the builder,
         * so call it before {@link #devExamples(List)} and {@link #metric(Metric)}.
         */
        @SuppressWarnings("unchecked")
        public <A, B> Builder<A, B> trainExamples(List<Example<A, B>> trainExamples) {
            Builder<A, B> typed = (Builder<A, B>) this;
            typed.trainExamples = trainExamples;
            return typed;
        }

        /** Held-out examples that every candidate prompt is scored on. Keep them separate from the train examples. */
        public Builder<I, O> devExamples(List<Example<I, O>> devExamples) {
            this.devExamples = devExamples;
            return this;
        }

        /** How a model output is scored against an example. See {@link Metrics}. */
        public Builder<I, O> metric(Metric<I, O> metric) {
            this.metric = metric;
            return this;
        }

        /** Turns an input into the user message. Default: {@code String.valueOf}. */
        public Builder<I, O> inputFormatter(Function<I, String> inputFormatter) {
            this.inputFormatter = inputFormatter;
            return this;
        }

        /**
         * Turns the model's text into an output for the metric. Needed when the outputs are not Strings.
         * A parser that throws makes that output score 0.0.
         */
        public Builder<I, O> outputParser(Function<String, O> outputParser) {
            this.outputParser = outputParser;
            return this;
        }

        /**
         * Hard limit on model calls for the whole run. Must be at least the number of dev examples.
         * Default: 200.
         */
        public Builder<I, O> maxModelCalls(int maxModelCalls) {
            this.maxModelCalls = maxModelCalls;
            return this;
        }

        /** Most few-shot examples in one prompt. Default: 4. */
        public Builder<I, O> maxDemos(int maxDemos) {
            this.maxDemos = maxDemos;
            return this;
        }

        /** How many demo sets to score on the dev examples, call limit permitting. Default: 6. */
        public Builder<I, O> candidates(int candidates) {
            this.candidates = candidates;
            return this;
        }

        /** Lowest metric score for a train output to become a demo. Default: 1.0 (fully correct). */
        public Builder<I, O> demoThreshold(double demoThreshold) {
            this.demoThreshold = demoThreshold;
            return this;
        }

        /** Seed for shuffling the train examples and drawing demo sets. Default: 0. */
        public Builder<I, O> seed(long seed) {
            this.seed = seed;
            return this;
        }

        public PromptOptimizer<I, O> build() {
            return new PromptOptimizer<>(this);
        }
    }
}
