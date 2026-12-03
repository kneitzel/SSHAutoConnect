package de.kneitzel.runtime;

import java.util.List;

/**
 * Canonical SFTP directory address and its contents.
 *
 * @param path canonical remote directory path
 * @param entries file entries relative to that path
 */
public record RemoteDirectory(String path, List<FileEntry> entries) {
    /** Ensures the published directory listing cannot be modified by the transport. */
    public RemoteDirectory {
        entries = List.copyOf(entries);
    }

    /**
     * Joins a directory and an entry using remote SFTP path rules.
     *
     * @param directory remote directory
     * @param name exact filename
     * @return path of the entry within the directory
     */
    public static String child(String directory, String name) {
        if (name.isEmpty()
                || name.contains("/")
                || name.indexOf('\0') >= 0
                || name.equals(".")
                || name.equals("..")) throw new IllegalArgumentException("Invalid remote filename");
        return directory.endsWith("/") ? directory + name : directory + "/" + name;
    }

    /**
     * Finds the parent of an absolute SFTP path.
     *
     * @param path absolute path
     * @return parent directory, or the root for a top-level path
     */
    public static String parent(String path) {
        return path.substring(0, Math.max(1, path.lastIndexOf('/')));
    }
}
