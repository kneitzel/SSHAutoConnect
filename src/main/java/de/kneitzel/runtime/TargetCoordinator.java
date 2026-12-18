package de.kneitzel.runtime;

import static de.kneitzel.model.CommandEvent.*;

import de.kneitzel.*;
import de.kneitzel.config.Configurations;
import de.kneitzel.model.*;
import de.kneitzel.security.Credentials;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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
     * @param x11Status diagnostic from the selected X11 backend
     */
    public record Snapshot(
            State state,
            boolean busy,
            boolean transferring,
            Map<String, String> mappings,
            Map<String, CommandResult> commands,
            String message,
            String x11Status) {}

    /** Detached settings used for this session's entire lifetime. */
    private final SshConfig settings;
    /** Keyboard settings captured for the profile's managed X11 display. */
    private final X11Keyboard keyboard;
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
    /** Shared file admission policy, independent of shell and command workers. */
    private final FileQueue fileQueue;
    /** Tracks queued and active batches for cancellation on disconnect. */
    private final Set<TransferBatch> transfers = ConcurrentHashMap.newKeySet();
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
    /** Last published X11 diagnostic, used to notice a helper failure while SSH remains active. */
    private volatile String publishedForwarding = "";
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
        this(settings, factory, observer, X11Keyboard.LEGACY);
    }

    /**
     * Creates a coordinator around snapshots of target and keyboard settings.
     * @param settings target setup captured for this session
     * @param factory factory opening the SSH session
     * @param observer consumer of coordinator state snapshots
     * @param keyboard private display input used until this connection is replaced
     */
    public TargetCoordinator(SshConfig settings, SshTransport.Factory factory, Consumer<Snapshot> observer,
                             X11Keyboard keyboard) {
        this(settings, factory, observer, keyboard, new FileQueue(1));
    }

    /**
     * Participates in the application's global file queue.
     * @param settings session snapshot
     * @param factory transport provider
     * @param observer snapshot recipient
     * @param keyboard private display input
     * @param fileQueue shared admission controller
     */
    public TargetCoordinator(SshConfig settings, SshTransport.Factory factory, Consumer<Snapshot> observer,
                             X11Keyboard keyboard, FileQueue fileQueue) {
        this.fileQueue = fileQueue;
        this.settings = Configurations.copy(settings, SshConfig.class);
        this.keyboard = keyboard;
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
     * Identifies the persisted SSH target represented by this coordinator.
     *
     * @return the target's stable ID
     */
    public String targetId() {
        return settings.getId();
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
     * Opens an independent terminal channel on the current connection attempt.
     *
     * @param columns initial terminal width in cells
     * @param rows initial terminal height in cells
     * @return future for the open shell, or an opening failure
     */
    public CompletableFuture<SshShell> openShell(int columns, int rows) {
        SshTransport current = transport;
        if (disconnectRequested.get() || state == State.CONNECTING || current == null || !current.connected())
            return CompletableFuture.failedFuture(new IllegalStateException("Connect this target first"));
        return CompletableFuture.supplyAsync(
                () -> {
                    try {
                        if (disconnectRequested.get() || transport != current)
                            throw new IllegalStateException("SSH connection is closing");
                        SshShell shell = current.openShell(columns, rows);
                        if (disconnectRequested.get() || transport != current) {
                            shell.close();
                            throw new IllegalStateException("SSH connection is closing");
                        }
                        return shell;
                    } catch (Exception e) {
                        throw new CompletionException(e);
                    }
                },
                executor);
    }

    /**
     * Opens a loopback listener owned by one desktop attempt on this target.
     * Cancel the returned future while opening. If cancellation loses to successful completion,
     * the caller receives the lease and must close it on disconnect or connection failure.
     *
     * @param endpoint selected immutable desktop settings
     * @return future for the leased listener, never retargeted to a replacement SSH session
     */
    public CompletableFuture<DesktopForward> openDesktopForward(DesktopEndpoint endpoint) {
        try {
            Configurations.validateDesktopEndpoint(endpoint, settings);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        if (!settings.getId().equals(endpoint.sshTargetId()))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid desktop SSH route"));
        SshTransport current = transport;
        if (disconnectRequested.get() || current == null || !current.connected())
            return CompletableFuture.failedFuture(new IllegalStateException("Connect this target first"));
        CompletableFuture<DesktopForward> result = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                if (result.isCancelled()) return;
                try {
                    if (disconnectRequested.get() || transport != current)
                        throw new IllegalStateException("SSH connection is closing");
                    DesktopForward forward = current.openDesktopForward(endpoint.host(), endpoint.port());
                    if (disconnectRequested.get() || transport != current || !current.connected()) {
                        forward.close();
                        throw new IllegalStateException("SSH connection is closing");
                    }
                    if (!result.complete(forward)) forward.close();
                } catch (Exception e) {
                    if (!result.completeExceptionally(e) && result.isCancelled())
                        log.warn("Could not finish cancelled desktop forwarding", e);
                }
            });
        } catch (RejectedExecutionException e) {
            result.completeExceptionally(e);
        }
        return result;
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
        return !transfers.isEmpty();
    }

    /**
     * Reads the most recent lifecycle state.
     *
     * @return most recent connection state
     */
    public State state() {
        return state;
    }

    /**
     * Captures this transport and registers a shared batch until completion.
     * @param batch operation to cancel on disconnect
     * @return access bound to the captured session
     * @throws IllegalStateException if no live transport is available
     */
    SftpFiles register(TransferBatch batch) {
        var current = transport;
        if (!fileSessionAvailable(current)) throw new IllegalStateException("SSH disconnected");
        var access = current.fileAccess();
        transfers.add(batch);
        batch.getCompletion().whenComplete((ignored, error) -> {
            transfers.remove(batch);
            publish();
        });
        if (!fileSessionAvailable(current)) batch.cancel();
        publish();
        return access;
    }

    /** Signals cancellation to the running command. */
    public void cancelCommand() {
        cancel.set(true);
    }

    /** Signals cancellation and closes an active transfer channel when needed. */
    public void cancelTransfer() {
        transfers.forEach(TransferBatch::cancel);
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
                    forceClose();
                    state = State.CONNECTING;
                    message = "";
                    results.clear();
                    attempted.clear();
                    active.clear();
                    mappingStatus.clear();
                    publish();
                    SshTransport current = factory.open(settings, credentials);
                    transport = current;
                    try {
                        if (cancel.get() || disconnectRequested.get())
                            throw new InterruptedException("Connection cancelled");
                        if (settings.getX11Forwarding() != X11ForwardingMode.DISABLED)
                            current.prepareX11(settings, credentials, keyboard);
                        if (cancel.get() || disconnectRequested.get())
                            throw new InterruptedException("Connection cancelled");
                        if (!current.connected()) throw new IOException("SSH connection lost during startup");
                    } catch (Exception failure) {
                        forceClose();
                        throw failure;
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
                        while (transferring() && System.nanoTime() < deadline) Thread.sleep(20);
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
        var outcome = new AtomicReference<TransferUpdate>();
        TransferBatch batch = transferFiles(List.of(new FileTransfer(upload, local, remote)),
                update -> {
                    outcome.set(update);
                    if (update.state() == TransferUpdate.State.COPYING
                            || update.state() == TransferUpdate.State.COMPLETE)
                        progress.accept(update.progress());
                }, file -> overwrite.getAsBoolean());
        return batch.getCompletion().thenAccept(ignored -> {
            TransferUpdate result = outcome.get();
            if (result.state() != TransferUpdate.State.COMPLETE)
                throw new CompletionException(new IOException(result.detail()));
        });
    }

    /**
     * Lists an SFTP directory on the current connection.
     *
     * @param path remote path, or null for the session's default directory
     * @return cancellable request for the canonical directory and its entries
     */
    public DirectoryListing listFiles(String path) {
        SshTransport current = transport;
        AtomicBoolean cancelled = new AtomicBoolean();
        DirectoryListing listing = new DirectoryListing(cancelled,
                () -> Thread.startVirtualThread(() -> {
                    fileQueue.withdraw(cancelled);
                    current.cancelListing(cancelled);
                }));
        if (!fileSessionAvailable(current)) {
            listing.finish(null, new IllegalStateException("Connect this target first"));
            return listing;
        }
        fileQueue.submit(true, "List " + Objects.toString(path, "Home"), listing::cancel, cancelled, progress -> {
            try {
                if (cancelled.get()) throw new CancellationException();
                RemoteDirectory directory = current.listFiles(path, cancelled);
                if (!fileSessionAvailable(current)) throw new IllegalStateException("SSH connection closed");
                listing.finish(directory, null);
                return "Complete";
            } catch (Exception e) {
                listing.finish(null, e);
                if (cancelled.get()) throw new CancellationException();
                throw e;
            }
        });
        return listing;
    }

    /**
     * Queues an immutable set of files to copy independently on the current SSH connection.
     * Callbacks can run concurrently and finish in any order. Use the update index for identity.
     *
     * @param files captured source and destination addresses
     * @param updates observer of progress and a terminal outcome for each file
     * @param overwrite decision on replacing the destination for a file
     * @return handle for completion and cancellation of this batch
     */
    public TransferBatch transferFiles(List<FileTransfer> files, Consumer<TransferUpdate> updates,
                                       Predicate<FileTransfer> overwrite) {
        List<FileTransfer> captured = List.copyOf(files);
        SshTransport current = transport;
        AtomicBoolean cancelled = new AtomicBoolean();
        TransferBatch batch = new TransferBatch(cancelled,
                () -> Thread.startVirtualThread(() -> {
                    fileQueue.withdraw(cancelled);
                    current.cancelTransfer(cancelled);
                }));
        if (!fileSessionAvailable(current)) {
            batch.finish(new IllegalStateException("Connect this target first"));
            return batch;
        }
        transfers.add(batch);
        if (!fileSessionAvailable(current)) batch.cancel();
        var jobs = new ArrayList<CompletableFuture<String>>();
        for (int index = 0; index < captured.size(); index++) {
            int position = index;
            FileTransfer file = captured.get(index);
            jobs.add(fileQueue.submit(false, (file.upload() ? "Upload " : "Download ") + file.remote(),
                    batch::cancel, cancelled, progress -> copyItem(current, file, position, cancelled, update -> {
                        progress.accept(update.progress());
                        updates.accept(update);
                    }, overwrite)).thenApply(status -> {
                        if ("Withdrawn".equals(status)) updates.accept(new TransferUpdate(position,
                                TransferUpdate.State.CANCELLED, 0, "Transfer cancelled"));
                        return status;
                    }));
        }
        CompletableFuture.allOf(jobs.toArray(CompletableFuture[]::new)).whenComplete((ignored, error) -> {
            transfers.remove(batch);
            publish();
            batch.finish(error == null ? null : new CompletionException(error));
        });
        publish();
        return batch;
    }

    /**
     * Checks whether a file operation still belongs to the usable SSH connection.
     *
     * @param current transport captured when the file operation was requested
     * @return whether new SFTP operations can use that transport
     */
    private boolean fileSessionAvailable(SshTransport current) {
        return !disconnectRequested.get() && current != null && current == transport
                && current.connected();
    }

    /**
     * Reports progress and one final outcome for the queue item.
     *
     * @param current transport captured by the batch
     * @param file source and destination for this item
     * @param index item's position in the batch
     * @param cancelled batch cancellation signal
     * @param updates progress and outcome observer
     * @param overwrite approval callback for this batch
     * @return final status for the queue
     */
    private String copyItem(SshTransport current, FileTransfer file, int index, AtomicBoolean cancelled,
                          Consumer<TransferUpdate> updates, Predicate<FileTransfer> overwrite) {
        if (cancelled.get() || !fileSessionAvailable(current)) {
            updates.accept(new TransferUpdate(index, TransferUpdate.State.CANCELLED, 0,
                    cancelled.get() ? "Transfer cancelled" : "SSH connection closed"));
            return "Cancelled";
        }
        updates.accept(new TransferUpdate(index, TransferUpdate.State.COPYING, 0, ""));
        TransferUpdate outcome;
        try {
            boolean copied = current.transferFile(file, cancelled, progress ->
                    updates.accept(new TransferUpdate(index, TransferUpdate.State.COPYING, progress, "")),
                    () -> !cancelled.get() && fileSessionAvailable(current) && overwrite.test(file));
            outcome = copied ? new TransferUpdate(index, TransferUpdate.State.COMPLETE, 1, "")
                    : new TransferUpdate(index, TransferUpdate.State.SKIPPED, 0, "Overwrite skipped");
        } catch (SftpFiles.PublicationUnconfirmed e) {
            outcome = new TransferUpdate(index, TransferUpdate.State.UNCONFIRMED, 0, safe(e));
        } catch (Exception e) {
            var status = cancelled.get() || e instanceof CancellationException
                    ? TransferUpdate.State.CANCELLED : TransferUpdate.State.FAILED;
            outcome = new TransferUpdate(index, status, 0, safe(e));
        }
        updates.accept(outcome);
        return outcome.state() + (outcome.detail().isEmpty() ? "" : " · " + outcome.detail());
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
            forceClose();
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
        SshTransport t;
        synchronized (this) {
            t = transport;
            transport = null;
        }
        if (t != null) t.close();
        state = State.NOT_CONNECTED;
        mappingStatus.replaceAll((id, value) -> "Not forwarding");
    }

    /** Schedules cleanup after transport loss or publishes a backend status change. */
    public void pollConnection() {
        if (busy.get() || state == State.NOT_CONNECTED) return;
        SshTransport current = transport;
        if (current == null || !current.connected()) {
            if (!busy.compareAndSet(false, true)) return;
            try {
                executor.execute(() -> {
                    try {
                        if (transport == current && !disconnectRequested.get()) {
                            cancelTransfer();
                            message = "SSH connection lost; remote outcome unconfirmed";
                            forceClose();
                        }
                    } finally {
                        busy.set(false);
                        publish();
                    }
                });
            } catch (RejectedExecutionException e) {
                busy.set(false);
            }
        } else if (!publishedForwarding.equals(current.x11Status())) {
            publish();
        }
    }

    /** Delivers the current session snapshot to the observer. */
    private synchronized void publish() {
        SshTransport current = transport;
        String forwarding = current != null && current.connected() ? current.x11Status() : "";
        publishedForwarding = forwarding;
        observer.accept(
                new Snapshot(
                        state,
                        busy.get(),
                        transferring(),
                        Map.copyOf(mappingStatus),
                        Map.copyOf(results),
                        message,
                        forwarding));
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
        disconnectRequested.set(true);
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
