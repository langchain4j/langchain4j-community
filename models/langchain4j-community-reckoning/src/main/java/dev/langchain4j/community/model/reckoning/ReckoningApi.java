package dev.langchain4j.community.model.reckoning;

import io.teknek.reckoning.client.model.CreateEmbeddingResponse;
import java.util.Map;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.Headers;
import retrofit2.http.POST;

interface ReckoningApi {

    @Headers("Content-Type:application/json")
    @POST("embeddings")
    Call<CreateEmbeddingResponse> createEmbedding(@Body Map<String, Object> request);
}
