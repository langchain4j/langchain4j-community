package dev.langchain4j.community.web.search.automatio;

import dev.langchain4j.web.search.WebSearchEngine;
import dev.langchain4j.web.search.WebSearchEngineIT;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "AUTOMATIO_API_KEY", matches = ".+")
class AutomatioWebSearchEngineIT extends WebSearchEngineIT {

    @Override
    protected WebSearchEngine searchEngine() {
        return AutomatioWebSearchEngine.withApiKey(System.getenv("AUTOMATIO_API_KEY"));
    }
}
