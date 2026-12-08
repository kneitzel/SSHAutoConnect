package de.kneitzel;

import static de.kneitzel.model.CommandEvent.*;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.model.*;
import de.kneitzel.runtime.*;
import de.kneitzel.security.Credentials;

import org.junit.jupiter.api.*;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Exercises coordinator setup, retries, cancellation and bounded cleanup with a fake transport. */
class CoordinatorTest {

    /** Creates the CoordinatorTest fixture. */
    CoordinatorTest() {}

    /** Controlled SSH session that records requested forwarding and command operations. */
    static class Fake implements SshTransport {
        /** The lifecycle fixture has no forwarding sockets. */
        @Override
        public DesktopForward openDesktopForward(String host, int port) throws Exception {
            throw new UnsupportedOperationException();
        }

        /** The lifecycle fixture does not open interactive channels. */
        @Override
        public SshShell openShell(int columns, int rows) {
            throw new UnsupportedOperationException();
        }

        /** Creates the Fake fixture. */
        Fake() {}

        /** Whether the simulated transport currently reports a live connection. */
        volatile boolean connected = true;
        /** Local ports configured to fail during fake forwarding setup. */
        Set<Integer> failPorts = new HashSet<>();
        /** Ordered transport operations observed by the test. */
        List<String> calls = new CopyOnWriteArrayList<>();
        /** Commands configured to return an unsuccessful result. */
        Set<String> failCommands = new HashSet<>();
        /** Gate for keeping an operation in flight while the test exercises cancellation. */
        boolean block;

        /**
         * Reports the simulated connection state.
         *
         * @return simulated connection state
         */
        public boolean connected() {
            return connected;
        }

        /**
         * Records a forwarding attempt and simulates the configured port failures.
         *
         * @param m forwarding selected by the fixture
         * @throws Exception if a simulated transport operation fails or its completion cannot be observed
         */
        public void forward(PortMapping m) throws Exception {
            calls.add("forward:" + m.getLocalPort());
            if (failPorts.remove(m.getLocalPort())) throw new Exception("port busy");
        }

        /**
         * Records removal of the selected local forwarding.
         *
         * @param m forwarding selected by the fixture
         */
        public void stopForward(PortMapping m) {
            calls.add("stop:" + m.getLocalPort());
        }

        /**
         * Records a command and simulates success, failure or cancellation.
         *
         * @param c named command executed by the fake transport
         * @param cancel cancellation signal observed by the running operation
         * @param deadline monotonic time limit for the operation
         * @return simulated command result
         * @throws Exception if a simulated transport operation fails or its completion cannot be observed
         */
        public CommandResult execute(NamedCommand c, AtomicBoolean cancel, long deadline)
                throws Exception {
            calls.add(c.getName());
            while (block && !cancel.get() && System.nanoTime() < deadline) Thread.sleep(5);
            if (cancel.get() || System.nanoTime() >= deadline)
                return CommandResult.unconfirmed("interrupted");
            return failCommands.contains(c.getName())
                    ? CommandResult.failed("exit failed")
                    : new CommandResult(CommandResult.Outcome.SUCCEEDED, 0, "done");
        }

        @Override
        public RemoteDirectory listFiles(String path, AtomicBoolean cancel) {
            return new RemoteDirectory(path == null ? "/" : path, List.of());
        }

        @Override
        public void cancelListing(AtomicBoolean cancel) {}

        /**
         * Simulates transfer progress and observes the supplied cancellation signal.
         *
         * @param upload true to send the local file, false to download
         * @param local local path used by the SFTP transfer
         * @param remote path on the remote SFTP filesystem
         * @param cancel cancellation signal observed by the running operation
         * @param progress consumer of transfer progress updates
         * @param overwrite decision on replacing an existing destination
         */
        public void transfer(
                boolean upload,
                Path local,
                String remote,
                AtomicBoolean cancel,
                DoubleConsumer progress,
                BooleanSupplier overwrite) {}

        /** Marks the simulated session disconnected. */
        public void close() {
            connected = false;
            calls.add("close");
        }
    }

    /**
     * Adds a named command and its assignment to the target setup fixture.
     *
     * @param t target configuration for the fixture
     * @param list ordered command assignments or their view
     * @param event session or forwarding lifecycle transition
     * @param name display label or property name used by the editor
     * @param required whether a failed command blocks successful setup
     * @return newly created named command
     */
    static NamedCommand assign(
            SshConfig t,
            List<CommandAssignment> list,
            CommandEvent event,
            String name,
            boolean required) {
        NamedCommand c = new NamedCommand();
        c.setName(name);
        c.setCommand(name);
        t.getCommands().add(c);
        CommandAssignment a = new CommandAssignment(c.getId(), event);
        a.setRequired(required);
        list.add(a);
        return c;
    }

    /**
     * Waits for completion of a coordinator operation within the test deadline.
     *
     * @param future asynchronous operation to observe
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    static void await(CompletableFuture<?> future) throws Exception {
        future.get(5, TimeUnit.SECONDS);
    }

    /**
     * A primary SSH loss closes prepared X11 resources before publishing Not connected.
     * @throws Exception if a connection fixture does not complete within its deadline
     */
    @Test
    void deadPrimaryClosesThePreparedForwardingResources() throws Exception {
        for (boolean duringPreparation : List.of(true, false)) {
            var target = new SshConfig();
            target.setX11Forwarding(X11ForwardingMode.UNTRUSTED);
            assign(target, target.getAssignments(), CommandEvent.AFTER_SSH_CONNECTED, "setup", true);
            var transport = new Fake() {
                /** {@inheritDoc} */
                @Override public void prepareX11(SshConfig settings, Credentials credentials, X11Keyboard keyboard) {
                    calls.add("prepare-x11");
                    if (duringPreparation) connected = false;
                }

                /** {@inheritDoc} */
                @Override public CommandResult execute(NamedCommand command, AtomicBoolean cancel, long deadline) {
                    connected = false;
                    calls.add(command.getName());
                    return CommandResult.unconfirmed("Ssh connection lost");
                }
            };
            try (var coordinator = new TargetCoordinator(target, (settings, credentials) -> transport, status -> { })) {
                if (duringPreparation) assertThrows(ExecutionException.class, () -> await(coordinator.connect(Credentials.EMPTY)));
                else await(coordinator.connect(Credentials.EMPTY));
                assertFalse(coordinator.connected());
                assertEquals(TargetCoordinator.State.NOT_CONNECTED, coordinator.state());
                assertEquals(duringPreparation ? List.of("prepare-x11", "close")
                        : List.of("prepare-x11", "setup", "close"), transport.calls);
            }
        }
    }

    /**
     * Cancelling during allocation releases a listener that finishes opening after cancellation.
     *
     * @throws Exception if the test cannot observe the forwarding lifecycle
     */
    @Test
    void cancellationReleasesAForwardAllocatedLate() throws Exception {
        var target = new SshConfig();
        var opening = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var closed = new CountDownLatch(1);
        var transport = new Fake() {
            /** Opens the listener only after the test has cancelled the attempt. */
            @Override
            public DesktopForward openDesktopForward(String host, int port) throws Exception {
                opening.countDown();
                if (!finish.await(5, TimeUnit.SECONDS)) throw new TimeoutException();
                return new DesktopForward() {
                    @Override
                    public InetSocketAddress address() {
                        return new InetSocketAddress("127.0.0.1", 54321);
                    }

                    @Override
                    public void close() {
                        closed.countDown();
                    }
                };
            }
        };
        try (var coordinator = new TargetCoordinator(target, (settings, credentials) -> transport, s -> {})) {
            await(coordinator.connect(Credentials.EMPTY));
            var endpoint = new DesktopEndpoint("rdp", "Desktop", DesktopProtocol.RDP,
                    "windows", 3389, target.getId(), "windows", null, null);
            var future = coordinator.openDesktopForward(endpoint);
            try {
                assertTrue(opening.await(3, TimeUnit.SECONDS));
                assertTrue(future.cancel(false));
            } finally {
                finish.countDown();
            }
            assertTrue(closed.await(3, TimeUnit.SECONDS));
            assertTrue(coordinator.connected());
        }
    }

    /**
     * Retry retains successful forwarding and skips completed setup commands.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void preservesWorkingForwardingAndDoesNotRepeatSuccessfulPreparation() throws Exception {
        SshConfig t = new SshConfig();
        PortMapping a = new PortMapping(), b = new PortMapping();
        b.setLocalPort(8081);
        t.getPortMappings().addAll(List.of(a, b));
        assign(t, b.getAssignments(), BEFORE_FORWARDING_START, "prepare", true);
        Fake f = new Fake();
        f.failPorts.add(8081);
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            assertEquals(TargetCoordinator.State.PARTLY_CONNECTED, c.state());
            await(c.retry());
            assertEquals(TargetCoordinator.State.CONNECTED, c.state());
            assertEquals(1, Collections.frequency(f.calls, "forward:8080"));
            assertEquals(2, Collections.frequency(f.calls, "forward:8081"));
            assertEquals(1, Collections.frequency(f.calls, "prepare"));
        }
    }

    /**
     * A required session failure blocks mappings until retry resumes setup.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void requiredSessionFailureBlocksMappingsAndRetryResumes() throws Exception {
        SshConfig t = new SshConfig();
        t.getPortMappings().add(new PortMapping());
        assign(t, t.getAssignments(), AFTER_SSH_CONNECTED, "session", true);
        Fake f = new Fake();
        f.failCommands.add("session");
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            assertEquals(TargetCoordinator.State.PARTLY_CONNECTED, c.state());
            assertFalse(f.calls.contains("forward:8080"));
            f.failCommands.clear();
            await(c.retry());
            assertEquals(TargetCoordinator.State.CONNECTED, c.state());
        }
    }

    /**
     * A required post-forwarding failure retains the tunnel and retries incomplete commands.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void requiredAfterCommandFailureRetainsTunnelAndRetryOnlyRunsIncompleteCommands()
            throws Exception {
        SshConfig t = new SshConfig();
        PortMapping m = new PortMapping();
        t.getPortMappings().add(m);
        assign(t, m.getAssignments(), AFTER_FORWARDING_START, "after", true);
        assign(t, m.getAssignments(), AFTER_FORWARDING_START, "blocked", true);
        Fake f = new Fake();
        f.failCommands.add("after");
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            assertEquals(TargetCoordinator.State.PARTLY_CONNECTED, c.state());
            assertFalse(f.calls.contains("blocked"));
            f.failCommands.clear();
            await(c.retry());
            assertEquals(1, Collections.frequency(f.calls, "forward:8080"));
            assertEquals(1, Collections.frequency(f.calls, "blocked"));
            assertEquals(TargetCoordinator.State.CONNECTED, c.state());
        }
    }

    /**
     * Best-effort failures warn without changing connectivity or repeating successful work.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void bestEffortFailureWarnsWithoutChangingConnectionAndDoesNotRepeatOnRetry() throws Exception {
        SshConfig t = new SshConfig();
        assign(t, t.getAssignments(), AFTER_SSH_CONNECTED, "optional", false);
        Fake f = new Fake();
        f.failCommands.add("optional");
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            assertEquals(TargetCoordinator.State.CONNECTED, c.state());
            await(c.retry());
            assertEquals(1, Collections.frequency(f.calls, "optional"));
        }
    }

    /**
     * Cleanup includes attempted mappings and failure cannot veto disconnect.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void cleanupRunsForAttemptedMappingsEvenIfPreparationFailedAndNeverVetoesClose()
            throws Exception {
        SshConfig t = new SshConfig();
        PortMapping m = new PortMapping();
        t.getPortMappings().add(m);
        assign(t, m.getAssignments(), BEFORE_FORWARDING_START, "prepare", true);
        assign(t, m.getAssignments(), BEFORE_FORWARDING_STOP, "cleanup1", true);
        assign(t, m.getAssignments(), AFTER_FORWARDING_STOP, "cleanup2", true);
        assign(t, t.getAssignments(), BEFORE_SSH_DISCONNECTED, "session-cleanup", true);
        Fake f = new Fake();
        f.failCommands.addAll(List.of("prepare", "cleanup1"));
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            await(c.disconnect(2));
            assertEquals(
                    List.of("prepare", "cleanup1", "cleanup2", "session-cleanup", "close"),
                    f.calls);
            assertFalse(c.connected());
        }
    }

    /**
     * Mappings never attempted during setup receive no cleanup commands.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void neverAttemptedMappingsDoNotGetCleanup() throws Exception {
        SshConfig t = new SshConfig();
        PortMapping m = new PortMapping();
        t.getPortMappings().add(m);
        assign(t, t.getAssignments(), AFTER_SSH_CONNECTED, "fail", true);
        assign(t, m.getAssignments(), AFTER_FORWARDING_STOP, "must-not-run", true);
        Fake f = new Fake();
        f.failCommands.add("fail");
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            await(c.disconnect(2));
            assertFalse(f.calls.contains("must-not-run"));
        }
    }

    /**
     * Manual command execution uses the session snapshot and leaves setup status intact.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void manualRunDoesNotRepairSetupAndUsesSessionSnapshot() throws Exception {
        SshConfig t = new SshConfig();
        NamedCommand command = assign(t, t.getAssignments(), AFTER_SSH_CONNECTED, "required", true);
        Fake f = new Fake();
        f.failCommands.add("required");
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            f.failCommands.clear();
            command.setName("edited");
            await(c.run(command.getId()));
            assertEquals(TargetCoordinator.State.PARTLY_CONNECTED, c.state());
            assertFalse(f.calls.contains("edited"));
            await(c.retry());
            assertEquals(TargetCoordinator.State.CONNECTED, c.state());
        }
    }

    /**
     * Cancellation releases exclusivity without automatically rerunning the command.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void cancellationReleasesBusyStateAndDoesNotAutomaticallyRepeatCommand() throws Exception {
        SshConfig t = new SshConfig();
        NamedCommand command = new NamedCommand();
        command.setCommand("blocking");
        command.setName("blocking");
        t.getCommands().add(command);
        Fake f = new Fake();
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            f.block = true;
            var running = c.run(command.getId());
            while (!f.calls.contains("blocking")) Thread.sleep(5);
            assertThrows(Exception.class, () -> await(c.run(command.getId())));
            c.cancelCommand();
            await(running);
            assertFalse(c.busy());
            assertEquals(1, Collections.frequency(f.calls, "blocking"));
            assertEquals(TargetCoordinator.State.CONNECTED, c.state());
        }
    }

    /**
     * An overall timeout bounds disconnect cleanup.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void cleanupHasOverallDeadline() throws Exception {
        SshConfig t = new SshConfig();
        assign(t, t.getAssignments(), BEFORE_SSH_DISCONNECTED, "cleanup", true);
        Fake f = new Fake();
        try (TargetCoordinator c = new TargetCoordinator(t, (s, creds) -> f, x -> {})) {
            await(c.connect(Credentials.EMPTY));
            f.block = true;
            long start = System.nanoTime();
            await(c.disconnect(1));
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3));
            assertFalse(c.connected());
        }
    }

    /**
     * Disconnect rejects new commands and transfers while cleanup is active.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void disconnectRejectsNewCommandsAndTransfersWhileCleanupIsRunning() throws Exception {
        SshConfig t = new SshConfig();
        NamedCommand command =
                assign(t, t.getAssignments(), BEFORE_SSH_DISCONNECTED, "blocking-cleanup", true);
        Fake f = new Fake();
        try (TargetCoordinator c =
                new TargetCoordinator(t, (settings, creds) -> f, snapshot -> {})) {
            await(c.connect(Credentials.EMPTY));
            f.block = true;
            var disconnect = c.disconnect(1);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (!f.calls.contains("blocking-cleanup") && System.nanoTime() < end)
                Thread.sleep(5);
            assertTrue(f.calls.contains("blocking-cleanup"));
            assertThrows(Exception.class, () -> await(c.run(command.getId())));
            assertThrows(
                    Exception.class,
                    () ->
                            await(
                                    c.transfer(
                                            true,
                                            Path.of("unused"),
                                            "unused",
                                            p -> {},
                                            () -> true)));
            await(disconnect);
        }
    }

    /**
     * Session loss publishes a disconnected state without automatic reconnection.
     *
     * @throws Exception if a simulated transport operation fails or its completion cannot be observed
     */
    @Test
    void lostSessionBecomesNotConnectedWithoutAutomaticReconnect() throws Exception {
        SshConfig t = new SshConfig();
        var caller = Thread.currentThread();
        var cleanupOn = new CompletableFuture<Thread>();
        var cleanupAllowed = new CountDownLatch(1);
        var disconnected = new CompletableFuture<TargetCoordinator.Snapshot>();
        var f = new Fake() {
            /** Records the cleanup thread and waits for the caller to allow cleanup. */
            @Override
            public void close() {
                cleanupOn.complete(Thread.currentThread());
                try {
                    cleanupAllowed.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                super.close();
            }
        };
        var replacement = new Fake();
        AtomicInteger opens = new AtomicInteger();
        try (TargetCoordinator c =
                new TargetCoordinator(
                        t,
                        (s, creds) -> opens.getAndIncrement() == 0 ? f : replacement,
                        status -> {
                            if (status.state() == TargetCoordinator.State.NOT_CONNECTED
                                    && status.message().contains("SSH connection lost"))
                                disconnected.complete(status);
                        })) {
            await(c.connect(Credentials.EMPTY));
            f.connected = false;
            c.pollConnection();
            try {
                assertNotSame(caller, cleanupOn.get(5, TimeUnit.SECONDS));
                assertFalse(disconnected.isDone());
                assertThrows(ExecutionException.class, () -> await(c.connect(Credentials.EMPTY)));
            } finally {
                cleanupAllowed.countDown();
            }
            await(disconnected);
            assertEquals(1, opens.get());
            assertThrows(Exception.class, () -> await(c.run("anything")));
            await(c.connect(Credentials.EMPTY));
            c.pollConnection();
            assertTrue(c.connected());
            assertEquals(List.of("close"), f.calls);
            assertTrue(replacement.calls.isEmpty());
        }
    }
}
