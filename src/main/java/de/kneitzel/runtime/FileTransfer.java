package de.kneitzel.runtime;

import java.nio.file.Path;

/**
 * Immutable addresses captured when queuing a file transfer.
 *
 * @param upload true for local to remote, false for remote to local
 * @param local local file path
 * @param remote remote file path
 */
public record FileTransfer(boolean upload, Path local, String remote) {}
