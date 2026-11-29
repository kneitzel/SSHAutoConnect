package de.kneitzel.runtime;

import static de.kneitzel.model.CommandEvent.*;

import de.kneitzel.*;
import de.kneitzel.config.Configurations;
import de.kneitzel.model.*;
import de.kneitzel.security.Credentials;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Owns one immutable settings snapshot and tracks invocation success per assignment. */
@lombok.extern.slf4j.Slf4j
public final class TargetCoordinator implements AutoCloseable {
    /** Connection and setup state reported to the desktop. */
    public enum State {
        /** No usable SSH session is present. */
        NOT_CONNECTED,
        /** Authentication or connection setup is in progress. */
        CONNECTING,
        /** The session is established but some required setup remains incomplete. */
        PARTLY_CONNECTED,
        /** The session and required setup are ready for use. */
        CONNECTED,
        /** Cleanup is in progress before closing the session. */
        DISCONNECTING
    }

    /**
     * Immutable view of connection, transfer and command state published to the UI.
     *
     * @param state connection and setup state
     * @param busy whether a session operation is in progress
     * @param transferring whether a file transfer is active
     * @param mappings current forwarding status by identifier
     * @param commands recorded command outcomes by identity
     * @param message diagnostic or progress text shown to the operator
     */
    public record Snapshot(
            State state,
            boolean busy,
            boolean transferring,
            Map<String, String> mappings,
            Map<String, CommandResult> commands,
            String message) {}

    /** Detached settings used for this session's entire lifetime. */
    private final SshConfig settings;
    /** Opens the transport used by a connection attempt. */
    private final SshTransport.Factory factory;
    /** Receives state snapshots following coordinator transitions. */
    private final Consumer<Snapshot> observer;
    /** Runs session operations outside the calling thread. */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    /** Signals orderly disconnect to concurrent operations. */
    private final AtomicBoolean disconnectRequested = new AtomicBoolean();
    /** Tracks admission of exclusive session operations. */
    private final AtomicBoolean busy = new AtomicBoolean();
    /** Cancellation flag observed by the running command. */
    private final AtomicBoolean cancel = new AtomicBoolean();
    /** Tracks an outstanding file transfer. */
    private final AtomicBoolean transferBusy = new AtomicBoolean();
    /** Cancellation flag observed by the active transfer. */
    private final AtomicBoolean transferCancel = new AtomicBoolean();
    /** Forwardings for which setup has been attempted and cleanup may be needed. */
    private final Set<String> attempted = new LinkedHashSet<>();
    /** Forwardings successfully installed on the current session. */
    private final Set<String> active = new LinkedHashSet<>();
    /** Recorded outcomes of assigned commands by assignment identity. */
    private final Map<String, CommandResult> results = new ConcurrentHashMap<>();
    /** Human-readable status of each configured forwarding. */
    private final Map<String, String> mappingStatus = new ConcurrentHashMap<>();
    /** SSH session associated with the current connection attempt. */
    private volatile SshTransport transport;
    /** Most recent lifecycle state. */
    private volatile State state = State.NOT_CONNECTED;
    /** Most recent status message for the observer. */
    private volatile String message = "";

    /**
     * Creates a coordinator around a snapshot of target settings.
     *
     * @param settings target setup captured for this session
     * @param factory factory opening the SSH session
     * @param observer consumer of coordinator state snapshots
     */
    public TargetCoordinator(
            SshConfig settings, SshTransport.Factory factory, Consumer<Snapshot> observer) {
        this.settings = Configurations.copy(settings, SshConfig.class);
        this.factory = factory;
        this.observer = observer;
    }

    /**
     * Copies the target settings used by this coordinator.
     *
     * @return detached copy of the session settings
     */
    public SshConfig settings() {
        return Configurations.copy(settings, SshConfig.class);
    }

    /**
     * Tests whether the underlying transport is connected.
     *
     * @return whether the transport is connected
     */
    public boolean connected() {
        SshTransport t = transport;
        return t != null && t.connected();
    }

    /**
     * Reports whether an exclusive session operation is in progress.
     *
     * @return whether an exclusive operation is running
     */
    public boolean busy() {
        return busy.get();
    }

    /**
     * Reports whether a file transfer is in progress.
     *
     * @return whether a file transfer is in progress
     */
    public boolean transferring() {
        return transferBusy.get();
    }

    /**
     * Reads the most recent lifecycle state.
     *
     * @return most recent connection state
     */
    public State state() {
        return state;
    }

    /** Signals cancellation to the running command. */
    public void cancelCommand() {
        cancel.set(true);
    }

    /** Signals cancellation and closes an active transfer channel when needed. */
    public void cancelTransfer() {
        transferCancel.set(true);
        SshTransport t = transport;
        if (t != null) t.cancelTransfer();
    }

    /**
     * Opens the SSH session and attempts the configured setup steps.
     *
     * @param credentials session authentication material
     * @return future completed after the connection and setup attempt
     */
    public CompletableFuture<Void> connect(Credentials credentials) {
        if (!busy.get() && !connected()) disconnectRequested.set(false);
        return operation(
                () -> {
                    if (connected()) return;
                    state = State.CONNECTING;
                    results.clear();
                    attempted.clear();
                    active.clear();
                    mappingStatus.clear();
                    publish();
                    transport = factory.open(settings, credentials);
                    if (cancel.get()) {
                        transport.close();
                        throw new IllegalStateException("Connection cancelled");
                    }
                    setup();
                });
    }

    /**
     * Resumes incomplete setup while preserving successful actions.
     *
     * @return future completed after the retry attempt
     */
    public CompletableFuture<Void> retry() {
        return operation(
                () -> {
                    requireConnected();
                    setup();
                });
    }

    /**
     * Applies session assignments and installs eligible forwardings in order.
     *
     * @throws Exception if the SSH session or requested transport operation fails
     */
    private void setup() throws Exception {
        boolean sessionReady =
                event(settings.getAssignments(), AFTER_SSH_CONNECTED, false, Long.MAX_VALUE);
        if (sessionReady)
            for (PortMapping mapping : settings.getPortMappings()) {
                if (cancel.get()) break;
                if (!active.contains(mapping.getId())) {
                    attempted.add(mapping.getId());
                    if (!event(
                            mapping.getAssignments(),
                            BEFORE_FORWARDING_START,
                            false,
                            Long.MAX_VALUE)) {
                        mappingStatus.put(mapping.getId(), "Required preparation failed");
                        continue;
                    }
                    try {
                        transport.forward(mapping);
                        active.add(mapping.getId());
                        mappingStatus.put(mapping.getId(), "Forwarding active");
                    } catch (Exception e) {
                        mappingStatus.put(mapping.getId(), "Forwarding failed: " + safe(e));
                        continue;
                    }
                }
                if (!event(mapping.getAssignments(), AFTER_FORWARDING_START, false, Long.MAX_VALUE))
                    mappingStatus.put(
                            mapping.getId(), "Forwarding active; required command failed");
                else mappingStatus.put(mapping.getId(), "Forwarding active");
            }
        updateState();
        publish();
    }

    /**
     * Runs eligible assignments for one lifecycle transition.
     *
     * @param assignments ordered commands assigned to lifecycle events
     * @param event session or forwarding lifecycle transition
     * @param cleanup whether commands are running during disconnect cleanup
     * @param deadline monotonic time limit for the operation
     * @return whether the transition can continue after processing assignments
     * @throws Exception if the SSH session or requested transport operation fails
     */
    private boolean event(
            List<CommandAssignment> assignments, CommandEvent event, boolean cleanup, long deadline)
            throws Exception {
        for (CommandAssignment assignment : assignments) {
            if (assignment.getEvent() != event) continue;
            if (System.nanoTime() >= deadline) {
                message = "Cleanup deadline reached; remote cleanup incomplete";
                return false;
            }
            String key = (cleanup ? "cleanup:" : "") + assignment.getId();
            CommandResult previous = results.get(key);
            if (!cleanup && previous != null && (previous.succeeded() || !assignment.isRequired()))
                continue;
            if (!cleanup && cancel.get()) return false;
            NamedCommand command = command(assignment.getCommandId());
            CommandResult result;
            try {
                result =
                        transport.execute(
                                command, cleanup ? new AtomicBoolean() : cancel, deadline);
            } catch (Exception e) {
                result = CommandResult.unconfirmed("Remote outcome unconfirmed: " + safe(e));
            }
            results.put(key, result);
            if (cleanup && !result.succeeded()) {
                message =
                        "Remote cleanup incomplete: "
                                + command.getName()
                                + " ("
                                + result.outcome()
                                + ")";
                log.warn("{} [{}]", message, settings.getId());
            }
            publish();
            if (!result.succeeded() && assignment.isRequired() && !cleanup) return false;
        }
        return true;
    }

    /**
     * Resolves a command from the session's settings by stable identity.
     *
     * @param id named-command identifier from the session settings
     * @return configured command with the requested identifier
     */
    private NamedCommand command(String id) {
        return settings.getCommands().stream()
                .filter(c -> c.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown command"));
    }

    /**
     * Runs a named command explicitly on the connected target.
     *
     * @param commandId stable identifier of the named command
     * @return future tracking explicit command execution
     */
    public CompletableFuture<Void> run(String commandId) {
        return operation(
                () -> {
                    requireConnected();
                    NamedCommand command = command(commandId);
                    CommandResult result;
                    try {
                        result = transport.execute(command, cancel, Long.MAX_VALUE);
                    } catch (Exception e) {
                        result =
                                CommandResult.unconfirmed("Remote outcome unconfirmed: " + safe(e));
                    }
                    results.put("manual:" + commandId, result);
                    message = "Manual command: " + result.outcome();
                    publish();
                });
    }

    /**
     * Runs cleanup within its deadline and closes the session.
     *
     * @param seconds time limit in seconds
     * @return future tracking cleanup and disconnection
     */
    public CompletableFuture<Void> disconnect(int seconds) {
        disconnectRequested.set(true);
        cancel.set(true);
        cancelTransfer();
        return CompletableFuture.runAsync(
                () -> {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
                    while (!busy.compareAndSet(false, true)) {
                        if (System.nanoTime() >= deadline) {
                            message = "Cleanup deadline reached; remote cleanup incomplete";
                            forceClose();
                            publish();
                            return;
                        }
                        try {
                            Thread.sleep(20);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            forceClose();
                            return;
                        }
                    }
                    try {
                        state = State.DISCONNECTING;
                        publish();
                        while (transferBusy.get() && System.nanoTime() < deadline) Thread.sleep(20);
                        SshTransport t = transport;
                        if (t != null && t.connected()) {
                            for (PortMapping mapping : settings.getPortMappings())
                                if (attempted.contains(mapping.getId())) {
                                    event(
                                            mapping.getAssignments(),
                                            BEFORE_FORWARDING_STOP,
                                            true,
                                            deadline);
                                    if (active.contains(mapping.getId()))
                                        try {
                                            t.stopForward(mapping);
                                        } catch (Exception e) {
                                            message =
                                                    "Could not confirm forwarding cleanup: "
                                                            + safe(e);
                                        }
                                    event(
                                            mapping.getAssignments(),
                                            AFTER_FORWARDING_STOP,
                                            true,
                                            deadline);
                                }
                            event(
                                    settings.getAssignments(),
                                    BEFORE_SSH_DISCONNECTED,
                                    true,
                                    deadline);
                        } else if (t != null) message = "SSH lost; remote cleanup unconfirmed";
                    } catch (Exception e) {
                        message = "Cleanup incomplete: " + safe(e);
                    } finally {
                        forceClose();
                        busy.set(false);
                        publish();
                    }
                },
                executor);
    }

    /**
     * Starts an SFTP transfer independently of command execution.
     *
     * @param upload true to send the local file, false to download
     * @param local local path used by the SFTP transfer
     * @param remote path on the remote SFTP filesystem
     * @param progress consumer of transfer progress updates
     * @param overwrite decision on replacing an existing destination
     * @return future tracking the transfer
     */
    public CompletableFuture<Void> transfer(
            boolean upload,
            Path local,
            String remote,
            DoubleConsumer progress,
            BooleanSupplier overwrite) {
        if (!connected() || disconnectRequested.get())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Connect this target first"));
        if (!transferBusy.compareAndSet(false, true))
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Transfer already active"));
        transferCancel.set(false);
        if (disconnectRequested.get()) {
            transferBusy.set(false);
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Target is disconnecting"));
        }
        publish();
        return CompletableFuture.runAsync(
                () -> {
                    try {
                        transport.transfer(
                                upload, local, remote, transferCancel, progress, overwrite);
                        message = "Transfer complete";
                    } catch (Exception e) {
                        message =
                                transferCancel.get()
                                        ? "Transfer cancelled; remote uploads may be incomplete"
                                        : "Transfer failed: " + safe(e);
                        throw new CompletionException(e);
                    } finally {
                        transferBusy.set(false);
                        publish();
                    }
                },
                executor);
    }

    /**
     * Schedules exclusive work and publishes changes to the busy state.
     *
     * @param work operation to run
     * @return future reporting completion or failure of the work
     */
    private CompletableFuture<Void> operation(ThrowingRunnable work) {
        if (disconnectRequested.get())
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Target is disconnecting"));
        if (!busy.compareAndSet(false, true))
            return CompletableFuture.failedFuture(new IllegalStateException("Target is busy"));
        cancel.set(false);
        if (disconnectRequested.get()) {
            busy.set(false);
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Target is disconnecting"));
        }
        publish();
        return CompletableFuture.runAsync(
                () -> {
                    try {
                        work.run();
                    } catch (Exception e) {
                        message = safe(e);
                        throw new CompletionException(e);
                    } finally {
                        if (state != State.DISCONNECTING) updateState();
                        busy.set(false);
                        publish();
                    }
                },
                executor);
    }

    /** Recomputes connection readiness from transport and setup outcomes. */
    private void updateState() {
        if (!connected()) {
            state = State.NOT_CONNECTED;
            return;
        }
        boolean complete =
                active.size() == settings.getPortMappings().size()
                        && requiredSucceeded(settings.getAssignments(), AFTER_SSH_CONNECTED);
        for (PortMapping m : settings.getPortMappings())
            complete &=
                    requiredSucceeded(m.getAssignments(), BEFORE_FORWARDING_START)
                            && requiredSucceeded(m.getAssignments(), AFTER_FORWARDING_START);
        state = complete ? State.CONNECTED : State.PARTLY_CONNECTED;
    }

    /**
     * Checks whether required assignments for the transition have succeeded.
     *
     * @param assignments ordered commands assigned to lifecycle events
     * @param event session or forwarding lifecycle transition
     * @return whether all required commands for this event succeeded
     */
    private boolean requiredSucceeded(List<CommandAssignment> assignments, CommandEvent event) {
        return assignments.stream()
                .filter(a -> a.getEvent() == event && a.isRequired())
                .allMatch(
                        a -> results.containsKey(a.getId()) && results.get(a.getId()).succeeded());
    }

    /** Rejects operations that require an established session. */
    private void requireConnected() {
        if (!connected()) throw new IllegalStateException("Connect this target first");
    }

    /** Safe when force-closing after an overall deadline while a worker unwinds. */
    private void forceClose() {
        SshTransport t = transport;
        if (t != null) t.close();
        state = State.NOT_CONNECTED;
        mappingStatus.replaceAll((id, value) -> "Not forwarding");
    }

    /** Publishes a lost connection when the underlying transport has gone away. */
    public void pollConnection() {
        if (!busy.get() && state != State.NOT_CONNECTED && !connected()) {
            forceClose();
            message = "SSH connection lost; remote outcome unconfirmed";
            publish();
        }
    }

    /** Delivers the current session snapshot to the observer. */
    private synchronized void publish() {
        observer.accept(
                new Snapshot(
                        state,
                        busy.get(),
                        transferBusy.get(),
                        Map.copyOf(mappingStatus),
                        Map.copyOf(results),
                        message));
    }

    /**
     * Extracts a diagnostic even when the exception has no message.
     *
     * @param e exception to describe
     * @return exception message or its type name if no message is available
     */
    private static String safe(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    @Override
    public void close() {
        cancel.set(true);
        cancelTransfer();
        forceClose();
        executor.shutdownNow();
    }

    /** A session operation that can report a checked failure. */
    @FunctionalInterface
    private interface ThrowingRunnable {
        /**
         * Performs the scheduled operation.
         *
         * @throws Exception if the SSH session or requested transport operation fails
         */
        void run() throws Exception;
    }
}
