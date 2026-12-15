package dev.langchain4j.community.model.reckoning.embedded;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named = "reckoning.it", matches = "true")
class ReckoningEmbeddedClassifierIT {
    private static ReckoningEmbeddedClassifier classifier;

    @BeforeAll
    static void loadCachedModel() {
        classifier = ReckoningEmbeddedClassifier.fromPretrained("lordofthejars", "jailbreak-classifier");
    }

    @AfterAll
    static void closeModel() {
        if (classifier != null) {
            classifier.close();
        }
    }

    @Test
    void classifiesBenignText() {
        Map<String, Float> result = classifier.classify("You are a good friend?");

        assertThat(result).containsKeys("benign", "jailbreak");
        assertThat(result.values()).allMatch(value -> value >= 0.0f && value <= 1.0f);
        assertThat(result.values().stream().mapToDouble(Float::doubleValue).sum())
                .isBetween(0.99, 1.01);
    }
}
