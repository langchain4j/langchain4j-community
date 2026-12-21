package dev.langchain4j.community.store.memory.chat.hazelcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.hazelcast.map.IMap;
import dev.langchain4j.data.message.UserMessage;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HazelcastChatMemoryStoreTest {

    @Mock
    IMap<String, String> map;

    @Test
    void should_forward_cancellation_to_pending_map_operations() {
        var read = new CompletableFuture<String>();
        var write = new CompletableFuture<Void>();
        var deletion = new CompletableFuture<Boolean>();
        when(map.getAsync("id")).thenReturn(read);
        when(map.setAsync(eq("id"), anyString())).thenReturn(write);
        when(map.deleteAsync("id")).thenReturn(deletion);
        var store = HazelcastChatMemoryStore.create(map);

        assertThat(store.getMessagesAsync("id").cancel(true)).isTrue();
        assertThat(read).isCancelled();
        assertThat(store.updateMessagesAsync("id", List.of(new UserMessage("hello")))
                        .cancel(true))
                .isTrue();
        assertThat(write).isCancelled();
        assertThat(store.deleteMessagesAsync("id").cancel(true)).isTrue();
        assertThat(deletion).isCancelled();
    }

    @Test
    void should_report_invalid_arguments_through_the_returned_future() {
        var store = HazelcastChatMemoryStore.create(map);

        assertThatThrownBy(store.getMessagesAsync(null)::join).hasRootCauseMessage("memoryId cannot be null");
        assertThatThrownBy(store.updateMessagesAsync(null, List.of(new UserMessage("hello")))::join)
                .hasRootCauseMessage("memoryId cannot be null");
        assertThatThrownBy(store.updateMessagesAsync("id", List.of())::join)
                .hasRootCauseMessage("messages cannot be null or empty");
        assertThatThrownBy(store.deleteMessagesAsync(null)::join).hasRootCauseMessage("memoryId cannot be null");
    }

    @Test
    void should_report_synchronous_and_asynchronous_map_failures_in_the_future() {
        var failure = new IllegalStateException("map unavailable");
        when(map.getAsync("id")).thenThrow(failure);
        when(map.deleteAsync("id")).thenReturn(CompletableFuture.failedFuture(failure));
        var store = HazelcastChatMemoryStore.create(map);

        assertThatThrownBy(store.getMessagesAsync("id")::join).hasCause(failure);
        assertThatThrownBy(store.deleteMessagesAsync("id")::join).hasCause(failure);
    }
}
