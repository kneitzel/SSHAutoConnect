package de.kneitzel.runtime;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Covers the local publication fallback used when hard links are unavailable. */
class SftpFilesTest {
    /** Creates the local publication fixture. */
    SftpFilesTest() {}

    /**
     * Publishes a staged file through exclusive creation and protects an existing destination.
     * @param directory isolated destination directory
     * @throws IOException if the fixture cannot be prepared or read
     */
    @Test
    void stagedCopyDoesNotClobberAnExistingFile(@TempDir Path directory) throws IOException {
        Path stage = Files.writeString(directory.resolve("stage"), "downloaded contents");
        Path destination = directory.resolve("destination");
        SftpFiles.copyToNewLocalFile(stage, destination, new AtomicBoolean());
        assertEquals(-1, Files.mismatch(stage, destination));
        Files.writeString(destination, "already exists");
        assertThrows(FileAlreadyExistsException.class,
                () -> SftpFiles.copyToNewLocalFile(stage, destination, new AtomicBoolean()));
        assertEquals("already exists", Files.readString(destination));
    }

    /**
     * Leaves the final name absent when cancellation precedes local publication.
     * @param directory isolated destination directory
     * @throws IOException if the fixture cannot be prepared
     */
    @Test
    void cancelledCopyDoesNotCreateDestination(@TempDir Path directory) throws IOException {
        Path stage = Files.writeString(directory.resolve("stage"), "downloaded contents");
        Path destination = directory.resolve("destination");
        assertThrows(CancellationException.class,
                () -> SftpFiles.copyToNewLocalFile(stage, destination, new AtomicBoolean(true)));
        assertFalse(Files.exists(destination));
    }
}
