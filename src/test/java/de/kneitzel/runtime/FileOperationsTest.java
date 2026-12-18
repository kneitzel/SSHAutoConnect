package de.kneitzel.runtime;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static de.kneitzel.runtime.FileOperations.*;

/** Real filesystem coverage for publication, recursion and cancellation. */
@Timeout(10)
class FileOperationsTest {
    /** Creates the local fixture. */
    FileOperationsTest() {}

    /** Synthetic filesystem. */
    @TempDir Path temp;
    /** One slot exposes recursive worker starvation. */
    private final FileQueue queue = new FileQueue(1);

    /**
     * Captures an address within the fixture.
     * @param relative relative name
     * @return absolute local address
     */
    private FileLocation local(String relative) {
        return new FileLocation(null, temp.resolve(relative).toString());
    }

    /**
     * Checks snapshots, overwrite, skip and cancellation with queued siblings.
     * @throws Exception on fixture or transfer failure
     */
    @Test void decisionsArePerFile() throws Exception {
        Files.createDirectory(temp.resolve("out"));
        for (String name : List.of("a", "b", "c", "d")) {
            Files.writeString(temp.resolve(name), "original");
            Files.writeString(temp.resolve("out/" + name), "old");
        }
        var decisions = new AtomicInteger();
        var batch = start(queue, Action.MOVE, List.of(local("a"), local("b"), local("c"), local("d")),
                local("out"), (from, source, to, destination, cancel) -> {
                    assertEquals(8, source.size());
                    assertEquals(3, destination.size());
                    assertNotNull(destination.modified());
                    return Decision.values()[decisions.getAndIncrement()];
                });
        assertThrows(CompletionException.class, () -> batch.getCompletion().join());
        assertTrue(batch.isCancelled());
        assertEquals(3, decisions.get());
        assertFalse(Files.exists(temp.resolve("a")));
        assertEquals("original", Files.readString(temp.resolve("out/a")));
        for (String name : List.of("b", "c", "d")) {
            assertTrue(Files.exists(temp.resolve(name)));
            assertEquals("old", Files.readString(temp.resolve("out/" + name)));
        }
    }

    /**
     * Rejects self and descendant copies before creating an entry.
     * @throws Exception on fixture failure
     */
    @Test void noRecursionIntoSource() throws Exception {
        Files.createDirectories(temp.resolve("tree/child"));
        for (String name : List.of("", "tree", "tree/child")) {
            var batch = start(queue, Action.COPY, List.of(local("tree")), local(name),
                    (a, b, c, d, token) -> fail());
            assertThrows(CompletionException.class, () -> batch.getCompletion().join());
        }
        assertFalse(Files.exists(temp.resolve("tree/child/tree")));
        assertThrows(IllegalArgumentException.class, () -> local("tree").child("../escape"));
    }

    /**
     * Substitutes a source directory while the worker is awaiting overwrite approval.
     * @param recursive whether to move a folder or a single selected file
     * @throws Exception on fixture failure
     */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void changedParentCannotRedirectSourceRemoval(boolean recursive) throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        var source = Files.createDirectory(temp.resolve("data"));
        var other = Files.createDirectory(temp.resolve("other"));
        var published = Files.createDirectories(temp.resolve("out/data"));
        Files.writeString(source.resolve("item"), "first");
        Files.writeString(other.resolve("item"), "preserve");
        Files.writeString(published.resolve("item"), "old");
        var batch = start(queue, Action.MOVE, List.of(local(recursive ? "data" : "data/item")),
                local(recursive ? "out" : "out/data"), (a, b, c, d, token) -> {
            try {
                Files.move(source, temp.resolve("saved"));
                Files.createSymbolicLink(source, other);
            } catch (java.io.IOException error) {
                throw new java.io.UncheckedIOException(error);
            }
            return Decision.OVERWRITE;
        });
        var error = assertThrows(CompletionException.class, () -> batch.getCompletion().join());
        assertTrue(error.getCause().getMessage().contains("Directory changed"));
        assertEquals("preserve", Files.readString(other.resolve("item")));
        assertEquals("first", Files.readString(temp.resolve("saved/item")));
    }

    /**
     * A recursive delete must never descend through a symbolic link.
     * @throws Exception on fixture failure
     */
    @Test void linksAreNotTraversed() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        Files.createDirectories(temp.resolve("tree"));
        Files.writeString(temp.resolve("keep"), "retained");
        Files.createSymbolicLink(temp.resolve("tree/link"), temp);
        var batch = start(queue, Action.DELETE, List.of(local("tree")), null, (a, b, c, d, token) -> fail());
        assertThrows(CompletionException.class, () -> batch.getCompletion().join());
        assertEquals("retained", Files.readString(temp.resolve("keep")));
    }
}
