package dev.langchain4j.community.prompt.optimizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OptimizedPromptTest {

    @TempDir
    Path dir;

    static OptimizedPrompt prompt() {
        return new OptimizedPrompt(
                "Extract the requested fields from the input as JSON",
                List.of(
                        new Demo("name=Asha; city=Pune", "{\"name\":\"Asha\"}"),
                        new Demo("name=Eli", "{\"name\":\"Eli\"}")),
                0.9,
                0.6,
                42);
    }

    @Test
    void systemMessageListsTheExamplesAfterTheInstruction() {
        assertEquals(
                "Extract the requested fields from the input as JSON\n\nExamples:"
                        + "\n\nInput:\nname=Asha; city=Pune\nOutput:\n{\"name\":\"Asha\"}"
                        + "\n\nInput:\nname=Eli\nOutput:\n{\"name\":\"Eli\"}",
                prompt().systemMessage());
    }

    @Test
    void savesAndLoadsAsJson() {
        Path file = dir.resolve("prompt.json");
        OptimizedPrompt original = prompt();
        original.save(file);
        OptimizedPrompt loaded = OptimizedPrompt.load(file);

        assertEquals(original.instruction(), loaded.instruction());
        assertEquals(original.demos(), loaded.demos());
        assertEquals(original.score(), loaded.score());
        assertEquals(original.baselineScore(), loaded.baselineScore());
        assertEquals(original.modelCalls(), loaded.modelCalls());
        assertEquals(original.systemMessage(), loaded.systemMessage());
        assertEquals(original.toJson(), loaded.toJson());
        assertTrue(original.toJson().contains("\"version\" : 1"), original.toJson());
    }

    @Test
    void readsAFileWithoutVersionOrScores() {
        OptimizedPrompt p = OptimizedPrompt.fromJson("{\"instruction\":\"Do it\"}");
        assertEquals("Do it", p.systemMessage());
        assertTrue(p.demos().isEmpty());
        assertEquals(0.0, p.score());
    }

    @Test
    void rejectsInvalidJson() {
        assertThrows(IllegalArgumentException.class, () -> OptimizedPrompt.fromJson("{not json"));
        assertThrows(IllegalArgumentException.class, () -> OptimizedPrompt.fromJson("[]"));
        assertThrows(IllegalArgumentException.class, () -> OptimizedPrompt.fromJson("{\"instruction\":3}"));
        assertThrows(IllegalArgumentException.class, () -> OptimizedPrompt.fromJson(""));
        assertThrows(
                IllegalArgumentException.class,
                () -> OptimizedPrompt.fromJson("{\"instruction\":\"x\",\"demos\":[{\"input\":\"a\"}]}"));
        assertThrows(
                IllegalArgumentException.class,
                () -> OptimizedPrompt.fromJson("{\"instruction\":\"x\",\"demos\":[{\"output\":\"a\"}]}"));
        IllegalArgumentException newer = assertThrows(
                IllegalArgumentException.class,
                () -> OptimizedPrompt.fromJson("{\"version\":2,\"instruction\":\"x\"}"));
        assertTrue(newer.getMessage().contains("newer"), newer.getMessage());
    }

    @Test
    void loadAndSaveReportMissingFiles() {
        assertThrows(UncheckedIOException.class, () -> OptimizedPrompt.load(dir.resolve("missing.json")));
        assertThrows(UncheckedIOException.class, () -> prompt().save(dir.resolve("no/such/dir/prompt.json")));
    }

    @Test
    void toStringShowsTheScores() {
        assertEquals("OptimizedPrompt{demos=2, score=0.9, baselineScore=0.6, modelCalls=42}", prompt().toString());
    }
}
