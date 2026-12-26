package dev.langchain4j.community.model.xinference;

import static dev.langchain4j.community.model.xinference.InternalXinferenceHelper.toTools;
import static dev.langchain4j.community.model.xinference.InternalXinferenceHelper.toXinferenceMessages;
import static dev.langchain4j.internal.Utils.copy;
import static dev.langchain4j.internal.Utils.getOrDefault;
import static dev.langchain4j.internal.ValidationUtils.ensureNotBlank;
import static dev.langchain4j.spi.ServiceHelper.loadFactories;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.community.model.xinference.client.ResponseHandle;
import dev.langchain4j.community.model.xinference.client.XinferenceClient;
import dev.langchain4j.community.model.xinference.client.chat.ChatCompletionRequest;
import dev.langchain4j.community.model.xinference.client.shared.StreamOptions;
import dev.langchain4j.community.model.xinference.spi.XinferenceStreamingChatModelBuilderFactory;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.chat.response.StreamingHandle;
import java.net.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class XinferenceStreamingChatModel implements StreamingChatModel {

    private static final Logger log = LoggerFactory.getLogger(XinferenceStreamingChatModel.class);

    private final XinferenceClient client;
    private final List<ChatModelListener> listeners;
    private final ChatRequestParameters defaultRequestParameters;

    /* TODO: support custom ChatRequestParameters */

    private final Integer seed;
    private final String user;
    private final Object toolChoice;
    private final Boolean parallelToolCalls;
    private final Boolean enableThinking;

    private XinferenceStreamingChatModel(XinferenceStreamingChatModelBuilder builder) {
        Duration timeout = getOrDefault(builder.timeout, Duration.ofSeconds(60));
        this.listeners = copy(builder.listeners);

        this.client = XinferenceClient.builder()
                .baseUrl(builder.baseUrl)
                .apiKey(builder.apiKey)
                .callTimeout(timeout)
                .connectTimeout(timeout)
                .readTimeout(timeout)
                .writeTimeout(timeout)
                .proxy(builder.proxy)
                .logRequests(builder.logRequests)
                .logStreamingResponses(builder.logResponses)
                .customHeaders(builder.customHeaders)
                .build();
        this.defaultRequestParameters = ChatRequestParameters.builder()
                .modelName(ensureNotBlank(builder.modelName, "modelName"))
                .temperature(builder.temperature)
                .topP(builder.topP)
                .stopSequences(builder.stop)
                .maxOutputTokens(builder.maxTokens)
                .presencePenalty(builder.presencePenalty)
                .frequencyPenalty(builder.frequencyPenalty)
                .build();

        this.seed = builder.seed;
        this.user = builder.user;
        this.toolChoice = builder.toolChoice;
        this.parallelToolCalls = builder.parallelToolCalls;
        this.enableThinking = builder.enableThinking;
    }

    /**
     * @deprecated please use {@link #builder()} instead.
     */
    @Deprecated(forRemoval = true)
    public XinferenceStreamingChatModel(
            String baseUrl,
            String apiKey,
            String modelName,
            Double temperature,
            Double topP,
            List<String> stop,
            Integer maxTokens,
            Double presencePenalty,
            Double frequencyPenalty,
            Integer seed,
            String user,
            Object toolChoice,
            Boolean parallelToolCalls,
            Duration timeout,
            Proxy proxy,
            Boolean logRequests,
            Boolean logResponses,
            Map<String, String> customHeaders,
            List<ChatModelListener> listeners) {
        this(new XinferenceStreamingChatModelBuilder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(temperature)
                .topP(topP)
                .stop(stop)
                .maxTokens(maxTokens)
                .presencePenalty(presencePenalty)
                .frequencyPenalty(frequencyPenalty)
                .seed(seed)
                .user(user)
                .toolChoice(toolChoice)
                .parallelToolCalls(parallelToolCalls)
                .timeout(timeout)
                .proxy(proxy)
                .logRequests(logRequests)
                .logResponses(logResponses)
                .customHeaders(customHeaders)
                .listeners(listeners));
    }

    public static XinferenceStreamingChatModelBuilder builder() {
        for (XinferenceStreamingChatModelBuilderFactory factory :
                loadFactories(XinferenceStreamingChatModelBuilderFactory.class)) {
            return factory.get();
        }
        return new XinferenceStreamingChatModelBuilder();
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return defaultRequestParameters;
    }

    @Override
    public List<ChatModelListener> listeners() {
        return listeners;
    }

    @Override
    public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
        List<ChatMessage> messages = request.messages();
        ChatRequestParameters parameters = request.parameters();
        List<ToolSpecification> toolSpecifications = parameters.toolSpecifications();
        ChatCompletionRequest.Builder builder = ChatCompletionRequest.builder().stream(true)
                .streamOptions(StreamOptions.of(true))
                .model(parameters.modelName())
                .messages(toXinferenceMessages(messages))
                .temperature(parameters.temperature())
                .topP(parameters.topP())
                .stop(parameters.stopSequences())
                .maxTokens(parameters.maxOutputTokens())
                .presencePenalty(parameters.presencePenalty())
                .frequencyPenalty(parameters.frequencyPenalty())
                .user(user)
                .seed(seed)
                .toolChoice(toolChoice)
                .parallelToolCalls(parallelToolCalls)
                .enableThinking(enableThinking);

        if (toolSpecifications != null && !toolSpecifications.isEmpty()) {
            builder.tools(toTools(toolSpecifications));
            if (parameters.toolChoice() != null) {
                builder.toolChoice(parameters.toolChoice());
            }
        }

        ChatCompletionRequest xinferenceRequest = builder.build();
        boolean includeThinking = Boolean.TRUE.equals(enableThinking);
        XinferenceStreamingResponseBuilder responseBuilder = new XinferenceStreamingResponseBuilder(includeThinking);
        ChatStreamingHandle handle = new ChatStreamingHandle();
        ResponseHandle response = client.chatCompletions(xinferenceRequest)
                .onPartialResponse(partialResponse -> responseBuilder.append(partialResponse, handler, handle))
                .onComplete(() -> responseBuilder.complete(handler, handle))
                .onError(error -> {
                    // Consumer failures are handled by the core dispatch helpers. Transport and decoding failures are
                    // terminal.
                    if (!handle.isCancelled()) {
                        handle.cancel();
                        handler.onError(error);
                    }
                })
                .execute();
        handle.attach(response);
    }

    // The first SSE callback can run before execute() returns the client's handle.
    private static class ChatStreamingHandle implements StreamingHandle {
        private volatile boolean cancelled;
        private volatile ResponseHandle response;

        void attach(ResponseHandle response) {
            this.response = response;
            if (cancelled) {
                response.cancel();
            }
        }

        @Override
        public void cancel() {
            cancelled = true;
            if (response != null) {
                response.cancel();
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }
    }

    public static class XinferenceStreamingChatModelBuilder {

        private String baseUrl;
        private String apiKey;
        private String modelName;
        private Double temperature;
        private Double topP;
        private List<String> stop;
        private Integer maxTokens;
        private Double presencePenalty;
        private Double frequencyPenalty;
        private Integer seed;
        private String user;
        private Object toolChoice;
        private Boolean parallelToolCalls;
        private Boolean enableThinking;
        private Duration timeout;
        private Proxy proxy;
        private Boolean logRequests;
        private Boolean logResponses;
        private Map<String, String> customHeaders;
        private List<ChatModelListener> listeners;

        public XinferenceStreamingChatModelBuilder baseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
            return this;
        }

        public XinferenceStreamingChatModelBuilder apiKey(String apiKey) {
            this.apiKey = apiKey;
            return this;
        }

        public XinferenceStreamingChatModelBuilder modelName(String modelName) {
            this.modelName = modelName;
            return this;
        }

        public XinferenceStreamingChatModelBuilder temperature(Double temperature) {
            this.temperature = temperature;
            return this;
        }

        public XinferenceStreamingChatModelBuilder topP(Double topP) {
            this.topP = topP;
            return this;
        }

        public XinferenceStreamingChatModelBuilder stop(List<String> stop) {
            this.stop = stop;
            return this;
        }

        public XinferenceStreamingChatModelBuilder maxTokens(Integer maxTokens) {
            this.maxTokens = maxTokens;
            return this;
        }

        public XinferenceStreamingChatModelBuilder presencePenalty(Double presencePenalty) {
            this.presencePenalty = presencePenalty;
            return this;
        }

        public XinferenceStreamingChatModelBuilder frequencyPenalty(Double frequencyPenalty) {
            this.frequencyPenalty = frequencyPenalty;
            return this;
        }

        public XinferenceStreamingChatModelBuilder seed(Integer seed) {
            this.seed = seed;
            return this;
        }

        public XinferenceStreamingChatModelBuilder user(String user) {
            this.user = user;
            return this;
        }

        public XinferenceStreamingChatModelBuilder toolChoice(Object toolChoice) {
            this.toolChoice = toolChoice;
            return this;
        }

        public XinferenceStreamingChatModelBuilder parallelToolCalls(Boolean parallelToolCalls) {
            this.parallelToolCalls = parallelToolCalls;
            return this;
        }

        public XinferenceStreamingChatModelBuilder enableThinking(Boolean enableThinking) {
            this.enableThinking = enableThinking;
            return this;
        }

        public XinferenceStreamingChatModelBuilder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public XinferenceStreamingChatModelBuilder proxy(Proxy proxy) {
            this.proxy = proxy;
            return this;
        }

        public XinferenceStreamingChatModelBuilder logRequests(Boolean logRequests) {
            this.logRequests = logRequests;
            return this;
        }

        public XinferenceStreamingChatModelBuilder logResponses(Boolean logResponses) {
            this.logResponses = logResponses;
            return this;
        }

        public XinferenceStreamingChatModelBuilder customHeaders(Map<String, String> customHeaders) {
            this.customHeaders = customHeaders;
            return this;
        }

        public XinferenceStreamingChatModelBuilder listeners(List<ChatModelListener> listeners) {
            this.listeners = listeners;
            return this;
        }

        public XinferenceStreamingChatModel build() {
            return new XinferenceStreamingChatModel(this);
        }
    }
}
