package dev.langchain4j.community.prompt.optimizer;

import static dev.langchain4j.community.prompt.optimizer.FieldExtractingModel.json;
import static dev.langchain4j.community.prompt.optimizer.FieldExtractingModel.record;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.AiServices;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class PromptOptimizerTest {

    static final String INSTRUCTION = "Extract the requested fields from the input as JSON";
    static final String[] NAMES = {"Asha", "Bruno", "Chen", "Dana", "Eli", "Fatima", "Goran", "Hana", "Ivan", "Jun"};
    static final String[] CITIES = {"Pune", "Lyon", "Osaka", "Quito", "Riga", "Tunis", "Split", "Brno", "Kyiv", "Hue"};

    static List<Example<String, String>> examples(int from, int to) {
        List<Example<String, String>> list = new ArrayList<>();
        for (int i = from; i < to; i++) {
            String r = record(NAMES[i % NAMES.length] + i, CITIES[i % CITIES.length]);
            list.add(Example.of(r, json(r)));
        }
        return list;
    }

    /** Zero-shot, the model only gets records with an even index right. */
    static boolean evenIndex(String record) {
        String name = record.substring("name=".length(), record.indexOf(';'));
        return Integer.parseInt(name.replaceAll("\\D", "")) % 2 == 0;
    }

    static PromptOptimizer.Builder<String, String> builder(ChatModel model) {
        return PromptOptimizer.builder()
                .chatModel(model)
                .instruction(INSTRUCTION)
                .trainExamples(examples(0, 12))
                .devExamples(examples(100, 106))
                .metric(Metrics.jsonFields());
    }

    @Test
    void bootstrappedExamplesBeatTheInstructionAlone() {
        FieldExtractingModel model = new FieldExtractingModel(PromptOptimizerTest::evenIndex);

        OptimizedPrompt best = builder(model).build().optimize();

        assertEquals(0.5, best.baselineScore(), 1e-9, "zero-shot only the even dev records come back as JSON");
        assertEquals(1.0, best.score(), 1e-9);
        assertFalse(best.demos().isEmpty());
        assertTrue(best.demos().size() <= 4);
        Set<String> trainInputs = examples(0, 12).stream().map(Example::input).collect(Collectors.toSet());
        for (Demo demo : best.demos()) {
            assertTrue(trainInputs.contains(demo.input()), "demos come from the train examples only");
            assertTrue(evenIndex(demo.input()), "only outputs that passed the metric become demos");
            assertEquals(json(demo.input()), demo.output());
        }
        assertTrue(best.systemMessage().startsWith(INSTRUCTION + "\n\nExamples:"));
        assertEquals(model.calls, best.modelCalls());
    }

    @Test
    void neverMakesMoreModelCallsThanTheLimit() {
        for (int limit : new int[] {6, 7, 10, 13, 20, 50}) {
            FieldExtractingModel model = new FieldExtractingModel(PromptOptimizerTest::evenIndex);
            OptimizedPrompt best = builder(model).maxModelCalls(limit).build().optimize();
            assertTrue(model.calls <= limit, "limit " + limit + " but " + model.calls + " calls");
            assertEquals(model.calls, best.modelCalls());
        }
    }

    @Test
    void limitEqualToDevSizeOnlyScoresTheInstruction() {
        FieldExtractingModel model = new FieldExtractingModel(PromptOptimizerTest::evenIndex);
        OptimizedPrompt best = builder(model).maxModelCalls(6).build().optimize();
        assertEquals(6, best.modelCalls());
        assertTrue(best.demos().isEmpty());
        assertEquals(best.baselineScore(), best.score());
        assertEquals(INSTRUCTION, best.systemMessage());
    }

    @Test
    void sameSeedGivesTheSameResult() {
        String first = builder(new FieldExtractingModel(PromptOptimizerTest::evenIndex))
                .seed(7)
                .build()
                .optimize()
                .toJson();
        String second = builder(new FieldExtractingModel(PromptOptimizerTest::evenIndex))
                .seed(7)
                .build()
                .optimize()
                .toJson();
        assertEquals(first, second);
    }

    @Test
    void seedChangesWhichExamplesAreBootstrapped() {
        Set<String> firstDemos = new java.util.HashSet<>();
        for (long seed = 0; seed < 5; seed++) {
            OptimizedPrompt p = builder(new FieldExtractingModel(PromptOptimizerTest::evenIndex))
                    .seed(seed)
                    .maxDemos(1)
                    .candidates(1)
                    .build()
                    .optimize();
            firstDemos.add(p.demos().get(0).input());
        }
        assertTrue(firstDemos.size() > 1, "different seeds should draw different demos: " + firstDemos);
    }

    @Test
    void returnsTheInstructionAloneWhenNoOutputPasses() {
        FieldExtractingModel model = new FieldExtractingModel(record -> false);
        OptimizedPrompt best = builder(model).build().optimize();
        assertTrue(best.demos().isEmpty());
        assertEquals(best.baselineScore(), best.score());
        assertEquals(INSTRUCTION, best.systemMessage());
    }

    @Test
    void keepsTheBaselineWhenExamplesDoNotHelp() {
        // right zero-shot and with examples: demo sets only tie the baseline, and a tie keeps the shorter prompt
        FieldExtractingModel model = new FieldExtractingModel(record -> true);
        OptimizedPrompt best = builder(model).build().optimize();
        assertEquals(1.0, best.baselineScore());
        assertTrue(best.demos().isEmpty());
    }

    @Test
    void failedModelCallsScoreZero() {
        FieldExtractingModel model =
                new FieldExtractingModel(PromptOptimizerTest::evenIndex, record -> record.contains("Bruno"));
        OptimizedPrompt best = builder(model).build().optimize();
        assertTrue(best.score() < 1.0, "the dev record that always fails keeps the score below 1");
        assertTrue(best.score() > best.baselineScore());
    }

    @Test
    void lowerThresholdAcceptsPartlyRightOutputs() {
        // zero-shot never fully right, so with the default threshold nothing is bootstrapped
        FieldExtractingModel strict = new FieldExtractingModel(record -> false);
        assertTrue(builder(strict).build().optimize().demos().isEmpty());

        // a metric that gives prose answers 0.5 lets them through at threshold 0.5
        FieldExtractingModel lenient = new FieldExtractingModel(record -> false);
        OptimizedPrompt best = builder(lenient)
                .metric((example, output) -> output.startsWith("{") ? 1.0 : 0.5)
                .demoThreshold(0.5)
                .build()
                .optimize();
        assertFalse(best.demos().isEmpty());
        assertEquals(1.0, best.score());
    }

    @Test
    void metricScoresAreClampedAndNaNIsZero() {
        FieldExtractingModel model = new FieldExtractingModel(PromptOptimizerTest::evenIndex);
        OptimizedPrompt high = builder(model).metric((e, o) -> 5.0).build().optimize();
        assertEquals(1.0, high.baselineScore());
        OptimizedPrompt nan = builder(new FieldExtractingModel(PromptOptimizerTest::evenIndex))
                .metric((e, o) -> Double.NaN)
                .build()
                .optimize();
        assertEquals(0.0, nan.baselineScore());
        OptimizedPrompt negative = builder(new FieldExtractingModel(PromptOptimizerTest::evenIndex))
                .metric((e, o) -> -1.0)
                .build()
                .optimize();
        assertEquals(0.0, negative.baselineScore());
    }

    @Test
    void typedOutputsUseTheOutputParser() {
        // task: count the characters of the input; the model answers with a number
        ChatModel counter = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                String user = ((dev.langchain4j.data.message.UserMessage)
                                request.messages().get(1))
                        .singleText();
                String answer = user.startsWith("x") ? "not a number" : String.valueOf(user.length());
                return ChatResponse.builder().aiMessage(AiMessage.from(answer)).build();
            }
        };
        List<Example<String, Integer>> train =
                List.of(Example.of("abc", 3), Example.of("hello", 5), Example.of("xy", 2));
        List<Example<String, Integer>> dev = List.of(Example.of("four", 4), Example.of("xyz", 3));

        OptimizedPrompt best = PromptOptimizer.builder()
                .chatModel(counter)
                .instruction("Count the characters")
                .trainExamples(train)
                .devExamples(dev)
                .outputParser(text -> Integer.parseInt(text.trim()))
                .metric(Metrics.exactMatch())
                .build()
                .optimize();
        assertEquals(0.5, best.baselineScore(), "the unparsable answer scores 0");
    }

    @Test
    void customInputFormatterBuildsTheUserMessage() {
        FieldExtractingModel model = new FieldExtractingModel(record -> true);
        List<Example<String[], String>> train =
                List.of(Example.of(new String[] {"Asha", "Pune"}, json(record("Asha", "Pune"))));
        List<Example<String[], String>> dev =
                List.of(Example.of(new String[] {"Eli", "Riga"}, json(record("Eli", "Riga"))));
        OptimizedPrompt best = PromptOptimizer.builder()
                .chatModel(model)
                .instruction(INSTRUCTION)
                .trainExamples(train)
                .devExamples(dev)
                .inputFormatter(parts -> record(parts[0], parts[1]))
                .metric(Metrics.<String[]>jsonFields("name", "city"))
                .build()
                .optimize();
        assertEquals(1.0, best.score());
    }

    @Test
    void nonStringOutputsNeedAParser() {
        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> PromptOptimizer.builder()
                        .chatModel(new FieldExtractingModel(r -> true))
                        .instruction("Count")
                        .trainExamples(List.of(Example.of("abc", 3)))
                        .devExamples(List.of(Example.of("ab", 2)))
                        .metric(Metrics.exactMatch())
                        .build());
        assertTrue(e.getMessage().contains("outputParser"), e.getMessage());
    }

    @Test
    void validatesTheBuilder() {
        FieldExtractingModel model = new FieldExtractingModel(r -> true);
        assertThrows(IllegalArgumentException.class, () -> builder(null).build());
        assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).instruction(" ").build());
        assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).devExamples(List.of()).build());
        assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).metric(null).build());
        assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).maxModelCalls(0).build());
        assertThrows(
                IllegalArgumentException.class, () -> builder(model).maxDemos(0).build());
        assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).candidates(0).build());
        assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).demoThreshold(1.5).build());
        assertThrows(
                IllegalArgumentException.class,
                () -> PromptOptimizer.builder()
                        .chatModel(model)
                        .instruction(INSTRUCTION)
                        .trainExamples(List.<Example<String, String>>of())
                        .devExamples(examples(0, 1))
                        .metric(Metrics.exactMatch())
                        .build());
        IllegalArgumentException tooFew = assertThrows(
                IllegalArgumentException.class,
                () -> builder(model).maxModelCalls(5).build());
        assertTrue(tooFew.getMessage().contains("dev examples"), tooFew.getMessage());
    }

    @Test
    void emptyAndNullModelAnswersScoreAsEmptyText() {
        ChatModel silent = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                return ChatResponse.builder()
                        .aiMessage(AiMessage.from((String) null))
                        .build();
            }
        };
        OptimizedPrompt best = builder(silent).build().optimize();
        assertEquals(0.0, best.score());
    }

    interface Extractor {
        String extract(String input);
    }

    @Test
    void optimizedPromptIsUsedThroughAiServices() {
        FieldExtractingModel training = new FieldExtractingModel(PromptOptimizerTest::evenIndex);
        OptimizedPrompt best = builder(training).build().optimize();

        FieldExtractingModel production = new FieldExtractingModel(r -> false);
        Extractor extractor = AiServices.builder(Extractor.class)
                .chatModel(production)
                .systemMessageProvider(memoryId -> best.systemMessage())
                .build();

        String r = record("Kofi7", "Accra");
        assertEquals(json(r), extractor.extract(r), "with the examples the model answers in the right format");
        assertEquals(best.systemMessage(), production.systemMessages.get(0));
        assertNotEquals(INSTRUCTION, production.systemMessages.get(0));
    }
}
