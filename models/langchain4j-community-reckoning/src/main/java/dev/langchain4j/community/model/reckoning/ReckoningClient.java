package dev.langchain4j.community.model.reckoning;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.teknek.reckoning.client.api.ChatApi;
import io.teknek.reckoning.client.core.ApiClient;
import io.teknek.reckoning.client.model.ChatCompletionRequestMessage;
import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import retrofit2.Retrofit;
import retrofit2.converter.jackson.JacksonConverterFactory;
import retrofit2.converter.scalars.ScalarsConverterFactory;

final class ReckoningClient {

    private final ChatApi chatApi;
    private final ReckoningApi requestApi;
    private final ReckoningApi embeddingApi;

    ReckoningClient(ReckoningHttpConfig config) {
        String baseUrl = config.baseUrl();
        String apiKey = config.apiKey();
        Duration timeout = config.timeout();
        Objects.requireNonNull(baseUrl, "baseUrl");
        String normalizedBaseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";

        ObjectMapper mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        mapper.addMixIn(ChatCompletionRequestMessage.class, NoRequestMessageTypeInfo.class);
        OkHttpClient.Builder httpBuilder = new OkHttpClient.Builder()
                .connectTimeout(timeout)
                .readTimeout(timeout)
                .writeTimeout(timeout)
                .callTimeout(timeout);
        if (apiKey != null && !apiKey.isBlank()) {
            httpBuilder.addInterceptor((Interceptor) chain -> chain.proceed(chain.request()
                    .newBuilder()
                    .header("Authorization", "Bearer " + apiKey)
                    .build()));
        }

        Retrofit.Builder retrofitBuilder = new Retrofit.Builder()
                .baseUrl(normalizedBaseUrl)
                .addConverterFactory(ScalarsConverterFactory.create())
                .addConverterFactory(JacksonConverterFactory.create(mapper));
        ApiClient apiClient = new ApiClient(httpBuilder.build()).setAdapterBuilder(retrofitBuilder);
        this.chatApi = apiClient.createService(ChatApi.class);
        this.requestApi = apiClient.createService(ReckoningApi.class);
        this.embeddingApi = apiClient.createService(ReckoningApi.class);
    }

    ChatApi chatApi() {
        return chatApi;
    }

    ReckoningApi requestApi() {
        return requestApi;
    }

    ReckoningApi embeddingApi() {
        return embeddingApi;
    }

    static <T> T execute(retrofit2.Call<T> call) {
        try {
            retrofit2.Response<T> response = call.execute();
            if (!response.isSuccessful() || response.body() == null) {
                String errorBody = "";
                if (response.errorBody() != null) {
                    try (okhttp3.ResponseBody body = response.errorBody()) {
                        errorBody = body.string();
                    }
                }
                throw new IllegalStateException("Reckoning request failed with HTTP status " + response.code()
                        + (errorBody.isBlank() ? "" : ": " + errorBody));
            }
            return response.body();
        } catch (IOException e) {
            throw new IllegalStateException("Reckoning request failed", e);
        }
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NONE)
    @JsonIgnoreProperties(
            value = {},
            allowGetters = true,
            allowSetters = true)
    private abstract static class NoRequestMessageTypeInfo {}
}
