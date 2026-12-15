package dev.langchain4j.community.browser.playwright;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.junit.UsePlaywright;
import org.junit.jupiter.api.Test;

@UsePlaywright
class PlaywrightBrowserExecutionEngineIT {

    @Test
    void should_exec_actions(Browser browser) {
        PlaywrightBrowserExecutionEngine engine =
                PlaywrightBrowserExecutionEngine.builder().browser(browser).build();

        engine.navigate("https://docs.langchain4j.dev/");

        assertThat(engine.getTitle()).contains("LangChain4j");
        assertThat(engine.getHtml()).contains("Java");
        assertThat(engine.getText()).contains("LLM");
    }
}
