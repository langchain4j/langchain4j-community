package dev.langchain4j.community.rag.content.retriever.neo4j;

import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.model.openai.OpenAiChatModelName.GPT_4_O_MINI;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
class Neo4jKnowledgeGraphWriterLiveModelIT extends Neo4jKnowledgeGraphWriterBaseTest {

    @Override
    ChatModel getModel() {
        return OpenAiChatModel.builder()
                .baseUrl(System.getenv("OPENAI_BASE_URL"))
                .apiKey(System.getenv("OPENAI_API_KEY"))
                .organizationId(System.getenv("OPENAI_ORGANIZATION_ID"))
                .modelName(getOrDefault(System.getenv("OPENAI_MODEL"), GPT_4_O_MINI.toString()))
                .logRequests(true)
                .logResponses(true)
                .build();
    }
}
