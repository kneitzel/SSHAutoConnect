package de.kneitzel.runtime;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns one remote directory request and its cancellation signal. */
public final class DirectoryListing {
    /** Result published by the transport worker. */
    private final CompletableFuture<RemoteDirectory> completion = new CompletableFuture<>();
    /** Indicates that the view has withdrawn its request. */
    private final AtomicBoolean cancelled;
    /** Closes the channel associated with this request. */
    private final Runnable closeChannel;

    /**
     * Creates a directory request with a transport-specific cancellation callback.
     * @param cancelled signal shared with the listing worker
     * @param closeChannel operation that interrupts the active listing
     */
    DirectoryListing(AtomicBoolean cancelled, Runnable closeChannel) {
        this.cancelled = cancelled;
        this.closeChannel = closeChannel;
    }

    /**
     * Observes the request without exposing the worker's completion.
     * @return the canonical directory and its entries when available
     */
    public CompletableFuture<RemoteDirectory> completion() {
        return completion.copy();
    }

    /** Withdraws the listing and interrupts its channel if it is still running. */
    public void cancel() {
        if (!completion.isDone() && cancelled.compareAndSet(false, true)) {
            completion.cancel(false);
            closeChannel.run();
        }
    }

    /**
     * Publishes the worker's final outcome.
     * @param directory canonical directory, or null on failure
     * @param failure error encountered while listing, or null on success
     */
    void finish(RemoteDirectory directory, Exception failure) {
        if (failure == null) completion.complete(directory);
        else completion.completeExceptionally(failure);
    }
}
