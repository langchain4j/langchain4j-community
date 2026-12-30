package dev.langchain4j.community.prompt.optimizer;

import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import dev.langchain4j.Experimental;

/**
 * One labelled example for {@link PromptOptimizer}: an input and the output the model should produce for it.
 *
 * @param input    the input, turned into the user message by the optimizer's input formatter
 * @param expected the expected output, compared with the model's output by the {@link Metric}
 * @param <I>      input type
 * @param <O>      output type
 */
@Experimental
public record Example<I, O>(I input, O expected) {

    public Example {
        ensureNotNull(input, "input");
        ensureNotNull(expected, "expected");
    }

    public static <I, O> Example<I, O> of(I input, O expected) {
        return new Example<>(input, expected);
    }
}
