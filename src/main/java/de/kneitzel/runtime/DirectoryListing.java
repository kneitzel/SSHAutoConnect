package de.kneitzel.runtime;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns one remote directory request and its cancellation signal. */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class DirectoryListing {
    /** Result published by the transport worker. */
    private final CompletableFuture<RemoteDirectory> completion = new CompletableFuture<>();
    /** Indicates that the view has withdrawn its request. */
    private final AtomicBoolean cancelled;
    /** Closes the channel associated with this request. */
    private final Runnable closeChannel;

    /** Volume identities for this directory and its child folders, used during drags. */
    private final Map<String, FileStore> volumes = new HashMap<>();

    /**
     * Exposes directory identities only after a listing completes.
     * @return volume map for merging into the lazy tree
     */
    public Map<String, FileStore> volumes() { return Map.copyOf(volumes); }

    /**
     * Reads a local directory or virtual drive list through the display queue.
     * @param queue shared scheduler
     * @param path directory, null for Computer
     * @return cancellable display request
     */
    public static DirectoryListing local(FileQueue queue, String path) {
        var token = new AtomicBoolean();
        var request = new DirectoryListing(token, () -> queue.withdraw(token));
        queue.submit(true, "List " + Objects.toString(path, "Computer"), request::cancel, token, progress -> {
            try {
                var entries = new ArrayList<FileEntry>();
                String address = "";
                if (path == null) {
                    for (var drive : FileSystems.getDefault().getRootDirectories()) {
                        entries.add(new FileEntry(drive.toString(), true, false, 0));
                        request.rememberVolume(drive);
                    }
                } else {
                    Path folder = Path.of(path).toRealPath();
                    address = folder.toString();
                    for (var ancestor = folder; ancestor != null; ancestor = ancestor.getParent())
                        request.rememberVolume(ancestor);
                    try (var stream = Files.newDirectoryStream(folder)) {
                        for (var child : stream) {
                            if (token.get()) throw new CancellationException();
                            try {
                                var attrs = Files.readAttributes(child, BasicFileAttributes.class,
                                        LinkOption.NOFOLLOW_LINKS);
                                entries.add(new FileEntry(child.getFileName().toString(), attrs.isDirectory(),
                                        attrs.isRegularFile(), attrs.size(), attrs.lastModifiedTime().toInstant()));
                                if (attrs.isDirectory()) request.rememberVolume(child);
                            } catch (NoSuchFileException ignored) {
                                // Removed during enumeration.
                            } catch (AccessDeniedException denied) {
                                entries.add(new FileEntry(child.getFileName().toString(), false, false, 0));
                            }
                        }
                    }
                }
                request.finish(new RemoteDirectory(address, entries), null);
                return "Complete";
            } catch (Exception failure) {
                request.finish(null, failure);
                throw failure;
            }
        });
        return request;
    }

    /**
     * Treats an unavailable volume as an unknown drag target.
     * @param folder directory whose volume is needed
     */
    private void rememberVolume(Path folder) {
        try {
            volumes.put(folder.toString(), Files.getFileStore(folder));
        } catch (java.io.IOException ignored) {
            // Unknown volumes default to copy.
        }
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
