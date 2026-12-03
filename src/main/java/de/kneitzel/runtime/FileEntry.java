package de.kneitzel.runtime;

/**
 * One listed file-system entry.
 *
 * @param name exact name relative to the listed directory
 * @param directory whether it can be opened as a directory
 * @param regular whether it is a regular file
 * @param size size in bytes
 */
public record FileEntry(String name, boolean directory, boolean regular, long size) {}
