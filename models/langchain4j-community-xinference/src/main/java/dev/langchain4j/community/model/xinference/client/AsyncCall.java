package dev.langchain4j.community.model.xinference.client;

import dev.langchain4j.exception.HttpException;
import java.util.concurrent.CompletableFuture;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

final class AsyncCall {

    private AsyncCall() {}

    static <T> CompletableFuture<T> enqueue(Call<T> call) {
        CompletableFuture<T> result = new CompletableFuture<>();
        result.whenComplete((value, error) -> {
            if (result.isCancelled()) {
                call.cancel();
            }
        });
        try {
            call.enqueue(new Callback<>() {
                @Override
                public void onResponse(Call<T> call, Response<T> response) {
                    try {
                        if (!response.isSuccessful()) {
                            result.completeExceptionally(new HttpException(
                                    response.code(), response.errorBody().string()));
                        } else if (response.body() == null) {
                            result.completeExceptionally(new IllegalStateException("Empty Xinference response"));
                        } else {
                            result.complete(response.body());
                        }
                    } catch (Exception e) {
                        result.completeExceptionally(e);
                    }
                }

                @Override
                public void onFailure(Call<T> call, Throwable error) {
                    result.completeExceptionally(error);
                }
            });
        } catch (RuntimeException e) {
            result.completeExceptionally(e);
        }
        return result;
    }
}
