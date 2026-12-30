package dev.langchain4j.community.prompt.optimizer;

import dev.langchain4j.Experimental;

/**
 * Scores the model's output for one example. Scores go from 0.0 (wrong) to 1.0 (right).
 * See {@link Metrics} for built-in metrics.
 *
 * @param <I> input type
 * @param <O> output type
 */
@Experimental
@FunctionalInterface
public interface Metric<I, O> {

    /**
     * @param example the example, with its expected output
     * @param output  the model's output, parsed by the optimizer's output parser
     * @return a score between 0.0 and 1.0
     */
    double score(Example<I, O> example, O output);
}
