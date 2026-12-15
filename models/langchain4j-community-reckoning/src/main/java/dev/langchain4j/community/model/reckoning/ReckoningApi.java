package dev.langchain4j.community.model.reckoning;

import io.teknek.reckoning.client.model.CreateChatCompletionResponse;
import io.teknek.reckoning.client.model.CreateEmbeddingResponse;
import java.util.Map;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.Headers;
import retrofit2.http.POST;

interface ReckoningApi {

    @Headers("Content-Type:application/json")
    @POST("chat/completions")
    Call<CreateChatCompletionResponse> createChatCompletion(@Body Map<String, Object> request);

    @Headers("Content-Type:application/json")
    @POST("embeddings")
    Call<CreateEmbeddingResponse> createEmbedding(@Body Map<String, Object> request);
}
