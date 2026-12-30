package dev.langchain4j.community.prompt.optimizer;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * A deterministic stand-in for a model that extracts fields from "name=...; city=..." records.
 * Without examples in its system message it gets the format right only for inputs that pass {@code zeroShotRight};
 * with at least one example it always answers in the right format.
 */
class FieldExtractingModel implements ChatModel {

    private final Predicate<String> zeroShotRight;
    private final Predicate<String> fails;
    final List<String> systemMessages = new ArrayList<>();
    int calls;

    FieldExtractingModel(Predicate<String> zeroShotRight) {
        this(zeroShotRight, input -> false);
    }

    FieldExtractingModel(Predicate<String> zeroShotRight, Predicate<String> fails) {
        this.zeroShotRight = zeroShotRight;
        this.fails = fails;
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        calls++;
        String system = "";
        String user = "";
        for (ChatMessage m : request.messages()) {
            if (m instanceof SystemMessage s) {
                system = s.text();
            } else if (m instanceof UserMessage u) {
                user = u.singleText();
            }
        }
        systemMessages.add(system);
        if (fails.test(user)) {
            throw new IllegalStateException("provider error");
        }
        boolean hasExamples = system.contains("Examples:");
        String answer = hasExamples || zeroShotRight.test(user) ? json(user) : prose(user);
        return ChatResponse.builder().aiMessage(AiMessage.from(answer)).build();
    }

    static String record(String name, String city) {
        return "name=" + name + "; city=" + city;
    }

    static String json(String record) {
        return "{\"name\":\"" + field(record, "name") + "\",\"city\":\"" + field(record, "city") + "\"}";
    }

    private static String prose(String record) {
        return "The name is " + field(record, "name") + ".";
    }

    private static String field(String record, String key) {
        for (String part : record.split(";")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length == 2 && kv[0].equals(key)) {
                return kv[1];
            }
        }
        return "";
    }
}
