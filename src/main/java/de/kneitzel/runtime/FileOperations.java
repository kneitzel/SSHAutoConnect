package de.kneitzel.runtime;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.DoubleConsumer;

/** Expands a selection into independent queue steps and post-order directory removals. */
public final class FileOperations {
    /** Operation applied to every selected entry. */
    public enum Action {
        /** Keep originals. */
        COPY,
        /** Remove each source after confirmed publication. */
        MOVE,
        /** Permanently remove confirmed selections. */
        DELETE
    }

    /** Per-file decision. */
    public enum Decision {
        /** Replace just this file. */
        OVERWRITE,
        /** Leave this destination and original unchanged. */
        SKIP,
        /** Cancel this entire selection. */
        CANCEL
    }

    /**
     * Metadata observed at a particular point in time.
     * @param directory directory flag
     * @param regular regular file flag
     * @param size bytes
     * @param modified last change to file contents
     * @param identity local file key or SFTP permission bits
     */
    public record Info(boolean directory, boolean regular, long size, Instant modified, Object identity) {}

    /** User interaction invoked off the JavaFX thread. */
    @FunctionalInterface
    public interface Conflict {
        /**
         * Resolves one conflict.
         * @param source original file
         * @param from original metadata
         * @param destination conflicting file
         * @param to current destination metadata
         * @param cancelled signal to dismiss a pending decision
         * @return decision for this conflict
         */
        Decision resolve(FileLocation source, Info from, FileLocation destination, Info to, AtomicBoolean cancelled);
    }

    /** Shared application scheduler. */
    private final FileQueue queue;
    /** Batch intent. */
    private final Action action;
    /** Conflict resolver serialized per batch. */
    private final Conflict conflict;
    /** Shared cancellation signal. */
    private final AtomicBoolean token = new AtomicBoolean();
    /** Captured transports prevent reconnect from redirecting queued work. */
    private final Map<TargetCoordinator, SftpFiles> servers = new ConcurrentHashMap<>();
    /** Scanned ancestors used to reject substituted directory links. */
    private final Map<FileLocation, Info> directories = new ConcurrentHashMap<>();
    /** Batch handle returned to the view. */
    private final TransferBatch batch = new TransferBatch(token, this::cancel);

    /**
     * Captures the immutable batch policy.
     * @param queue application admission controller
     * @param action batch intent
     * @param conflict conflict handler
     */
    private FileOperations(FileQueue queue, Action action, Conflict conflict) {
        this.queue = queue;
        this.action = action;
        this.conflict = conflict;
    }

    /**
     * Schedules a selection, capturing every involved session before the first change.
     * @param queue shared scheduler
     * @param action copy, move or delete
     * @param sources selected files or folders
     * @param directory destination directory, null only for delete
     * @param conflict per-file resolution callback
     * @return handle completed after all descendants settle
     */
    public static TransferBatch start(FileQueue queue, Action action, List<FileLocation> sources,
                                      FileLocation directory, Conflict conflict) {
        var operation = new FileOperations(queue, action, conflict);
        operation.start(List.copyOf(sources), directory);
        return operation.batch;
    }

    /**
     * Validates target filenames before any source can be removed.
     * @param sources captured selection
     * @param directory destination or null for delete
     */
    private void start(List<FileLocation> sources, FileLocation directory) {
        try {
            if ((directory == null) != (action == Action.DELETE)) throw new IllegalArgumentException("Invalid target");
            if (directory != null) capture(directory);
            for (var source : sources) {
                capture(source);
                String name = source.name();
                if (directory != null) directory.child(name);
            }
            var parents = new LinkedHashSet<FileLocation>();
            sources.forEach(source -> parents.add(source.parent()));
            if (directory != null) parents.add(directory);
            var checks = parents.stream().map(parent -> queue.submit(false, "Check " + parent.path(),
                    batch::cancel, token, progress -> {
                        try (var access = access(parent)) {
                            var snapshot = access.info();
                            if (snapshot == null || !snapshot.directory())
                                throw new IOException("Missing or unsafe folder " + parent.path());
                            directories.put(parent, snapshot);
                            return "Checked";
                        }
                    })).toList();
            CompletableFuture.allOf(checks.toArray(CompletableFuture[]::new)).thenCompose(ignored -> {
                if (token.get()) throw new CancellationException();
                return all(sources.stream().distinct().map(source ->
                        schedule(source, directory == null ? null : directory.child(source.name()))).toList());
            }).whenComplete((ok, error) ->
                    batch.finish(error == null ? null : new CompletionException(error)));
        } catch (RuntimeException error) {
            batch.finish(error);
        }
    }

    /**
     * Registers the batch on the session for disconnect handling.
     * @param file address requiring access
     */
    private void capture(FileLocation file) {
        if (file.target() != null) servers.computeIfAbsent(file.target(), target -> target.register(batch));
    }

    /** Withdraws queued steps and interrupts only this batch's channels. */
    private void cancel() {
        Thread.startVirtualThread(() -> {
            queue.withdraw(token);
            servers.values().forEach(server -> server.cancel(token));
        });
    }

    /**
     * Acquires an address on its captured backend.
     * @param file absolute address
     * @return owned backend access, null for a delete destination
     * @throws Exception on cancellation or channel failure
     */
    private FileAccess access(FileLocation file) throws Exception {
        if (token.get()) throw new CancellationException();
        if (file == null) return null;
        var access = new FileAccess(file,
                file.target() == null ? null : Objects.requireNonNull(servers.get(file.target())), token);
        try {
            access.verifyParents(directories);
            return access;
        } catch (Exception failure) {
            access.close();
            throw failure;
        }
    }

    /**
     * Captures the children of a directory before scheduling them.
     * @param info original directory identity
     * @param names direct descendants
     */
    private record Branch(Info info, List<String> names) {}

    /**
     * Enqueues one step. Children run after the directory releases both channels and its slot.
     * @param source entry to process
     * @param destination corresponding destination or null for delete
     * @return whether the entry and every descendant succeeded
     */
    private CompletableFuture<Boolean> schedule(FileLocation source, FileLocation destination) {
        var branch = new AtomicReference<Branch>();
        return queue.submit(false, action + " " + source.path(), batch::cancel, token, progress -> {
            try (var from = access(source); var to = access(destination)) {
                Info info = from.info();
                if (info == null) throw new IOException("Missing source " + source.path());
                if (to != null) from.checkDestination(to);
                if (info.directory()) {
                    var names = from.children();
                    if (token.get()) throw new CancellationException();
                    directories.put(source, info);
                    if (to != null) {
                        to.ensureDirectory();
                        directories.put(destination, to.info());
                    }
                    branch.set(new Branch(info, names));
                    return "Scanned";
                }
                if (!info.regular()) throw new IOException("Link or special file skipped: " + source.path());
                if (action == Action.MOVE && from.moveLocal(to)) return "Complete";
                if (to != null && !copy(source, info, from, destination, to, progress)) return "Skipped";
                if (action != Action.COPY) {
                    from.verifyParents(directories);
                    from.remove(info);
                }
                return "Complete";
            }
        }).thenCompose(status -> {
            var folder = branch.get();
            if (folder == null || token.get()) return CompletableFuture.completedFuture(status.equals("Complete"));
            var children = new ArrayList<CompletableFuture<Boolean>>();
            for (String name : folder.names()) {
                if (token.get()) break;
                try {
                    children.add(schedule(source.child(name), destination == null ? null : destination.child(name)));
                } catch (RuntimeException failure) {
                    children.add(CompletableFuture.failedFuture(failure));
                }
            }
            return all(children).thenCompose(ok -> {
                if (!ok || token.get() || action == Action.COPY) return CompletableFuture.completedFuture(ok);
                return queue.submit(false, "Remove " + source.path(), batch::cancel, token, progress -> {
                    try (var from = access(source)) {
                        from.remove(folder.info());
                        return "Complete";
                    }
                }).thenApply("Complete"::equals);
            });
        });
    }

    /**
     * Streams directly between independent channels or local files.
     * @param source original address
     * @param info source snapshot
     * @param from source access
     * @param destination target address
     * @param to destination access
     * @param progress queue progress
     * @return false for a skipped conflict
     * @throws Exception on copy or publication failure
     */
    private boolean copy(FileLocation source, Info info, FileAccess from, FileLocation destination,
                         FileAccess to, DoubleConsumer progress) throws Exception {
        try (var input = from.read()) {
            return to.write(input, info.size(), progress, () -> {
                synchronized (this) {
                    if (token.get()) throw new CancellationException();
                    Info existing;
                    try {
                        existing = to.info();
                    } catch (Exception e) {
                        throw new CompletionException(e);
                    }
                    if (existing == null) return false;
                    Decision answer = conflict.resolve(source, info, destination, existing, token);
                    if (answer == Decision.CANCEL) batch.cancel();
                    return answer == Decision.OVERWRITE;
                }
            });
        }
    }

    /**
     * Awaits every sibling even when one fails, without holding a worker.
     * @param jobs independent operations
     * @return false if at least one operation was skipped
     */
    private static CompletableFuture<Boolean> all(List<CompletableFuture<Boolean>> jobs) {
        return CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> jobs.stream().allMatch(CompletableFuture::join));
    }
}
