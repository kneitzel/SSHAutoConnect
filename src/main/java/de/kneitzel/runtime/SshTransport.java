package de.kneitzel.runtime;

import de.kneitzel.*;
import de.kneitzel.model.NamedCommand;
import de.kneitzel.security.Credentials;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Transport operations for one SSH target session. */
public interface SshTransport extends AutoCloseable {
    /** Creates an authenticated transport for an individual target. */
    interface Factory {
        /**
         * Opens a session using the configured target and supplied credentials.
         *
         * @param config configuration document or target settings to use
         * @param credentials session authentication material
         * @return established transport for this target
         * @throws Exception if the SSH session or requested transport operation fails
         */
        SshTransport open(SshConfig config, Credentials credentials) throws Exception;
    }

    /**
     * Checks whether the SSH session remains connected.
     *
     * @return whether the underlying session remains connected
     */
    boolean connected();

    /**
     * Prepares optional terminal forwarding for the current authenticated transport.
     * @param settings captured profile forwarding policy
     * @param credentials session authentication material
     * @param keyboard private display input settings
     * @throws InterruptedException if connection preparation is cancelled
     */
    default void prepareX11(SshConfig settings, Credentials credentials, X11Keyboard keyboard)
            throws InterruptedException { }

    /**
     * Reports forwarding setup independently of ordinary SSH readiness.
     * @return current forwarding status, or an empty string when disabled
     */
    default String x11Status() { return ""; }

    /**
     * Opens a shell with a remote pseudo-terminal on this authenticated transport.
     *
     * @param columns initial terminal width in cells
     * @param rows initial terminal height in cells
     * @return independently closeable shell channel
     * @throws Exception if the shell cannot be opened
     */
    SshShell openShell(int columns, int rows) throws Exception;

    /**
     * Opens a desktop forwarding listener independent of configured mappings.
     *
     * @param host destination address as reached from the authenticated SSH host
     * @param port destination TCP port
     * @return owned loopback listener on an allocated port
     * @throws Exception if the transport cannot open the listener
     */
    DesktopForward openDesktopForward(String host, int port) throws Exception;

    /**
     * Starts local loopback forwarding for the configured mapping.
     *
     * @param mapping local forwarding rule
     * @throws Exception if the SSH session or requested transport operation fails
     */
    void forward(PortMapping mapping) throws Exception;

    /**
     * Removes the local forwarding identified by the mapping.
     *
     * @param mapping local forwarding rule
     * @throws Exception if the SSH session or requested transport operation fails
     */
    void stopForward(PortMapping mapping) throws Exception;

    /**
     * Runs a named command subject to cancellation and a monotonic deadline.
     *
     * @param command named command to edit or execute
     * @param cancel cancellation signal observed by the running operation
     * @param deadlineNanos absolute deadline in monotonic nanoseconds
     * @return observed command status and captured output
     * @throws Exception if the SSH session or requested transport operation fails
     */
    CommandResult execute(NamedCommand command, AtomicBoolean cancel, long deadlineNanos)
            throws Exception;

    /**
     * Transfers a file over SFTP with progress, cancellation and overwrite handling.
     *
     * @param upload true to send the local file, false to download
     * @param local local path used by the SFTP transfer
     * @param remote path on the remote SFTP filesystem
     * @param cancel cancellation signal observed by the running operation
     * @param progress consumer of transfer progress updates
     * @param overwrite decision on replacing an existing destination
     * @throws Exception if the SSH session or requested transport operation fails
     */
    void transfer(
            boolean upload,
            Path local,
            String remote,
            AtomicBoolean cancel,
            DoubleConsumer progress,
            BooleanSupplier overwrite)
            throws Exception;

    /**
     * Lists an SFTP directory.
     *
     * @param path remote path, or null for the session's default directory
     * @param cancel cancellation identity and signal for this listing
     * @return canonical directory and entries
     * @throws Exception if the directory cannot be listed
     */
    RemoteDirectory listFiles(String path, AtomicBoolean cancel) throws Exception;

    /**
     * Interrupts a directory listing without affecting other requests on the session.
     * @param cancel cancellation identity for the listing
     */
    void cancelListing(AtomicBoolean cancel);

    /**
     * Copies and publishes one regular file.
     *
     * @param file captured local and remote paths
     * @param cancel cancellation flag shared by this batch
     * @param progress observes the proportion copied
     * @param overwrite asks whether an existing destination may be replaced
     * @return true for a completed transfer, false if the conflict was declined
     * @throws Exception if the file is cancelled, fails, or its publication cannot be confirmed
     */
    default boolean transferFile(FileTransfer file, AtomicBoolean cancel, DoubleConsumer progress,
                                 BooleanSupplier overwrite) throws Exception {
        transfer(file.upload(), file.local(), file.remote(), cancel, progress, overwrite);
        return true;
    }

    /**
     * Supplies the session-bound implementation for recursive file operations.
     * @return SFTP access tied to this transport
     * @throws UnsupportedOperationException when unavailable
     */
    default SftpFiles fileAccess() {
        throw new UnsupportedOperationException("No SFTP filesystem");
    }

    /** Closes a blocked transfer channel as well as signalling progress cancellation. */
    default void cancelTransfer() {}

    /**
     * Interrupts a blocked copy only when the channel belongs to the given batch.
     *
     * @param cancel cancellation flag that identifies the batch
     */
    default void cancelTransfer(AtomicBoolean cancel) {
        cancelTransfer();
    }

    @Override
    void close();
}
