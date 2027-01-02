package dev.langchain4j.community.model.xinference.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

@ExtendWith(MockitoExtension.class)
class AsyncCallTest {

    @Mock
    Call<String> call;

    @Captor
    ArgumentCaptor<Callback<String>> callback;

    @Test
    void should_cancel_transport_once_and_ignore_late_callbacks() {
        var result = AsyncCall.enqueue(call);
        verify(call).enqueue(callback.capture());
        assertThat(result).isNotDone();

        result.cancel(true);
        result.cancel(true);
        callback.getValue().onResponse(call, Response.success("late"));
        callback.getValue().onFailure(call, new IOException("cancelled"));

        verify(call).cancel();
        assertThat(result).isCancelled();
    }

    @Test
    void should_preserve_completed_result() {
        var result = AsyncCall.enqueue(call);
        verify(call).enqueue(callback.capture());
        callback.getValue().onResponse(call, Response.success("done"));

        assertThat(result.cancel(true)).isFalse();
        assertThat(result).isCompletedWithValue("done");
    }

    @Test
    void should_cancel_transport_only_if_cancellation_wins_the_race_with_response() throws Exception {
        var result = AsyncCall.enqueue(call);
        verify(call).enqueue(callback.capture());
        var handler = callback.getValue();
        var response = Response.success("done");
        var start = new CyclicBarrier(2);
        var worker = Executors.newSingleThreadExecutor();
        try {
            var delivery = worker.submit(() -> {
                start.await(5, SECONDS);
                handler.onResponse(call, response);
                return null;
            });
            start.await(5, SECONDS);
            boolean cancelled = result.cancel(true);
            delivery.get(5, SECONDS);

            if (cancelled) {
                assertThat(result).isCancelled();
                verify(call).cancel();
            } else {
                assertThat(result).isCompletedWithValue("done");
                verify(call, never()).cancel();
            }
        } finally {
            worker.shutdownNow();
        }
    }

    @Test
    void should_return_failed_future_when_enqueue_throws() {
        var failure = new IllegalStateException("Already executed");
        doThrow(failure).when(call).enqueue(any());

        var result = AsyncCall.enqueue(call);

        assertThatThrownBy(() -> result.get(5, SECONDS)).hasCause(failure);
    }

    @Test
    void should_reject_empty_successful_response() {
        var result = AsyncCall.enqueue(call);
        verify(call).enqueue(callback.capture());
        callback.getValue().onResponse(call, Response.success(null));

        assertThatThrownBy(() -> result.get(5, SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void should_propagate_transport_failure() {
        var result = AsyncCall.enqueue(call);
        verify(call).enqueue(callback.capture());
        IOException failure = new IOException("disconnected");
        callback.getValue().onFailure(call, failure);

        assertThatThrownBy(() -> result.get(5, SECONDS)).hasCause(failure);
    }
}
