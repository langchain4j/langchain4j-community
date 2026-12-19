package dev.langchain4j.community.outputgate;

import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.internal.ValidationUtils.ensureNotNull;

import dev.langchain4j.Experimental;
import dev.langchain4j.guardrail.ToolOutputGuardrail;
import dev.langchain4j.guardrail.ToolOutputGuardrailRequest;
import dev.langchain4j.guardrail.ToolOutputGuardrailResult;
import io.github.ravismash.outputgate.Contract;
import io.github.ravismash.outputgate.EvalContext;
import io.github.ravismash.outputgate.SourceDocument;
import io.github.ravismash.outputgate.Verdict;
import io.github.ravismash.outputgate.Violation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A {@link ToolOutputGuardrail} that checks the structured (JSON) result of a tool against an
 * <a href="https://github.com/ravismash/outputgate">outputgate</a> {@link Contract} before the model
 * sees it.
 * <p>
 * A schema-valid tool result can still be wrong: line values that don't add up to the total, an ID
 * in the wrong format, a figure that is not in the source it claims to quote. A contract checks
 * those things with deterministic gates, so the same result always gets the same verdict.
 * <p>
 * When the result passes, it reaches the model unchanged. When it fails, by default the result is
 * replaced by an error tool result that lists every violation by field path, so the model can call
 * the tool again or tell the user; with {@link Builder#fatalOnViolation(boolean)
 * fatalOnViolation(true)} the AI service invocation is aborted instead.
 * <p>
 * A contract can apply to every tool ({@link Builder#contract(Contract)}) or to one tool by name
 * ({@link Builder#contract(String, Contract)}); a tool's own contract wins. Results of tools without
 * a contract, and error results, are passed on unchecked.
 * <p>
 * The guardrail is immutable and can be shared by every tool and invocation, as long as the
 * contracts and the source function are thread-safe.
 */
@Experimental
public class OutputgateToolOutputGuardrail implements ToolOutputGuardrail {

    private final Contract defaultContract;
    private final Map<String, Contract> toolContracts;
    private final Function<ToolOutputGuardrailRequest, SourceDocument> source;
    private final boolean fatalOnViolation;
    private final BiFunction<String, Verdict, String> failureMessage;

    /**
     * Creates a guardrail that checks the result of every tool against one contract.
     *
     * @param contract the contract every tool result must pass
     */
    public OutputgateToolOutputGuardrail(Contract contract) {
        this(builder().contract(contract));
    }

    private OutputgateToolOutputGuardrail(Builder builder) {
        this.defaultContract = builder.defaultContract;
        this.toolContracts = Map.copyOf(builder.toolContracts);
        if (defaultContract == null && toolContracts.isEmpty()) {
            throw new IllegalArgumentException("at least one contract is required");
        }
        this.source = ensureNotNull(builder.source, "source");
        this.fatalOnViolation = builder.fatalOnViolation;
        this.failureMessage = ensureNotNull(builder.failureMessage, "failureMessage");
    }

    public static Builder builder() {
        return new Builder();
    }

    @Override
    public ToolOutputGuardrailResult validate(ToolOutputGuardrailRequest request) {
        ensureNotNull(request, "request");
        Contract contract = toolContracts.getOrDefault(request.toolName(), defaultContract);
        if (contract == null || request.isError()) {
            return success();
        }

        String text = request.text();
        if (text.isBlank()) {
            String message = "The tool " + request.toolName() + " returned no text to check against its contract.";
            return fatalOnViolation ? fatal(message) : failure(message);
        }

        Verdict verdict = contract.evaluate(text, context(request));
        if (verdict.passed()) {
            return success();
        }
        String message = failureMessage.apply(request.toolName(), verdict);
        return fatalOnViolation ? fatal(message) : failure(message);
    }

    private EvalContext context(ToolOutputGuardrailRequest request) {
        SourceDocument document = source.apply(request);
        return document == null ? EvalContext.empty() : EvalContext.empty().withSource(document);
    }

    /**
     * The default failure message: the tool's name, every violation on its own line, then what the
     * model can do next. It is sent to the model in place of the tool result.
     *
     * @param toolName the name of the tool
     * @param verdict the failed verdict
     * @return the failure message
     */
    public static String defaultFailureMessage(String toolName, Verdict verdict) {
        return "The result of the tool " + toolName + " was withheld because it did not pass these checks:\n"
                + bulletList(verdict.violations())
                + "\nDo not use that result. Call the tool again if different arguments can help, or tell the user"
                + " the data could not be verified.";
    }

    private static String bulletList(List<Violation> violations) {
        return violations.stream().map(violation -> "- " + line(violation)).collect(Collectors.joining("\n"));
    }

    private static String line(Violation violation) {
        return violation.path().isEmpty()
                ? violation.message() + " (" + violation.gate() + ")"
                : violation.path() + ": " + violation.message() + " (" + violation.gate() + ")";
    }

    public static class Builder {

        private Contract defaultContract;
        private final Map<String, Contract> toolContracts = new HashMap<>();
        private Function<ToolOutputGuardrailRequest, SourceDocument> source = request -> null;
        private boolean fatalOnViolation;
        private BiFunction<String, Verdict, String> failureMessage =
                OutputgateToolOutputGuardrail::defaultFailureMessage;

        private Builder() {}

        /**
         * @param contract the contract for the results of tools that have no contract of their own
         * @return this builder
         */
        public Builder contract(Contract contract) {
            this.defaultContract = ensureNotNull(contract, "contract");
            return this;
        }

        /**
         * @param toolName the name of the tool, as in its {@code ToolSpecification}
         * @param contract the contract the results of that tool must pass; replaces one set before
         *     for the same tool
         * @return this builder
         */
        public Builder contract(String toolName, Contract contract) {
            toolContracts.put(ensureNotBlank(toolName, "toolName"), ensureNotNull(contract, "contract"));
            return this;
        }

        /**
         * Where to find the source document for gates that check quotes against it, such as a
         * grounded {@code ProvenanceGate}. The function may return {@code null} when there is none.
         *
         * @param source the source function
         * @return this builder
         */
        public Builder source(Function<ToolOutputGuardrailRequest, SourceDocument> source) {
            this.source = source;
            return this;
        }

        /**
         * @param fatalOnViolation {@code false} (default) to send the violations to the model as an
         *     error tool result, {@code true} to abort the AI service invocation
         * @return this builder
         */
        public Builder fatalOnViolation(boolean fatalOnViolation) {
            this.fatalOnViolation = fatalOnViolation;
            return this;
        }

        /**
         * The message is sent to the model verbatim. Violation messages can include values from the
         * tool result (for example the two sides of a failed sum); when the result must not reach
         * the model at all, write a message from {@link Violation#path()} and
         * {@link Violation#gate()} only.
         *
         * @param failureMessage builds the failure message from the tool name and the failed
         *     verdict; defaults to {@link #defaultFailureMessage(String, Verdict)}
         * @return this builder
         */
        public Builder failureMessage(BiFunction<String, Verdict, String> failureMessage) {
            this.failureMessage = failureMessage;
            return this;
        }

        public OutputgateToolOutputGuardrail build() {
            return new OutputgateToolOutputGuardrail(this);
        }
    }
}
