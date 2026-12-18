package de.kneitzel.runtime;

import java.util.*;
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
    /** Stable row identity across progress updates. */
    private long sequence;

    /**
     * Starts an idle queue.
     * @param limit maximum concurrent mutations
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
        if (value < 1 || value > 16) throw new IllegalArgumentException("Expected 1–16 transfers");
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
        var job = new Job(++sequence, display, name, cancel, work);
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
        reads.forEach(job -> rows.add(job.row("Waiting")));
        writes.forEach(job -> rows.add(job.row("Waiting")));
        rows.addAll(history);
        return rows;
    }

    /** Admits display work first. Only reads may occupy the extra slot. */
    private void dispatch() {
        while (running.size() < limit || running.size() == limit && !reads.isEmpty()
                && running.stream().noneMatch(job -> job.display)) {
            Job job = reads.isEmpty() ? writes.poll() : reads.poll();
            if (job == null) return;
            running.add(job);
            Thread.ofVirtual().name("file-operation-" + job.id).start(job::execute);
        }
    }

    /** A live job owns callbacks only until its work finishes. */
    @lombok.RequiredArgsConstructor
    private final class Job {
        /** Row identity. */
        private final long id;
        /** Navigation priority. */
        private final boolean display;
        /** Diagnostic label. */
        private final String name;
        /** Owning batch cancellation. */
        private final Runnable cancel;
        /** Blocking step. */
        private final Work work;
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
