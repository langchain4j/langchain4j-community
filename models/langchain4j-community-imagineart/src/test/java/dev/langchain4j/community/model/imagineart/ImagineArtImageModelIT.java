package dev.langchain4j.community.model.imagineart;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.data.image.Image;
import dev.langchain4j.model.output.Response;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "IMAGINE_API_KEY", matches = ".+")
class ImagineArtImageModelIT {

    @Test
    void should_generate_image() {
        ImagineArtImageModel model = ImagineArtImageModel.builder()
                .apiKey(System.getenv("IMAGINE_API_KEY"))
                .aspectRatio("16:9")
                .timeout(Duration.ofSeconds(60))
                .logRequests(true)
                .logResponses(true)
                .build();

        Response<Image> response = model.generate("A lighthouse at dawn, watercolor");

        assertThat(response.content().url()).isNotNull();
    }
}
