package de.kneitzel.runtime;

import de.kneitzel.model.AppConfig;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.*;
import java.util.function.DoubleConsumer;

/** Application-wide admission control for file I/O. No worker waits for a child job. */
public final class FileQueue {
    /** Short navigation requests, in submission order. */
    private final Deque<Job> reads = new ArrayDeque<>();
    /** Mutations and their directory traversal work. */
    private final Deque<Job> writes = new ArrayDeque<>();
    /** Admitted jobs, including the optional additional read. */
    private final Set<Job> running = new LinkedHashSet<>();
    /** Bounded history without references to views or connections. */
    private final Deque<Row> history = new ArrayDeque<>();
    /** Ordinary concurrency limit. */
    private int limit;
    /** Display job temporarily admitted beyond the ordinary limit. */
    private Job extra;
    /** Stable row identity across progress updates. */
    private long sequence;

    /**
     * Starts an idle queue.
     * @param limit maximum concurrent mutations
     * @throws IllegalArgumentException outside the supported range
     */
    public FileQueue(int limit) {
        setLimit(limit);
    }

    /**
     * Applies a limit without interrupting already admitted work.
     * @param value new concurrency
     * @throws IllegalArgumentException outside the supported range
     */
    public synchronized void setLimit(int value) {
        if (value < 1 || value > AppConfig.MAX_TRANSFERS) throw new IllegalArgumentException("Expected 1–16 transfers");
        limit = value;
        dispatch();
    }

    /** One independently schedulable step. */
    @FunctionalInterface
    public interface Work {
        /**
         * Performs I/O outside the queue lock.
         * @param progress optional fractional progress sink
         * @return terminal status for the history
         * @throws Exception on failure
         */
        String run(DoubleConsumer progress) throws Exception;
    }

    /**
     * A snapshot of one operation.
     * @param id stable job number
     * @param name operation and path
     * @param state current status
     * @param cancel cancellation command, null for history
     */
    public record Row(long id, String name, String state, Runnable cancel) {
        @Override public String toString() { return state + " · " + name; }
    }

    /**
     * Schedules a single step.
     * @param display whether the result feeds an interactive display
     * @param name description including the affected path
     * @param cancel command to cancel the owning request or batch
     * @param work self-contained I/O step
     * @return completion after releasing the slot
     */
    public synchronized CompletableFuture<String> submit(boolean display, String name, Runnable cancel, Work work) {
        return submit(display, name, cancel, new AtomicBoolean(), work);
    }

    /**
     * Registers work under a cancellation identity.
     * @param display whether the result feeds an interactive display
     * @param name description including the affected path
     * @param cancel cancellation command
     * @param token shared batch signal
     * @param work self-contained step
     * @return completion with a distinct status when withdrawn before admission
     */
    synchronized CompletableFuture<String> submit(boolean display, String name, Runnable cancel,
                                                   AtomicBoolean token, Work work) {
        if (token.get()) return CompletableFuture.completedFuture("Withdrawn");
        var job = new Job(++sequence, display, name, cancel, token, work);
        (display ? reads : writes).add(job);
        dispatch();
        return job.result.copy();
    }

    /**
     * Captures active jobs, then pending jobs in priority order, then newest results first.
     * @return detached rows for display
     */
    public synchronized List<Row> rows() {
        var rows = new ArrayList<Row>();
        running.forEach(job -> rows.add(job.row(job.status)));
        reads.forEach(job -> rows.add(job.waiting));
        writes.forEach(job -> rows.add(job.waiting));
        rows.addAll(history);
        return rows;
    }

    /**
     * Removes waiting jobs immediately, without running callbacks under the queue lock.
     * @param token cancelled batch or listing
     */
    void withdraw(AtomicBoolean token) {
        List<Job> removed = new ArrayList<>();
        synchronized (this) {
            for (var pending : List.of(reads, writes)) {
                pending.removeIf(job -> job.token == token && removed.add(job));
            }
        }
        removed.forEach(job -> job.result.complete("Withdrawn"));
    }

    /** Admits display work first. Only reads may occupy the extra slot. */
    private void dispatch() {
        while (true) {
            int ordinary = running.size() - (extra == null ? 0 : 1);
            boolean overflow = ordinary == limit && extra == null && !reads.isEmpty()
                    && running.stream().noneMatch(job -> job.display);
            if (ordinary >= limit && !overflow) return;
            Job job = reads.isEmpty() ? writes.poll() : reads.poll();
            if (overflow) extra = job;
            if (job == null) return;
            running.add(job);
            Thread.ofVirtual().name("file-operation-" + job.id).start(job::execute);
        }
    }

    /** A live job owns callbacks only until its work finishes. */
    private final class Job {
        /** Row identity. */
        private final long id;
        /** Navigation priority. */
        private final boolean display;
        /** Diagnostic label. */
        private final String name;
        /** Owning batch cancellation. */
        private final Runnable cancel;
        /** Cancellation identity. */
        private final AtomicBoolean token;
        /** Blocking step. */
        private final Work work;
        /** Reused snapshot while waiting behind active jobs. */
        private final Row waiting;

        /**
         * Captures a job and allocates its stable pending row.
         * @param id queue identity
         * @param display display priority
         * @param name operation label
         * @param cancel cancellation callback
         * @param token shared batch signal
         * @param work admitted I/O
         */
        private Job(long id, boolean display, String name, Runnable cancel, AtomicBoolean token, Work work) {
            this.id = id;
            this.display = display;
            this.name = name;
            this.cancel = cancel;
            this.token = token;
            this.work = work;
            waiting = row("Waiting");
        }

        /** Future completed outside the scheduler lock. */
        private final CompletableFuture<String> result = new CompletableFuture<>();
        /** Progress sampled by the UI. */
        private volatile String status = "Running";

        /**
         * Builds a cancellable snapshot.
         * @param state current progress
         * @return row for this job
         */
        private Row row(String state) { return new Row(id, name, state, cancel); }

        /** Releases capacity even when an operation or observer fails. */
        private void execute() {
            String outcome;
            Throwable failure = null;
            try {
                outcome = work.run(value -> status = (int) (100 * value) + "%");
            } catch (Throwable error) {
                failure = error;
                outcome = error instanceof CancellationException ? "Cancelled"
                        : "Failed · " + Objects.toString(error.getMessage(), error.getClass().getSimpleName());
            }
            synchronized (FileQueue.this) {
                running.remove(this);
                if (extra == this) extra = null;
                if (!display || failure != null && !(failure instanceof CancellationException)) {
                    history.addFirst(new Row(id, name, outcome, null));
                    if (history.size() > 200) history.removeLast();
                }
                dispatch();
            }
            if (failure == null) result.complete(outcome);
            else result.completeExceptionally(failure);
        }
    }
}
