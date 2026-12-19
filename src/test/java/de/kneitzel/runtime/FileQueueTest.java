package de.kneitzel.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises admission independently of disk and network speed. */
class FileQueueTest {
    /** Creates the scheduling fixture. */
    FileQueueTest() {}

    /**
     * A blocked transfer cannot strand a cancelled request or poison later jobs.
     * @throws Exception on timeout or unexpected failure
     */
    @Test @Timeout(10)
    void withdrawAndRecover() throws Exception {
        var queue = new FileQueue(1);
        var release = new CountDownLatch(1);
        var token = new java.util.concurrent.atomic.AtomicBoolean();
        queue.submit(false, "blocked", () -> {}, p -> {
            release.await();
            throw new java.io.IOException("expected");
        });
        try {
            var removed = queue.submit(false, "cancel", () -> {}, token, p -> fail());
            var survivor = queue.submit(false, "other", () -> {}, p -> "Done");
            token.set(true);
            queue.withdraw(token);
            assertEquals("Withdrawn", removed.get(1, TimeUnit.SECONDS));
            release.countDown();
            assertEquals("Done", survivor.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    /**
     * Verifies two ordinary slots and a single priority escape slot.
     * @throws Exception on timeout or worker failure
     */
    @Test @Timeout(10)
    void navigationPassesWaitingWrites() throws Exception {
        var queue = new FileQueue(2);
        var started = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var shown = new CountDownLatch(1);
        var finishRead = new CountDownLatch(1);
        FileQueue.Work copy = progress -> {
            started.countDown();
            release.await();
            return "Copied";
        };
        try {
            queue.submit(false, "one", () -> {}, copy);
            queue.submit(false, "two", () -> {}, copy);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            var waiting = queue.submit(false, "three", () -> {}, copy);
            queue.submit(true, "list", () -> {}, progress -> {
                shown.countDown();
                finishRead.await();
                return "Listed";
            });
            assertTrue(shown.await(2, TimeUnit.SECONDS));
            var next = queue.submit(true, "tree", () -> {}, progress -> "Expanded");
            assertEquals("tree", queue.rows().get(3).name());
            assertFalse(next.isDone());
            finishRead.countDown();
            assertEquals("Expanded", next.get(2, TimeUnit.SECONDS));
            assertFalse(waiting.isDone());
            queue.setLimit(1);
            release.countDown();
            assertEquals("Copied", waiting.get(2, TimeUnit.SECONDS));
            assertThrows(IllegalArgumentException.class, () -> queue.setLimit(0));
        } finally {
            release.countDown();
            finishRead.countDown();
        }
    }
}
