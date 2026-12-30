# LangChain4j Community Prompt Optimizer

Finds few-shot examples that make a prompt score better on your own labelled data, instead of tuning
prompts by hand. The approach follows the bootstrap few-shot optimizer of [DSPy](https://github.com/stanfordnlp/dspy).

## How it works

1. Score the instruction alone on the dev examples. This is the baseline.
2. Run the model on the train examples with the instruction alone. Each output that passes the metric
   becomes a candidate example ("demo").
3. Build several sets of up to `maxDemos` demos, score each set on the dev examples, and keep the best.
   If no set beats the baseline, the instruction alone is kept.

The run never makes more than `maxModelCalls` model calls and, for a given `seed` and a deterministic
model, always gives the same result. Demos only come from the train examples, so the dev score is not
inflated by examples the prompt has already seen.

## Usage

```java
List<Example<String, String>> train = List.of(
        Example.of("name=Asha; city=Pune", "{\"name\":\"Asha\",\"city\":\"Pune\"}"),
        // ...
);
List<Example<String, String>> dev = ...; // held-out examples, not in train

OptimizedPrompt best = PromptOptimizer.builder()
        .chatModel(model)
        .instruction("Extract the requested fields from the input as JSON")
        .trainExamples(train)
        .devExamples(dev)
        .metric(Metrics.jsonFields("name", "city"))
        .maxModelCalls(200)
        .seed(42)
        .build()
        .optimize();

best.score();          // average metric score on the dev examples
best.baselineScore();  // the same for the instruction alone
best.save(Path.of("extractor-prompt.json"));
```

Use the result as the system message of an AI service, for example after loading it at startup:

```java
OptimizedPrompt prompt = OptimizedPrompt.load(Path.of("extractor-prompt.json"));

Extractor extractor = AiServices.builder(Extractor.class)
        .chatModel(model)
        .systemMessageProvider(memoryId -> prompt.systemMessage())
        .build();
```

Run the optimization with the same model and settings you use in production.

## Metrics

- `Metrics.exactMatch()`: 1.0 when the output equals the expected output (Strings are trimmed).
- `Metrics.jsonFields(String... fields)`: the share of JSON fields that match; all fields of the expected
  object when none are named. Output that is not a JSON object scores 0.0.
- Any lambda: `(example, output) -> score`, from 0.0 to 1.0.

For outputs that are not Strings, set `outputParser(text -> ...)`. A parser that throws, or a model call
that fails, scores 0.0.

## Options

| Option | Default | Meaning |
|---|---|---|
| `maxModelCalls` | 200 | Hard limit on model calls. Must be at least the number of dev examples. |
| `maxDemos` | 4 | Most examples in one prompt. |
| `candidates` | 6 | Demo sets to score, call limit permitting. |
| `demoThreshold` | 1.0 | Lowest metric score for a train output to become a demo. |
| `seed` | 0 | Seed for shuffling the train examples and drawing demo sets. |
| `inputFormatter` | `String.valueOf` | Turns an input into the user message. |

## Not included yet

- Instruction search (the model proposes instructions, each is scored on the dev examples).
- Multi-step programs and fine-tuning.
