package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.internal.Utils.isNotNullOrBlank;
import static dev.langchain4j.internal.Utils.isNullOrBlank;
import static dev.langchain4j.internal.Utils.isNullOrEmpty;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.community.model.xinference.client.chat.message.FunctionCall;
import dev.langchain4j.community.model.xinference.client.chat.message.ToolCall;
import dev.langchain4j.community.model.xinference.client.utils.JsonUtil;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialToolCall;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class XinferenceStreamingToolCalls {

    private static final ObjectReader ARGUMENTS =
            JsonUtil.getObjectMapper().reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final Map<Integer, Call> calls = new TreeMap<>();
    private final Map<String, Integer> indexes = new HashMap<>();
    private final Map<Integer, Integer> unindexedPositions = new HashMap<>();

    synchronized PartialToolCall append(ToolCall delta, int position) {
        int index = indexOf(delta, position);
        if (delta.getIndex() == null) {
            unindexedPositions.put(position, index);
        }
        if (isNotNullOrBlank(delta.getId())) {
            indexes.put(delta.getId(), index);
        }
        return calls.computeIfAbsent(index, Call::new).append(delta);
    }

    private int indexOf(ToolCall delta, int position) {
        Integer index = delta.getIndex();
        Integer known = indexes.get(delta.getId());
        if (index != null) {
            if (index < 0) {
                throw new IllegalArgumentException("Negative tool call index: " + index);
            }
            if (known != null && !known.equals(index)) {
                throw new LangChain4jException("Tool call ID changed index");
            }
            return index;
        }
        if (known != null) {
            return known;
        }
        // Legacy deltas can omit the index. Prefer a known ID and use position for anonymous continuations.
        int candidate = unindexedPositions.getOrDefault(position, position);
        while (calls.containsKey(candidate) && !calls.get(candidate).accepts(delta)) {
            candidate++;
        }
        return candidate;
    }

    synchronized List<CompleteToolCall> snapshot(boolean validateArguments) {
        return calls.values().stream()
                .map(call -> call.build(validateArguments))
                .toList();
    }

    private static final class Call {
        private final int index;
        private String id;
        private String name;
        private final StringBuilder arguments = new StringBuilder();

        Call(int index) {
            this.index = index;
        }

        boolean accepts(ToolCall delta) {
            if (id != null && isNotNullOrBlank(delta.getId()) && !id.equals(delta.getId())) {
                return false;
            }
            FunctionCall function = delta.getFunction();
            if (delta.getIndex() == null
                    && id == null
                    && isNotNullOrBlank(delta.getId())
                    && function != null
                    && isNotNullOrBlank(function.getArguments())
                    && hasCompleteArguments()) {
                // A new ID with fresh arguments cannot extend an already complete anonymous object.
                return false;
            }
            return function == null
                    || name == null
                    || isNullOrBlank(function.getName())
                    || name.equals(function.getName());
        }

        PartialToolCall append(ToolCall delta) {
            if (!accepts(delta)) {
                throw new LangChain4jException("Conflicting tool call identity at index " + index);
            }
            if (isNotNullOrBlank(delta.getId())) {
                id = delta.getId();
            }
            FunctionCall function = delta.getFunction();
            if (function == null) {
                return null;
            }
            if (isNotNullOrBlank(function.getName())) {
                name = function.getName();
            }
            String fragment = function.getArguments();
            // Preserve whitespace inside unfinished JSON, including string values.
            if (isNullOrEmpty(fragment) || (fragment.isBlank() && hasCompleteArguments())) {
                return null;
            }
            arguments.append(fragment);
            return PartialToolCall.builder()
                    .index(index)
                    .id(id)
                    .name(name)
                    .partialArguments(fragment)
                    .build();
        }

        boolean hasCompleteArguments() {
            int end = arguments.length() - 1;
            while (end >= 0 && Character.isWhitespace(arguments.charAt(end))) {
                end--;
            }
            if (end < 0 || arguments.charAt(end) != '}') {
                return false;
            }
            try {
                var node = ARGUMENTS.readTree(arguments.toString());
                return node != null && node.isObject();
            } catch (JsonProcessingException incomplete) {
                return false;
            }
        }

        CompleteToolCall build(boolean validateArguments) {
            if (validateArguments && !arguments.isEmpty() && !hasCompleteArguments()) {
                throw new LangChain4jException("Invalid tool call arguments at index " + index);
            }
            if (name == null) {
                throw new LangChain4jException("Missing Xinference tool call name");
            }
            return new CompleteToolCall(
                    index,
                    ToolExecutionRequest.builder()
                            .id(id)
                            .name(name)
                            .arguments(arguments.isEmpty() ? "{}" : arguments.toString())
                            .build());
        }
    }
}
