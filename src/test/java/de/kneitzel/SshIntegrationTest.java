package de.kneitzel;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.model.*;
import de.kneitzel.runtime.*;
import de.kneitzel.security.*;

import org.apache.sshd.common.channel.Channel;
import org.apache.sshd.common.channel.RequestHandler;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.channel.ChannelSessionFactory;
import org.apache.sshd.server.forward.AcceptAllForwardingFilter;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.server.session.ServerSession;
import org.apache.sshd.server.shell.ProcessShellFactory;
import org.apache.sshd.sftp.server.Handle;
import org.apache.sshd.sftp.server.SftpEventListener;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Exercises SSH and SFTP against an ephemeral local server. */
class SshIntegrationTest {

    /** Creates the SshIntegrationTest fixture. */
    SshIntegrationTest() {}

    /** Temporary directory for known hosts, keys and transferred files. */
    @TempDir Path temp;
    /** Ephemeral SSH server controlled by this test. */
    private SshServer server;
    /** Client target configured to use the test endpoint. */
    private SshConfig target;
    /** Remote filesystem root exposed by the SFTP fixture. */
    private Path remote;

    /**
     * Starts an isolated local SSH server with test authentication.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @BeforeEach
    void server() throws Exception {
        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        SimpleGeneratorHostKeyProvider keys =
                new SimpleGeneratorHostKeyProvider(temp.resolve("hostkey"));
        keys.setAlgorithm("RSA");
        keys.setKeySize(2048);
        server.setKeyPairProvider(keys);
        server.setPasswordAuthenticator(
                (user, password, session) ->
                        user.equals("fixture") && password.equals("fixture-password"));
        server.setPublickeyAuthenticator((user, key, session) -> user.equals("fixture"));
        server.setForwardingFilter(AcceptAllForwardingFilter.INSTANCE);
        remote = Files.createDirectory(temp.resolve("remote"));
        server.setFileSystemFactory(new VirtualFileSystemFactory(remote));
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory.Builder().build()));
        server.setCommandFactory(
                (channel, text) ->
                        new ProcessShellFactory(
                                        text,
                                        System.getProperty("os.name").startsWith("Windows")
                                                ? List.of("cmd.exe", "/c", text)
                                                : List.of("/bin/sh", "-c", text))
                                .createShell(channel));
        server.start();
        target = new SshConfig();
        target.setHostname("127.0.0.1");
        target.setPort(server.getPort());
        target.setUsername("fixture");
    }

    /**
     * Stops the embedded server and releases its resources.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @AfterEach
    void close() throws Exception {
        server.stop(true);
    }

    /**
     * Authenticates a test session with the supplied host trust policy.
     *
     * @param trust callback deciding whether to accept a new host key
     * @return transport connected to the embedded SSH server
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    private SshTransport open(VerifiedHostKeys.Trust trust) throws Exception {
        return JschTransport.factory(temp.resolve("known_hosts"), trust)
                .open(target, new Credentials("fixture-password", ""));
    }

    /**
     * Closing one interactive channel leaves the other channel and the shared SSH transport usable.
     *
     * @throws Exception if a channel cannot be opened or used
     */
    @Test
    @Timeout(15)
    void interactiveShellsHaveIndependentLifetimes() throws Exception {
        // cmd prints its prompt on the same line as the first reply.
        List<String> command =
                System.getProperty("os.name").startsWith("Windows")
                        ? List.of("cmd.exe", "/D", "/Q", "/K", "prompt $S")
                        : List.of("/bin/sh");
        server.setShellFactory(channel -> new ProcessShellFactory(command.getFirst(), command)
                .createShell(channel));
        try (var transport = open((host, fingerprint) -> true);
                var second = transport.openShell(100, 30)) {
            try (var first = transport.openShell(80, 24)) {
                assertTrue(first.connected());
                assertTrue(second.connected());
                assertShellReply(first, "shell-one");
            }
            assertTrue(transport.connected());
            assertTrue(second.connected());
            second.resize(112, 42);
            assertShellReply(second, "shell-two");
        }
    }

    /**
     * Proves an installed WeirdX helper is ready on Connect and normal terminal channels request X11.
     * @throws Exception if the loopback SSH transport or actual local helper fails
     */
    @Test
    @Timeout(25)
    @EnabledIfSystemProperty(named = "weirdx.fixture.launcher", matches = ".+")
    void normalTerminalNegotiatesForwardingOnTheConnectionOwnedBackend() throws Exception {
        List<String> shellCommand = File.separatorChar == '/' ? List.of("/bin/sh")
                : List.of("cmd.exe", "/D", "/Q", "/K", "prompt $S");
        server.setShellFactory(channel -> new ProcessShellFactory(shellCommand.getFirst(), shellCommand).createShell(channel));
        var authorizations = new CopyOnWriteArrayList<String>();
        server.setChannelFactories(List.of(new ChannelSessionFactory() {
            /** {@inheritDoc} */
            @Override public Channel createChannel(Session session) {
                return new ChannelSession(List.of()) {
                    /** {@inheritDoc} */
                    @Override protected RequestHandler.Result handleX11ForwardingParsed(String request,
                            ServerSession client, boolean singleConnection, String protocol, String cookie, int screen) {
                        if (singleConnection || !"MIT-MAGIC-COOKIE-1".equals(protocol) || screen != 0)
                            return RequestHandler.Result.ReplyFailure;
                        authorizations.add(cookie);
                        getEnvironment().getEnv().put("DISPLAY", "localhost:10.0");
                        return RequestHandler.Result.ReplySuccess;
                    }
                };
            }
        }));
        String property = "sshautoconnect.weirdx.launcher";
        String previous = System.getProperty(property);
        System.setProperty(property, System.getProperty("weirdx.fixture.launcher"));
        try (var transport = open((host, fingerprint) -> true)) {
            var credentials = new Credentials("fixture-password", "");
            target.setX11Forwarding(X11ForwardingMode.UNTRUSTED);
            transport.prepareX11(target, credentials, X11Keyboard.LEGACY);
            assertEquals("WeirdX · untrusted forwarding ready", transport.x11Status());
            try (var first = transport.openShell(80, 24); var second = transport.openShell(100, 30)) {
                assertEquals(2, authorizations.size());
                assertEquals(32, authorizations.getFirst().length());
                assertEquals(authorizations.getFirst(), authorizations.getLast());
                assertShellReply(first, "first-weirdx");
                first.close();
                assertShellReply(second, "second-weirdx");
            }
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    /**
     * Sends a command and waits for its reply on the terminal channel.
     *
     * @param shell shell on which to send the test command
     * @param expected unique reply text
     * @throws IOException if terminal I/O fails
     */
    private static void assertShellReply(SshShell shell, String expected) throws IOException {
        shell.input().write(
                ("echo " + expected + System.lineSeparator()).getBytes(StandardCharsets.UTF_8));
        shell.input().flush();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(shell.output(), StandardCharsets.UTF_8));
        String line;
        do {
            line = reader.readLine();
            assertNotNull(line, "Shell closed before sending its reply");
        } while (!line.strip().equals(expected));
    }

    /**
     * An approved fingerprint is persisted and reused while remote commands succeed.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void verifiesTrustPersistsKnownHostRunsCommandsAndReusesTrust() throws Exception {
        AtomicInteger prompts = new AtomicInteger();
        try (var t =
                open(
                        (host, fp) -> {
                            assertTrue(fp.startsWith("SHA256:"));
                            prompts.incrementAndGet();
                            return true;
                        })) {
            assertTrue(t.connected());
            NamedCommand command = new NamedCommand();
            command.setCommand(
                    System.getProperty("os.name").startsWith("Windows")
                            ? "echo fixture-output"
                            : "printf fixture-output");
            CommandResult result = t.execute(command, new AtomicBoolean(), Long.MAX_VALUE);
            assertTrue(result.succeeded(), result.toString());
            assertEquals("fixture-output", result.output().strip());
        }
        try (var t =
                open(
                        (host, fp) -> {
                            fail("Known key must not prompt");
                            return false;
                        })) {
            assertTrue(t.connected());
        }
        assertEquals(1, prompts.get());
        assertTrue(Files.size(temp.resolve("known_hosts")) > 0);
    }

    /** Rejecting an unknown host leaves the known-hosts file absent. */
    @Test
    void rejectedUnknownHostDoesNotCreateTrustFile() {
        assertThrows(Exception.class, () -> open((host, fp) -> false));
        assertFalse(Files.exists(temp.resolve("known_hosts")));
    }

    /**
     * A changed host key is refused without offering first-use acceptance.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void changedHostKeyIsBlockedWithoutAcceptancePrompt() throws Exception {
        try (var t = open((host, fp) -> true)) {
            assertTrue(t.connected());
        }
        int oldPort = server.getPort();
        server.stop(true);
        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(oldPort);
        server.setPasswordAuthenticator((u, p, session) -> true);
        SimpleGeneratorHostKeyProvider replacement =
                new SimpleGeneratorHostKeyProvider(temp.resolve("different-key"));
        replacement.setAlgorithm("RSA");
        replacement.setKeySize(2048);
        server.setKeyPairProvider(replacement);
        server.start();
        target.setPort(server.getPort());
        assertThrows(
                Exception.class,
                () ->
                        open(
                                (host, fp) -> {
                                    fail("Changed key cannot be accepted");
                                    return true;
                                }));
    }

    /**
     * Loopback forwarding carries real traffic and releases its listening port on close.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void forwardsRealSocketTrafficAndReleasesPort() throws Exception {
        try (var echo = new ServerSocket(0);
                var t = open((host, fp) -> true)) {
            var response =
                    CompletableFuture.runAsync(
                            () -> {
                                try (var client = echo.accept()) {
                                    client.getOutputStream()
                                            .write(client.getInputStream().readNBytes(4));
                                } catch (IOException e) {
                                    throw new CompletionException(e);
                                }
                            });
            PortMapping mapping = new PortMapping();
            try (var port = new ServerSocket(0)) {
                mapping.setLocalPort(port.getLocalPort());
            }
            mapping.setRemotePort(echo.getLocalPort());
            t.forward(mapping);
            try (var client = new Socket("127.0.0.1", mapping.getLocalPort())) {
                client.setSoTimeout(3000);
                client.getOutputStream().write(new byte[] {1, 2, 3, 4});
                assertArrayEquals(new byte[] {1, 2, 3, 4}, client.getInputStream().readNBytes(4));
            }
            response.get(3, TimeUnit.SECONDS);
            t.stopForward(mapping);
            awaitForwardRelease(new InetSocketAddress("127.0.0.1", mapping.getLocalPort()));
        }
    }

    /**
     * Desktop leases allocate independent listeners, leave the configured mapping intact,
     * and release any remaining listener when the SSH connection drops.
     *
     * @throws Exception if a listener or SSH session cannot be opened
     */
    @Test
    @Timeout(15)
    void desktopForwardsAreIndependentOfConfiguredMappingsAndCloseOnSshLoss() throws Exception {
        try (var firstService = new ServerSocket(0); var secondService = new ServerSocket(0)) {
            PortMapping mapping = new PortMapping();
            try (var unused = new ServerSocket(0)) {
                mapping.setLocalPort(unused.getLocalPort());
            }
            mapping.setRemotePort(firstService.getLocalPort());
            target.getPortMappings().add(mapping);
            var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, fingerprint) -> true);
            try (var coordinator = new TargetCoordinator(target, factory, snapshot -> {})) {
                CoordinatorTest.await(coordinator.connect(new Credentials("fixture-password", "")));
                assertEquals(TargetCoordinator.State.CONNECTED, coordinator.state());
                var first = new DesktopEndpoint("vnc", "VNC", DesktopProtocol.VNC, "127.0.0.1",
                        firstService.getLocalPort(), target.getId(), null, null, null);
                var second = new DesktopEndpoint("rdp", "RDP", DesktopProtocol.RDP, "127.0.0.1",
                        secondService.getLocalPort(), target.getId(), "windows.test", null, null);
                var firstLease = coordinator.openDesktopForward(first).get(5, TimeUnit.SECONDS);
                try (firstLease; var secondLease = coordinator.openDesktopForward(second).get(5, TimeUnit.SECONDS)) {
                    assertTrue(firstLease.address().getAddress().isLoopbackAddress());
                    assertTrue(secondLease.address().getAddress().isLoopbackAddress());
                    assertNotEquals(firstLease.address(), secondLease.address());
                    assertForwardReply(firstService, firstLease.address(), 1);
                    assertForwardReply(secondService, secondLease.address(), 2);
                    firstLease.close();
                    assertForwardReply(secondService, secondLease.address(), 3);
                    assertForwardReply(firstService,
                            new InetSocketAddress("127.0.0.1", mapping.getLocalPort()), 4);
                    // A release probe can race with the closed lease and reach the shared destination.
                    awaitForwardRelease(firstLease.address());
                    server.stop(true);
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (coordinator.connected() && System.nanoTime() < deadline) Thread.sleep(25);
                    assertFalse(coordinator.connected());
                    awaitForwardRelease(secondLease.address());
                }
            }
        }
    }

    /**
     * Waits for the loopback acceptor to stop after the request to close its forwarding.
     *
     * @param address address of the released listener
     * @throws IOException if a socket operation fails for another reason
     * @throws InterruptedException if the test is interrupted while waiting
     */
    private static void awaitForwardRelease(InetSocketAddress address)
            throws IOException, InterruptedException {
        awaitForwardRelease(address, timeoutMillis -> {
            try (var client = new Socket()) {
                client.connect(address, timeoutMillis);
            }
        });
    }

    /**
     * Attempts one connection to the local forwarding listener.
     */
    @FunctionalInterface
    private interface ForwardProbe {
        /**
         * Attempts the connection within the remaining time.
         * @param timeoutMillis connection timeout in milliseconds
         * @throws IOException if the connection or socket cleanup fails
         */
        void connect(int timeoutMillis) throws IOException;
    }

    /**
     * Waits for the local port to refuse a connection.
     * @param address address of the released listener
     * @param probe connection attempt for the listener
     * @throws IOException if a socket operation fails unexpectedly
     * @throws InterruptedException if the test is interrupted while waiting
     */
    private static void awaitForwardRelease(InetSocketAddress address, ForwardProbe probe)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        SocketException lastReset = null;
        for (long remaining; (remaining = deadline - System.nanoTime()) > 0; ) {
            try {
                probe.connect((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
            } catch (ConnectException refused) {
                return;
            } catch (SocketException failure) {
                String message = failure.getMessage();
                if (!"Connection reset".equals(message)
                        && !"Connection reset by peer".equals(message)
                        && !"Connection reset by peer (connect failed)".equals(message)) throw failure;
                // A reset can race with listener shutdown. Only refusal verifies release.
                lastReset = failure;
            }
            Thread.sleep(25);
        }
        fail("Loopback forwarding listener did not refuse a connection at " + address, lastReset);
    }

    /**
     * Verifies that a reset during teardown is followed by another probe for explicit refusal.
     * @throws Exception if the release check fails
     */
    @Test
    void forwardingReleaseRetriesResetBeforeVerifyingRefusal() throws Exception {
        var attempts = new AtomicInteger();
        awaitForwardRelease(new InetSocketAddress("127.0.0.1", 1), timeoutMillis -> {
            if (attempts.incrementAndGet() == 1) {
                throw new SocketException("Connection reset by peer (connect failed)");
            }
            throw new ConnectException("Connection refused");
        });
        assertEquals(2, attempts.get());
    }

    /** Verifies that resets alone fail the release check and retain the last socket error. */
    @Test
    void forwardingReleaseRequiresRefusalWhenEveryProbeResets() {
        var reset = new SocketException("Connection reset by peer (connect failed)");
        var failure = assertThrows(AssertionError.class,
                () -> awaitForwardRelease(new InetSocketAddress("127.0.0.1", 1), timeoutMillis -> {
                    throw reset;
                }));
        assertSame(reset, failure.getCause());
    }

    /**
     * Opens a bounded test connection to a loopback listener.
     *
     * @param address address of a desktop forward or configured mapping
     * @return open client socket
     * @throws IOException if the listener is unreachable
     */
    private static Socket connectTo(InetSocketAddress address) throws IOException {
        Socket client = new Socket();
        try {
            client.connect(address, 2000);
            client.setSoTimeout(2000);
            return client;
        } catch (IOException e) {
            client.close();
            throw e;
        }
    }

    /**
     * Exchanges a byte through a forwarding listener and confirms the destination in both directions.
     *
     * @param service expected destination listening socket
     * @param listener local forwarding address
     * @param expected reply byte to observe
     * @throws Exception if a forward does not reach that service
     */
    private static void assertForwardReply(ServerSocket service, InetSocketAddress listener, int expected)
            throws Exception {
        service.setSoTimeout(2000);
        var response = CompletableFuture.runAsync(() -> {
            try (var remote = service.accept()) {
                remote.setSoTimeout(2000);
                int request = remote.getInputStream().read();
                assertEquals(expected, request);
                remote.getOutputStream().write(request);
                // Keep the destination open until the caller has read the echo and closed its socket.
                assertEquals(-1, remote.getInputStream().read());
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
        try (var client = connectTo(listener)) {
            client.getOutputStream().write(expected);
            assertEquals(expected, client.getInputStream().read());
        }
        response.get(2, TimeUnit.SECONDS);
    }

    /**
     * SFTP round trips cover overwrites and zero-length files.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void sftpUploadDownloadOverwriteAndEmptyFiles() throws Exception {
        try (var t = open((host, fp) -> true)) {
            Path local = temp.resolve("upload.txt");
            Files.writeString(local, "fixture-content");
            t.transfer(
                    true,
                    local,
                    "/uploaded.txt",
                    new AtomicBoolean(),
                    value -> assertTrue(Double.isFinite(value)),
                    () -> true);
            assertEquals("fixture-content", Files.readString(remote.resolve("uploaded.txt")));
            Files.writeString(local, "replacement");
            assertThrows(
                    Exception.class,
                    () ->
                            t.transfer(
                                    true,
                                    local,
                                    "/uploaded.txt",
                                    new AtomicBoolean(),
                                    p -> {},
                                    () -> false));
            assertEquals("fixture-content", Files.readString(remote.resolve("uploaded.txt")));
            Path download = temp.resolve("download.txt");
            t.transfer(false, download, "/uploaded.txt", new AtomicBoolean(), p -> {}, () -> true);
            assertEquals("fixture-content", Files.readString(download));
            Files.writeString(local, "");
            t.transfer(
                    true,
                    local,
                    "/empty",
                    new AtomicBoolean(),
                    p -> assertTrue(Double.isFinite(p)),
                    () -> true);
            assertEquals(0, Files.size(remote.resolve("empty")));
        }
    }

    /**
     * Cancels a listing blocked at the server without closing the shared SSH transport.
     * @throws Exception if the test channel cannot start, cancel, or list independently
     */
    @Test
    @Timeout(18)
    void cancellingStalledSftpListingClosesOnlyItsChannel() throws Exception {
        Files.createDirectory(remote.resolve("blocked"));
        var opening = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var factory = (SftpSubsystemFactory) server.getSubsystemFactories().getFirst();
        factory.addSftpEventListener(new SftpEventListener() {
            @Override
            public void opening(ServerSession session, String handle, Handle local) throws IOException {
                if (!local.getFile().endsWith("blocked")) return;
                opening.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("Listing test timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Listing interrupted", e);
                }
            }
        });
        try (var transport = open((host, fingerprint) -> true);
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var cancel = new AtomicBoolean();
            var blocked = executor.submit(() -> transport.listFiles("/blocked", cancel));
            try {
                assertTrue(opening.await(5, TimeUnit.SECONDS));
                cancel.set(true);
                transport.cancelListing(cancel);
                assertThrows(ExecutionException.class, () -> blocked.get(3, TimeUnit.SECONDS));
                assertTrue(transport.connected());
            } finally {
                release.countDown();
            }
            assertEquals("/", transport.listFiles("/", new AtomicBoolean()).path());
        }
    }

    /**
     * Exercises directory jobs and direct SFTP relay without holding a parent worker.
     * @throws Exception on fixture or transfer failure
     */
    @Test @Timeout(25)
    void recursiveOperations() throws Exception {
        var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, key) -> true);
        var queue = new FileQueue(2);
        var root = Files.createDirectories(temp.resolve("tree/nested"));
        Files.writeString(root.resolve("one"), "first");
        if (!System.getProperty("os.name").startsWith("Windows"))
            Files.createDirectory(root.resolve("empty?"));
        Files.writeString(root.resolve("two"), "second");
        Files.createDirectory(remote.resolve("archive"));
        FileOperations.Conflict skip = (a, b, c, d, token) -> FileOperations.Decision.SKIP;
        try (var coordinator = new TargetCoordinator(target, factory, snapshot -> {})) {
            coordinator.connect(new Credentials("fixture-password", "")).get(5, TimeUnit.SECONDS);
            var source = new FileLocation(null, temp.resolve("tree").toString());
            var uploaded = new FileLocation(coordinator, "/tree");
            var archive = new FileLocation(coordinator, "/archive");
            FileOperations.start(queue, FileOperations.Action.COPY, List.of(source), uploaded.parent(), skip)
                    .getCompletion().get(6, TimeUnit.SECONDS);
            assertEquals("first", Files.readString(remote.resolve("tree/nested/one")));
            if (!System.getProperty("os.name").startsWith("Windows"))
                assertTrue(Files.isDirectory(remote.resolve("tree/nested/empty?")));
            var export = new FileExport(queue, List.of(uploaded));
            var stagedTree = export.files().get(6, TimeUnit.SECONDS).getFirst().toPath();
            assertEquals("first", Files.readString(stagedTree.resolve("nested/one")));
            assertEquals("second", Files.readString(stagedTree.resolve("nested/two")));
            export.dispose().get(3, TimeUnit.SECONDS);
            assertFalse(Files.exists(stagedTree.getParent()));
            assertTrue(Files.exists(remote.resolve("tree/nested/one")));
            var incomplete = new FileExport(queue, List.of(uploaded, uploaded.parent().child("missing")));
            assertThrows(CompletionException.class, () -> incomplete.files().join());
            incomplete.dispose().get(3, TimeUnit.SECONDS);
            try (var alias = new TargetCoordinator(target, factory, snapshot -> {})) {
                alias.connect(new Credentials("fixture-password", "")).get(5, TimeUnit.SECONDS);
                var unsafe = FileOperations.start(queue, FileOperations.Action.MOVE, List.of(uploaded),
                        new FileLocation(alias, "/tree/nested"), skip);
                assertThrows(CompletionException.class, () -> unsafe.getCompletion().join());
            }
            FileOperations.start(queue, FileOperations.Action.MOVE, List.of(uploaded), archive, skip)
                    .getCompletion().get(6, TimeUnit.SECONDS);
            assertFalse(Files.exists(remote.resolve("tree")));
            Files.delete(root.resolve("two"));
            FileOperations.start(queue, FileOperations.Action.MOVE, List.of(archive.child("tree")),
                    source.parent(), skip).getCompletion().get(6, TimeUnit.SECONDS);
            assertTrue(Files.exists(remote.resolve("archive/tree/nested/one")));
            assertFalse(Files.exists(remote.resolve("archive/tree/nested/two")));
            assertEquals("second", Files.readString(root.resolve("two")));
            FileOperations.start(queue, FileOperations.Action.DELETE, List.of(archive), null, skip)
                    .getCompletion().get(6, TimeUnit.SECONDS);
            assertFalse(Files.exists(remote.resolve("archive")));
        }
    }

    /**
     * Lists and transfers literal nested paths and resolves late destination conflicts.
     * @throws Exception if the test server or transfer cannot complete
     */
    @Test
    @Timeout(25)
    void sftpBatchesTransferLiteralPathsAndHandleLateConflicts() throws Exception {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        String directory = windows ? "nested ü" : "nested ü?";
        String filename = windows ? "étude one.txt" : "étude one*?.txt";
        String remoteDirectory = "/" + directory + "/sub folder";
        Path folder = Files.createDirectories(remote.resolve(directory).resolve("sub folder"));
        Path local = Files.writeString(temp.resolve("first"), "first contents");
        Path other = Files.writeString(temp.resolve("second"), "second contents");
        Path download = temp.resolve("download");
        Path downloadOther = temp.resolve("download other");
        List<TransferUpdate> updates = new CopyOnWriteArrayList<>();
        var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, key) -> true);
        try (var coordinator = new TargetCoordinator(target, factory, snapshot -> {})) {
            coordinator.connect(new Credentials("fixture-password", "")).get(5, TimeUnit.SECONDS);
            assertTrue(coordinator.listFiles("/" + directory).completion().get(5, TimeUnit.SECONDS).entries()
                    .stream().anyMatch(entry -> entry.name().equals("sub folder") && entry.directory()));
            String first = RemoteDirectory.child(remoteDirectory, filename);
            String second = RemoteDirectory.child(remoteDirectory, "second.txt");
            var upload = coordinator.transferFiles(List.of(new FileTransfer(true, local, first),
                    new FileTransfer(true, other, second)), updates::add, file -> false);
            upload.getCompletion().get(5, TimeUnit.SECONDS);
            assertEquals(List.of(TransferUpdate.State.COMPLETE, TransferUpdate.State.COMPLETE),
                    outcomes(updates));
            assertEquals("first contents", Files.readString(folder.resolve(filename)));
            assertEquals("second contents", Files.readString(folder.resolve("second.txt")));
            assertTrue(coordinator.listFiles(remoteDirectory).completion().get(5, TimeUnit.SECONDS).entries()
                    .stream().anyMatch(entry -> entry.name().equals(filename) && entry.size() == "first contents".length()));

            Files.writeString(local, "replacement");
            String late = RemoteDirectory.child(remoteDirectory, "late.txt");
            AtomicBoolean appeared = new AtomicBoolean();
            updates.clear();
            coordinator.transferFiles(List.of(new FileTransfer(true, other, late),
                    new FileTransfer(true, local, first)), update -> {
                        updates.add(update);
                        if (update.index() == 0 && update.progress() > 0
                                && appeared.compareAndSet(false, true)) {
                            try {
                                Files.writeString(folder.resolve("late.txt"), "preserve");
                            } catch (IOException e) {
                                throw new UncheckedIOException(e);
                            }
                        }
                    }, file -> file.remote().equals(first)).getCompletion().get(5, TimeUnit.SECONDS);
            assertEquals(List.of(TransferUpdate.State.SKIPPED, TransferUpdate.State.COMPLETE),
                    outcomes(updates));
            assertEquals("preserve", Files.readString(folder.resolve("late.txt")));
            assertEquals("replacement", Files.readString(folder.resolve(filename)));

            updates.clear();
            Files.writeString(download, "previous local copy");
            coordinator.transferFiles(List.of(new FileTransfer(false, download, first),
                    new FileTransfer(false, downloadOther, second)), updates::add, file -> true)
                    .getCompletion().get(5, TimeUnit.SECONDS);
            assertEquals(List.of(TransferUpdate.State.COMPLETE, TransferUpdate.State.COMPLETE),
                    outcomes(updates));
            assertEquals("replacement", Files.readString(download));
            assertEquals("second contents", Files.readString(downloadOther));
            assertNoStages(folder);
        }
    }

    /**
     * Cancels an active upload, its pending items, and later disconnects and reconnects.
     * @throws Exception if the test server or transfer cannot complete
     */
    @Test
    @Timeout(25)
    void cancelledAndDisconnectedSftpBatchesPreserveDestinations() throws Exception {
        Path source = Files.write(temp.resolve("large-upload"), new byte[512 * 1024]);
        Path existing = Files.writeString(remote.resolve("existing"), "original");
        var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, key) -> true);
        var credential = new Credentials("fixture-password", "");
        try (var coordinator = new TargetCoordinator(target, factory, snapshot -> {})) {
            coordinator.connect(credential).get(5, TimeUnit.SECONDS);
            for (boolean disconnect : List.of(false, true)) {
                List<TransferUpdate> updates = new CopyOnWriteArrayList<>();
                var copying = new CompletableFuture<Void>();
                var release = new CountDownLatch(1);
                var batch = coordinator.transferFiles(List.of(new FileTransfer(true, source, "/existing"),
                        new FileTransfer(true, source, "/pending")), update -> {
                            updates.add(update);
                            if (update.state() == TransferUpdate.State.COPYING && update.progress() > 0) {
                                copying.complete(null);
                                try {
                                    if (!release.await(5, TimeUnit.SECONDS))
                                        throw new IllegalStateException("Test did not release SFTP copy");
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        }, file -> true);
                copying.get(5, TimeUnit.SECONDS);
                var otherUpdates = new CopyOnWriteArrayList<TransferUpdate>();
                var other = coordinator.transferFiles(List.of(new FileTransfer(true, source, "/other")),
                        otherUpdates::add, file -> true);
                CompletableFuture<Void> end;
                try {
                    assertTrue(batch.getCompletion().cancel(false));
                    assertFalse(batch.isDone(), "An observer must not be able to finish the batch");
                    if (disconnect) end = coordinator.disconnect(5);
                    else {
                        batch.cancel();
                        end = CompletableFuture.completedFuture(null);
                    }
                } finally {
                    release.countDown();
                }
                batch.getCompletion().get(8, TimeUnit.SECONDS);
                other.getCompletion().get(8, TimeUnit.SECONDS);
                end.get(8, TimeUnit.SECONDS);
                assertEquals(List.of(TransferUpdate.State.CANCELLED, TransferUpdate.State.CANCELLED),
                        outcomes(updates));
                assertEquals(List.of(disconnect ? TransferUpdate.State.CANCELLED
                        : TransferUpdate.State.COMPLETE), outcomes(otherUpdates));
                assertEquals("original", Files.readString(existing));
                assertFalse(Files.exists(remote.resolve("pending")));
                assertNoStages(remote);
            }
            coordinator.connect(credential).get(5, TimeUnit.SECONDS);
            Path received = temp.resolve("after-reconnect");
            coordinator.transfer(false, received, "/existing", progress -> {}, () -> false)
                    .get(5, TimeUnit.SECONDS);
            assertEquals("original", Files.readString(received));
        }
    }

    /**
     * Preserves an existing file on server rejection and reports a lost rename acknowledgement.
     * @throws Exception if the test server or transfer cannot complete
     */
    @Test
    @Timeout(25)
    void sftpDistinguishesFailedReplacementFromUnconfirmedPublication() throws Exception {
        Path source = Files.writeString(temp.resolve("replacement"), "replacement");
        Path existing = Files.writeString(remote.resolve("existing"), "original");
        var reject = new AtomicBoolean(true);
        var subsystem = (SftpSubsystemFactory) server.getSubsystemFactories().getFirst();
        subsystem.addSftpEventListener(new SftpEventListener() {
            @Override
            public void moving(ServerSession session, Path from, Path to, Collection<CopyOption> options)
                    throws IOException {
                if (reject.get()) throw new AccessDeniedException(to.toString());
            }

            @Override
            public void moved(ServerSession session, Path from, Path to, Collection<CopyOption> options,
                              Throwable failure) {
                if (failure == null) session.close(true);
            }
        });
        var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, key) -> true);
        try (var coordinator = new TargetCoordinator(target, factory, snapshot -> {})) {
            coordinator.connect(new Credentials("fixture-password", "")).get(5, TimeUnit.SECONDS);
            List<FileTransfer> files = List.of(new FileTransfer(true, source, "/existing"));
            List<TransferUpdate> updates = new CopyOnWriteArrayList<>();
            coordinator.transferFiles(files, updates::add, file -> true).getCompletion()
                    .get(5, TimeUnit.SECONDS);
            assertEquals(List.of(TransferUpdate.State.FAILED), outcomes(updates));
            assertEquals("original", Files.readString(existing));
            assertNoStages(remote);

            reject.set(false);
            updates.clear();
            coordinator.transferFiles(files, updates::add, file -> true).getCompletion()
                    .get(8, TimeUnit.SECONDS);
            assertEquals(List.of(TransferUpdate.State.UNCONFIRMED), outcomes(updates));
            assertTrue(updates.getLast().detail().contains("Refresh before retrying"));
            assertEquals("replacement", Files.readString(existing));
        }
    }

    /**
     * Extracts terminal outcomes in delivery order.
     *
     * @param updates all progress and result events
     * @return one final state per item
     */
    private static List<TransferUpdate.State> outcomes(List<TransferUpdate> updates) {
        return updates.stream().map(TransferUpdate::state)
                .filter(state -> state != TransferUpdate.State.COPYING).toList();
    }

    /**
     * Checks that an operation cleaned up its remote staging files.
     *
     * @param directory destination directory in the filesystem fixture
     * @throws IOException if the directory cannot be listed
     */
    private static void assertNoStages(Path directory) throws IOException {
        try (var entries = Files.list(directory)) {
            assertTrue(entries.noneMatch(path -> path.getFileName().toString().startsWith(".sshautoconnect-")));
        }
    }

    /**
     * Encrypted private-key authentication succeeds only with the correct passphrase.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void authenticatesEncryptedPrivateKeyAndRejectsWrongPassphrase() throws Exception {
        com.jcraft.jsch.KeyPair pair =
                com.jcraft.jsch.KeyPair.genKeyPair(
                        new com.jcraft.jsch.JSch(), com.jcraft.jsch.KeyPair.RSA, 2048);
        Path key = temp.resolve("client-key");
        try {
            pair.writePrivateKey(
                    key.toString(),
                    "key-passphrase".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            pair.dispose();
        }
        target.setPrivateKeyPath(key.toString());
        var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, fp) -> true);
        assertThrows(
                Exception.class,
                () -> factory.open(target, new Credentials("", "wrong-passphrase")));
        try (var transport = factory.open(target, new Credentials("", "key-passphrase"))) {
            assertTrue(transport.connected());
        }
    }

    /**
     * Cancelling a download preserves the destination and releases its channel.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void cancelledDownloadPreservesDestinationAndReleasesItsChannel() throws Exception {
        Files.write(remote.resolve("large"), new byte[128 * 1024]);
        Path destination = temp.resolve("existing");
        Files.writeString(destination, "original");
        try (var transport = open((host, fp) -> true)) {
            assertThrows(
                    Exception.class,
                    () ->
                            transport.transfer(
                                    false,
                                    destination,
                                    "/large",
                                    new AtomicBoolean(true),
                                    progress -> {},
                                    () -> true));
            assertEquals("original", Files.readString(destination));
            transport.transfer(
                    false,
                    temp.resolve("next"),
                    "/large",
                    new AtomicBoolean(),
                    progress -> {},
                    () -> true);
            assertEquals(128 * 1024, Files.size(temp.resolve("next")));
            try (var files = Files.list(temp)) {
                assertTrue(
                        files.noneMatch(
                                path ->
                                        path.getFileName()
                                                .toString()
                                                .startsWith(".ssh-download-")));
            }
        }
    }

    /**
     * A timeout reports an unconfirmed result and leaves the session usable.
     *
     * @throws Exception if the local SSH server, authentication or channel operation fails
     */
    @Test
    void timedOutCommandHasUnconfirmedOutcomeAndSessionRemainsUsable() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name").startsWith("Windows"));
        try (var t = open((host, fp) -> true)) {
            NamedCommand command = new NamedCommand();
            command.setCommand("sleep 3");
            command.setTimeoutSeconds(1);
            assertEquals(
                    CommandResult.Outcome.UNCONFIRMED,
                    t.execute(command, new AtomicBoolean(), Long.MAX_VALUE).outcome());
            command.setCommand("printf still-connected");
            assertTrue(t.execute(command, new AtomicBoolean(), Long.MAX_VALUE).succeeded());
        }
    }

    /**
     * Checks the production tab and loopback fixture without desktop input.
     * @throws Exception if the connection, export or tab closure fails
     */
    @Test @Timeout(30)
    @Tag("DRAG-02")
    void prepareManagedExport() throws Exception {
        ComponentTest.toolkit();
        var original = Files.writeString(remote.resolve("snapshot.bin"), "local-test");
        var application = new AppLifecycleTest();
        try {
            var view = application.openExport(temp, target, (ignored, credentials) -> open((host, key) -> true));
            assertNotNull(prepareDrag(view));
            AppLifecycleTest.closeExport(view);
            assertEquals("local-test", Files.readString(original));
        } finally {
            application.stop();
        }
    }

    /**
     * Prepares the selected SFTP snapshot for native dragging.
     * @param view active file tab
     * @return screen coordinates of the drag button
     * @throws Exception if the tab cannot prepare the export
     */
    private static javafx.geometry.Point2D prepareDrag(de.kneitzel.ui.FilesView view) throws Exception {
        var button = de.kneitzel.ui.Fx.call(() -> (javafx.scene.control.Button) view.lookup("#exportFiles"));
        for (int i = 0; i < 100; i++) {
            if (de.kneitzel.ui.Fx.call(() -> {
                var list = (javafx.scene.control.ListView<?>) view.lookup("#entries");
                if (list.getItems().size() != 1) return false;
                list.getSelectionModel().select(0);
                button.fire();
                return true;
            })) break;
            Thread.sleep(50);
        }
        for (int i = 0; i < 100 && !de.kneitzel.ui.Fx.call(() ->
                button.getText().startsWith("Drag to other apps")); i++) Thread.sleep(50);
        return de.kneitzel.ui.Fx.call(() -> {
            assertTrue(button.getText().startsWith("Drag to other apps"), button.getText());
            return button.localToScreen(button.getWidth() / 2, button.getHeight() / 2);
        });
    }

    /**
     * Drags a real SFTP export between processes on a reserved display, then closes the Files view.
     * @throws Exception if setup, native drag, readback or shutdown fails
     */
    @Test @Timeout(45)
    @EnabledIfSystemProperty(named = "ssh.disposableDisplay", matches = "true")
    @Tag("DRAG-02")
    void delayedNativeExport() throws Exception {
        ComponentTest.toolkit();
        byte[] expected = {0, 1, 2, 3, 10, 13, 127, -1};
        var original = Files.write(remote.resolve("snapshot.bin"), expected);
        var application = new AppLifecycleTest();
        var receiver = de.kneitzel.ui.DelayedReceiver.class;
        var peer = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", Path.of(receiver.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(),
                receiver.getName()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var replies = peer.inputReader(); var permit = peer.outputWriter()) {
            assertEquals("ready", replies.readLine());
            var view = application.openExport(temp, target,
                    (ignored, credentials) -> open((host, key) -> true));
            var point = prepareDrag(view);
            var robot = new java.awt.Robot();
            int x = (int) point.getX(), y = (int) point.getY();
            robot.mouseMove(x, y);
            robot.delay(150);
            robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            try {
                for (int i = 1; i <= 50; i++) {
                    robot.mouseMove(x + (1150 - x) * i / 50, y + (250 - y) * i / 50);
                    robot.delay(30);
                }
                robot.delay(300);
            } finally {
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            }
            var offered = Path.of(replies.readLine());
            assertEquals("snapshot.bin", offered.getFileName().toString());
            assertNotEquals(original, offered);
            AppLifecycleTest.closeExport(view);
            assertTrue(Files.isRegularFile(offered), "Snapshot removed at tab close");
            permit.write(offered + System.lineSeparator());
            permit.flush();
            assertEquals(HexFormat.of().formatHex(expected), replies.readLine());
            assertTrue(peer.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, peer.exitValue());
            assertArrayEquals(expected, Files.readAllBytes(original));
            assertArrayEquals(expected, Files.readAllBytes(offered));
            application.quitForQualification();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (Files.exists(offered) && System.nanoTime() < deadline) Thread.sleep(50);
            assertTrue(Files.notExists(offered), "Snapshot left after Application → Quit");
        } finally {
            peer.destroyForcibly();
            application.stop();
        }
    }

    /**
     * Tests both SAN identities with JVM-local trust in an isolated fork.
     * @throws Exception if setup or the desktop check fails
     */
    @Test @Timeout(50)
    @EnabledIfSystemProperty(named = "ssh.isolatedTrust", matches = "true")
    void validatesRoutedWindowsIdentity() throws Exception {
        ComponentTest.toolkit();
        var factory = JschTransport.factory(temp.resolve("known_hosts"), (host, key) -> true);
        try (var coordinator = new TargetCoordinator(target, factory, snapshot -> {})) {
            coordinator.connect(new Credentials("fixture-password", "")).get(5, TimeUnit.SECONDS);
            new RoutedIdentity().check(coordinator, temp);
        }
    }
}
