package de.kneitzel.runtime;

/**
 * Progress or result for an item in a queued batch.
 *
 * @param index zero-based index of the item in the batch
 * @param state current item state
 * @param progress proportion copied, from zero to one
 * @param detail result detail, possibly empty
 */
public record TransferUpdate(int index, State state, double progress, String detail) {
    /** Stage of a queued transfer. */
    public enum State {
        /** File bytes are being copied or publication is in progress. */
        COPYING,
        /** File was published at its destination. */
        COMPLETE,
        /** User declined the destination conflict. */
        SKIPPED,
        /** User or connection shutdown cancelled the item. */
        CANCELLED,
        /** SSH lost the response to remote publication. */
        UNCONFIRMED,
        /** File could not be transferred. */
        FAILED
    }
}
