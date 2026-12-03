package de.kneitzel.runtime;

import java.io.InputStream;
import java.io.OutputStream;

/** One interactive SSH shell with a pseudo-terminal, either a channel or an OpenSSH client. */
public interface SshShell extends AutoCloseable {
    /**
     * Exposes the terminal stream for reading.
     * @return combined terminal output from the remote shell
     */
    InputStream output();

    /**
     * Exposes the terminal stream for writing.
     * @return input stream destination for the remote shell
     */
    OutputStream input();

    /**
     * Checks whether this interactive shell is still usable.
     * @return whether the shell channel and its SSH transport are open
     */
    boolean connected();

    /**
     * Checks the underlying transport independently of the shell.
     * @return whether the observed SSH transport is still connected, or none is observed
     */
    boolean transportConnected();

    /**
     * Reads the exit result from the session when available.
     * @return exit status reported by the server, or a negative value if unavailable
     */
    int exitStatus();

    /**
     * Updates the remote pseudo-terminal geometry.
     *
     * @param columns terminal width in cells
     * @param rows terminal height in cells
     */
    void resize(int columns, int rows);

    /** Supplies backend status updates to the attached terminal, possibly from a worker. */
    default void watchStatus(java.util.function.Consumer<String> status) {}

    /** Closes this terminal and releases its streams and any client it owns. */
    @Override
    void close();
}
