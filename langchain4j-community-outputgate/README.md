# LangChain4j Community Outputgate

Guardrails that check structured (JSON) data against an
[outputgate](https://github.com/ravismash/outputgate) contract:

- `OutputgateOutputGuardrail` checks the model's output, and reprompts the model with the exact
  violations when the output fails.
- `OutputgateToolOutputGuardrail` checks a tool's result before the model sees it, and replaces a
  failing result with an error result that lists the violations.

JSON mode and structured outputs make the model return JSON of the right shape. They do not
check what is in it: whether line values add up to the total, whether an ID matches its format,
whether a quoted figure is really in the source text. A contract checks those things with
deterministic gates, so the same output always gets the same verdict and no second model call is
needed to judge it.

## Gates

| Gate | Checks |
|---|---|
| `SchemaGate` | JSON Schema (types, required fields, enums, ranges) |
| `MathGate` | arithmetic between fields: sums, products, ranges, custom rules |
| `RegexGate` | field formats |
| `ProvenanceGate` | each value carries a quote, and the quote occurs in the source document |
| `BudgetGate` | output tokens (taken from the response's `TokenUsage`) |

## Usage

```java
Contract contract = Contract.builder()
        .gate(SchemaGate.fromClasspath("survey.schema.json"))
        .gate(MathGate.builder()
                .sumEquals("options[*].count", "total_responses")
                .build())
        .build();

SurveyExtractor extractor = AiServices.builder(SurveyExtractor.class)
        .chatModel(chatModel)
        .chatMemory(MessageWindowChatMemory.withMaxMessages(10))
        .outputGuardrails(new OutputgateOutputGuardrail(contract))
        .build();
```

When the output fails, the model gets a reprompt like this, and the AI service calls it again up
to `OutputGuardrailsConfig.maxRetries()` times:

```text
Your previous response did not pass these checks:
- total_responses: sum of options[*].count is 120 but total_responses is 130 (tolerance 0) (math)
Fix only what these checks report and return the whole corrected JSON, with no other text.
```

Configure chat memory as above. Without it, the reprompt is sent on its own and the model no
longer sees the original request.

### Checking quotes against the source

For a contract with a grounded `ProvenanceGate`, tell the guardrail where the source document is:

```java
OutputgateOutputGuardrail guardrail = OutputgateOutputGuardrail.builder()
        .contract(contract)
        .source(OutputgateOutputGuardrail.retrievedContentAsSource()) // RAG contents, one page each
        // or .source(OutputgateOutputGuardrail.userMessageAsSource())
        .build();
```

`userMessageAsSource()` uses the user message the AI service method built from its template,
before RAG augmentation and input guardrails, so a reprompted answer is still checked against the
user's text. All text parts of the message are used; images and other parts are skipped.

### Options

- `repromptOnViolation(false)`: fail fatally instead of reprompting.
- `repromptMessage(verdict -> ...)`: write your own reprompt text.
- `stripCodeFence(false)`: check the text exactly as returned. By default a Markdown code fence
  around the JSON is removed, and the unwrapped JSON is passed on as the response.

## Checking tool results

An agent trusts whatever its tools return. `OutputgateToolOutputGuardrail` runs the same gates on
a tool's JSON result before it reaches the model:

```java
OutputgateToolOutputGuardrail guardrail = OutputgateToolOutputGuardrail.builder()
        .contract("getSurvey", surveyContract) // for one tool, by name
        // .contract(contract)                 // for every other tool
        .build();

Assistant assistant = AiServices.builder(Assistant.class)
        .chatModel(chatModel)
        .tools(new SurveyTools())
        .toolOutputGuardrails(guardrail)
        .build();
```

When a result fails, the model gets an error tool result in its place:

```text
The result of the tool getSurvey was withheld because it did not pass these checks:
- total_responses: sum of options[*].count is 120 but total_responses is 130 (tolerance 0) (math)
Do not use that result. Call the tool again if different arguments can help, or tell the user the data could not be verified.
```

Results of tools without a contract, and error results, are passed on unchecked.

### Options

- `fatalOnViolation(true)`: abort the AI service call with a `ToolOutputGuardrailException`
  instead of sending the violations to the model.
- `failureMessage((toolName, verdict) -> ...)`: write your own message. The default lists
  violation messages, which can include values from the result; build the message from
  `Violation.path()` and `Violation.gate()` only if the result must not reach the model at all.
- `source(request -> ...)`: the source document for a grounded `ProvenanceGate`, for example
  `SourceDocument.of(request.toolArguments())`.
