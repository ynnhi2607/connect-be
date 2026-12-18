package com.connect.stream;

import java.util.concurrent.CompletableFuture;

/** Where the relay hands committed events. Completion means the transport has durably accepted it. */
public interface EventTransport {

    /**
     * Starts publishing one event. Implementations must not reorder events of one channel. A future that
     * is already failed when returned tells the relay to stop sending the rest of its batch.
     */
    CompletableFuture<?> send(StreamedEvent event);
}
