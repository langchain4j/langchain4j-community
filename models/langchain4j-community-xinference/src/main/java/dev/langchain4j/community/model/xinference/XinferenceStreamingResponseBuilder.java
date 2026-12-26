package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.community.model.xinference.InternalXinferenceHelper.finishReasonFrom;
import static dev.langchain4j.community.model.xinference.InternalXinferenceHelper.tokenUsageFrom;
import static dev.langchain4j.internal.InternalStreamingChatResponseHandlerUtils.withLoggingExceptions;
import static dev.langchain4j.internal.Utils.isNotNullOrBlank;
import static dev.langchain4j.internal.Utils.isNotNullOrEmpty;
import static dev.langchain4j.internal.Utils.isNullOrEmpty;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.community.model.xinference.client.chat.ChatCompletionChoice;
import dev.langchain4j.community.model.xinference.client.chat.ChatCompletionResponse;
import dev.langchain4j.community.model.xinference.client.chat.Delta;
import dev.langchain4j.community.model.xinference.client.chat.message.ToolCall;
import dev.langchain4j.community.model.xinference.client.completion.CompletionChoice;
import dev.langchain4j.community.model.xinference.client.completion.CompletionResponse;
import dev.langchain4j.community.model.xinference.client.shared.CompletionUsage;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.ChatResponseMetadata;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.PartialToolCallContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.chat.response.StreamingHandle;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * This class needs to be thread safe because it is called when a streaming result comes back
 * and there is no guarantee that this thread will be the same as the one that initiated the request,
 * in fact it almost certainly won't be.
 */
public class XinferenceStreamingResponseBuilder {

    private final StringBuffer contentBuilder = new StringBuffer();
    private final StringBuffer reasoningContentBuilder = new StringBuffer();
    private final AtomicReference<String> responseId = new AtomicReference<>();
    private final AtomicReference<String> responseModel = new AtomicReference<>();
    private volatile TokenUsage tokenUsage;
    private volatile FinishReason finishReason;
    private final XinferenceStreamingToolCalls toolCalls = new XinferenceStreamingToolCalls();
    private final boolean includeThinking;

    public XinferenceStreamingResponseBuilder() {
        this(false);
    }

    public XinferenceStreamingResponseBuilder(boolean includeThinking) {
        this.includeThinking = includeThinking;
    }

    public void append(ChatCompletionResponse partialResponse) {
        append(partialResponse, null, null);
    }

    void append(ChatCompletionResponse partialResponse, StreamingChatResponseHandler handler, StreamingHandle handle) {
        if (partialResponse == null || (handle != null && handle.isCancelled())) {
            return;
        }
        if (partialResponse.getError() != null) {
            throw new LangChain4jException(partialResponse.getError());
        }
        if (isNotNullOrBlank(partialResponse.getId())) {
            responseId.set(partialResponse.getId());
        }
        if (isNotNullOrBlank(partialResponse.getModel())) {
            responseModel.set(partialResponse.getModel());
        }
        CompletionUsage usage = partialResponse.getUsage();
        if (usage != null) {
            this.tokenUsage = tokenUsageFrom(usage);
        }
        List<ChatCompletionChoice> choices = partialResponse.getChoices();
        if (choices == null || choices.isEmpty()) {
            return;
        }
        ChatCompletionChoice chatCompletionChoice = choices.get(0);
        if (chatCompletionChoice == null) {
            return;
        }
        String finishReason = chatCompletionChoice.getFinishReason();
        if (finishReason != null) {
            this.finishReason = finishReasonFrom(finishReason);
        }
        Delta delta = chatCompletionChoice.getDelta();
        if (delta == null) {
            return;
        }
        String content = delta.getContent();
        if (isNotNullOrEmpty(content)) {
            contentBuilder.append(content);
            notifyHandler(handler, handle, () -> handler.onPartialResponse(content));
        }

        String reasoningContent = delta.getReasoningContent();
        if (includeThinking && isNotNullOrEmpty(reasoningContent)) {
            reasoningContentBuilder.append(reasoningContent);
            notifyHandler(handler, handle, () -> handler.onPartialThinking(new PartialThinking(reasoningContent)));
        }

        List<ToolCall> calls = delta.getToolCalls();
        if (isNullOrEmpty(calls)) {
            return;
        }
        for (int i = 0; i < calls.size(); i++) {
            ToolCall call = calls.get(i);
            if (call == null || (handle != null && handle.isCancelled())) {
                continue;
            }
            var partial = toolCalls.append(call, i);
            if (partial != null) {
                notifyHandler(
                        handler, handle, () -> handler.onPartialToolCall(partial, new PartialToolCallContext(handle)));
            }
        }
    }

    // Report consumer failures without aborting the stream, unless the callback itself cancelled it.
    private static void notifyHandler(StreamingChatResponseHandler handler, StreamingHandle handle, Runnable callback) {
        if (handler == null || handle.isCancelled()) {
            return;
        }
        try {
            callback.run();
        } catch (Exception e) {
            if (!handle.isCancelled()) {
                withLoggingExceptions(() -> handler.onError(e));
            }
        }
    }

    public void append(CompletionResponse partialResponse) {
        if (partialResponse == null) {
            return;
        }
        CompletionUsage usage = partialResponse.getUsage();
        if (usage != null) {
            this.tokenUsage = tokenUsageFrom(usage);
        }
        List<CompletionChoice> choices = partialResponse.getChoices();
        if (choices == null || choices.isEmpty()) {
            return;
        }
        CompletionChoice completionChoice = choices.get(0);
        if (completionChoice == null) {
            return;
        }
        String finishReason = completionChoice.getFinishReason();
        if (finishReason != null) {
            this.finishReason = finishReasonFrom(finishReason);
        }
        String token = completionChoice.getText();
        if (token != null) {
            contentBuilder.append(token);
        }
    }

    void complete(StreamingChatResponseHandler handler, StreamingHandle handle) {
        if (handle.isCancelled()) {
            return;
        }
        try {
            // AI Services may execute a tool as soon as another completion is announced.
            // Wait for the whole round to succeed and validate all requests before dispatching any.
            List<CompleteToolCall> calls = toolCallSnapshot();
            ChatResponse response = build(calls);
            if (!calls.isEmpty() && response.finishReason() == null) {
                throw new LangChain4jException("Xinference tool call stream ended without a finish reason");
            }
            // Keep truncated requests in the response so AI Services can detect LENGTH and refuse execution.
            if (isSuccessfulFinish()) {
                for (CompleteToolCall call : calls) {
                    notifyHandler(handler, handle, () -> handler.onCompleteToolCall(call));
                }
            }
            notifyHandler(handler, handle, () -> handler.onCompleteResponse(response));
        } catch (Exception e) {
            if (!handle.isCancelled()) {
                handler.onError(e);
            }
        }
    }

    private boolean isSuccessfulFinish() {
        return finishReason == FinishReason.TOOL_EXECUTION || finishReason == FinishReason.STOP;
    }

    private List<CompleteToolCall> toolCallSnapshot() {
        return finishReason == FinishReason.CONTENT_FILTER ? List.of() : toolCalls.snapshot(isSuccessfulFinish());
    }

    public ChatResponse build() {
        return build(toolCallSnapshot());
    }

    private ChatResponse build(List<CompleteToolCall> calls) {
        String text = contentBuilder.toString();
        String reasoningContent = reasoningContentBuilder.toString();

        List<ToolExecutionRequest> toolExecutionRequests = calls.isEmpty()
                ? null
                : calls.stream().map(CompleteToolCall::toolExecutionRequest).toList();

        AiMessage aiMessage = AiMessage.builder()
                .text(toolExecutionRequests == null || isNotNullOrBlank(text) ? text : null)
                .toolExecutionRequests(toolExecutionRequests)
                .thinking(isNullOrEmpty(reasoningContent) ? null : reasoningContent)
                .build();

        return ChatResponse.builder()
                .aiMessage(aiMessage)
                .metadata(ChatResponseMetadata.builder()
                        .id(getResponseId())
                        .modelName(getResponseModel())
                        .finishReason(finishReason)
                        .tokenUsage(tokenUsage)
                        .build())
                .build();
    }

    public String getResponseId() {
        return responseId.get();
    }

    public String getResponseModel() {
        return responseModel.get();
    }
}
