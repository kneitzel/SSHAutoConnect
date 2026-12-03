package de.kneitzel.runtime;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** Allows a view to cancel only the batch it submitted. */
public final class TransferBatch {
    /** Completes after each queued item has reported its result. */
    private final CompletableFuture<Void> completion = new CompletableFuture<>();

    /** Signal checked by the active copy and all pending items. */
    private final AtomicBoolean cancelled;

    /** Sends cancellation to the owning coordinator. */
    private final Runnable cancel;

    /**
     * Creates a handle that shares its cancellation signal with the queue.
     *
     * @param cancelled signal used by the transfer worker
     * @param cancel callback that unblocks the active channel for this batch
     */
    TransferBatch(AtomicBoolean cancelled, Runnable cancel) {
        this.cancelled = cancelled;
        this.cancel = cancel;
    }

    /**
     * Observes the batch without exposing the queue's completion.
     * @return completion after every queued item has reported its result
     */
    public CompletableFuture<Void> getCompletion() {
        return completion.copy();
    }

    /**
     * Checks the queue's completion without allocating an observer future.
     * @return whether the batch has finished
     */
    public boolean isDone() {
        return completion.isDone();
    }

    /**
     * Publishes the queue's final outcome.
     * @param failure unexpected queue failure, or null on normal completion
     */
    void finish(Exception failure) {
        if (failure == null) completion.complete(null);
        else completion.completeExceptionally(failure);
    }

    /**
     * Checks whether a view cancelled the batch before it finished.
     * @return whether cancellation was requested
     */
    public boolean isCancelled() {
        return cancelled.get();
    }

    /** Cancels pending items and signals the active transfer. */
    public void cancel() {
        if (!completion.isDone() && cancelled.compareAndSet(false, true)) cancel.run();
    }
}
