package de.kneitzel.runtime;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;
import java.util.concurrent.*;

/** One explicitly requested, copy-only snapshot for an external native drag. */
public final class FileExport {
    /** Random private folder owned by this request. */
    private Path root;
    /** Set before cancelling to cover the race with temporary folder creation. */
    private volatile boolean cancelled;
    /** Recursive copy tracked by the connection and the transfer queue. */
    private volatile TransferBatch batch;
    /** Only fully completed snapshots can reach the dragboard. */
    private final CompletableFuture<List<File>> result;

    /**
     * Prepares a new temporary directory off the FX thread and queues the selection.
     * @param queue shared file scheduler
     * @param files selected items
     */
    public FileExport(FileQueue queue, List<FileLocation> files) {
        var selection = List.copyOf(files);
        result = CompletableFuture.supplyAsync(() -> {
            try {
                root = Files.createTempDirectory("sshautoconnect-export-");
                return new FileLocation(null, root.toRealPath().toString());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }).thenCompose(directory -> {
            if (cancelled) throw new CancellationException();
            batch = FileOperations.start(queue, FileOperations.Action.COPY, selection, directory,
                    (source, from, destination, to, signal) -> FileOperations.Decision.CANCEL);
            if (cancelled) batch.cancel();
            return batch.getCompletion().thenApply(ignored -> {
                if (cancelled || batch.isCancelled()) throw new CancellationException();
                return selection.stream().map(file -> new File(directory.child(file.name()).path())).toList();
            });
        }).whenCompleteAsync((filesReady, error) -> {
            batch = null;
            if (error != null) remove();
        });
    }

    /**
     * Observes the complete set of staged files.
     * @return native paths, or a failure on incomplete transfer
     */
    public CompletableFuture<List<File>> files() { return result.copy(); }

    /** Withdraws a pending preparation when its selection becomes obsolete. */
    public void cancel() {
        cancelled = true;
        var current = batch;
        if (current != null) current.cancel();
    }

    /**
     * Waits for writers to finish before deleting the private snapshot.
     * @return completion of cleanup
     */
    public CompletableFuture<Void> dispose() {
        cancel();
        return result.handleAsync((ignored, failure) -> {
            remove();
            return null;
        });
    }

    /** Deletes only this private directory, without following symbolic links. */
    private void remove() {
        if (root == null) return;
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult postVisitDirectory(Path directory, IOException failure) throws IOException {
                    if (failure != null) throw failure;
                    Files.deleteIfExists(directory);
                    return FileVisitResult.CONTINUE;
                }
            });
            root = null;
        } catch (IOException failure) {
            System.getLogger(FileExport.class.getName()).log(System.Logger.Level.WARNING,
                    "Could not remove temporary file export", failure);
        }
    }
}
