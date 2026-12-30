package dev.langchain4j.community.prompt.optimizer;

import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.Experimental;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The result of {@link PromptOptimizer#optimize()}: an instruction plus the few-shot examples that scored
 * best on the dev set. Use it as the system message of an AI service:
 *
 * <pre>{@code
 * AiServices.builder(Extractor.class)
 *         .chatModel(model)
 *         .systemMessageProvider(memoryId -> best.systemMessage())
 *         .build();
 * }</pre>
 *
 * It can be saved to JSON and loaded again, so optimization runs once, offline, and the result is versioned
 * with the code.
 */
@Experimental
public final class OptimizedPrompt {

    static final int FORMAT_VERSION = 1;
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private final String instruction;
    private final List<Demo> demos;
    private final double score;
    private final double baselineScore;
    private final int modelCalls;

    OptimizedPrompt(String instruction, List<Demo> demos, double score, double baselineScore, int modelCalls) {
        this.instruction = ensureNotNull(instruction, "instruction");
        this.demos = List.copyOf(ensureNotNull(demos, "demos"));
        this.score = score;
        this.baselineScore = baselineScore;
        this.modelCalls = modelCalls;
    }

    /** The instruction the prompt starts with. */
    public String instruction() {
        return instruction;
    }

    /** The chosen few-shot examples, in the order they appear in the prompt. Can be empty. */
    public List<Demo> demos() {
        return demos;
    }

    /** Average metric score of this prompt on the dev set. */
    public double score() {
        return score;
    }

    /** Average metric score on the dev set of the instruction alone, without examples. */
    public double baselineScore() {
        return baselineScore;
    }

    /** How many model calls the optimization made. */
    public int modelCalls() {
        return modelCalls;
    }

    /** The system message: the instruction followed by the examples. */
    public String systemMessage() {
        return render(instruction, demos);
    }

    static String render(String instruction, List<Demo> demos) {
        if (demos.isEmpty()) {
            return instruction;
        }
        StringBuilder sb = new StringBuilder(instruction).append("\n\nExamples:");
        for (Demo demo : demos) {
            sb.append("\n\nInput:\n").append(demo.input()).append("\nOutput:\n").append(demo.output());
        }
        return sb.toString();
    }

    /** Writes this prompt as JSON. */
    public String toJson() {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("version", FORMAT_VERSION);
        root.put("instruction", instruction);
        ArrayNode array = root.putArray("demos");
        for (Demo demo : demos) {
            array.addObject().put("input", demo.input()).put("output", demo.output());
        }
        root.put("score", score);
        root.put("baselineScore", baselineScore);
        root.put("modelCalls", modelCalls);
        try {
            return MAPPER.writeValueAsString(root);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads a prompt written by {@link #toJson()}. */
    public static OptimizedPrompt fromJson(String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(ensureNotNull(json, "json"));
        } catch (IOException e) {
            throw new IllegalArgumentException("not a valid optimized prompt: " + e.getMessage(), e);
        }
        if (root == null || !root.isObject() || !root.path("instruction").isTextual()) {
            throw new IllegalArgumentException("not a valid optimized prompt: instruction is missing");
        }
        int version = root.path("version").asInt(FORMAT_VERSION);
        if (version > FORMAT_VERSION) {
            throw new IllegalArgumentException("optimized prompt format version " + version + " is newer than "
                    + FORMAT_VERSION + ", the newest this version can read");
        }
        List<Demo> demos = new ArrayList<>();
        for (JsonNode d : root.path("demos")) {
            if (!d.path("input").isTextual() || !d.path("output").isTextual()) {
                throw new IllegalArgumentException("not a valid optimized prompt: a demo needs input and output");
            }
            demos.add(new Demo(d.get("input").asText(), d.get("output").asText()));
        }
        return new OptimizedPrompt(
                root.get("instruction").asText(),
                demos,
                root.path("score").asDouble(),
                root.path("baselineScore").asDouble(),
                root.path("modelCalls").asInt());
    }

    /** Saves this prompt as UTF-8 JSON. */
    public void save(Path path) {
        try {
            Files.writeString(ensureNotNull(path, "path"), toJson(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Loads a prompt saved with {@link #save(Path)}. */
    public static OptimizedPrompt load(Path path) {
        try {
            return fromJson(Files.readString(ensureNotNull(path, "path"), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String toString() {
        return "OptimizedPrompt{demos=" + demos.size() + ", score=" + score + ", baselineScore=" + baselineScore
                + ", modelCalls=" + modelCalls + "}";
    }
}
