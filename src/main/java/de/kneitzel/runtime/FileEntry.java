package de.kneitzel.runtime;

/**
 * One listed file-system entry.
 *
 * @param name exact name relative to the listed directory
 * @param directory whether it can be opened as a directory
 * @param regular whether it is a regular file
 * @param size size in bytes
 * @param modified last modification time, null if unavailable
 */
public record FileEntry(String name, boolean directory, boolean regular, long size, java.time.Instant modified) {
    /**
     * Describes a listing without a timestamp.
     * @param name displayed name
     * @param directory directory flag
     * @param regular regular file flag
     * @param size byte count
     */
    public FileEntry(String name, boolean directory, boolean regular, long size) {
        this(name, directory, regular, size, null);
    }
}
