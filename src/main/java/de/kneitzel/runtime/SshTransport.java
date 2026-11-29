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

    /** Closes a blocked transfer channel as well as signalling progress cancellation. */
    default void cancelTransfer() {}

    @Override
    void close();
}
