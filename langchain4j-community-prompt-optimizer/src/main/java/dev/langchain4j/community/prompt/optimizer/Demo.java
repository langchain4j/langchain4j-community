package dev.langchain4j.community.prompt.optimizer;

import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import dev.langchain4j.Experimental;

/**
 * A few-shot example in an {@link OptimizedPrompt}: an input as it was sent to the model and the
 * output the model gave, which passed the metric.
 *
 * @param input  the formatted input
 * @param output the model's raw output
 */
@Experimental
public record Demo(String input, String output) {

    public Demo {
        ensureNotNull(input, "input");
        ensureNotNull(output, "output");
    }
}
