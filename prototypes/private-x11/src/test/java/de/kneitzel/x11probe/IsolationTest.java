package de.kneitzel.x11probe;

import static org.junit.jupiter.api.Assertions.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import net.schmizz.sshj.userauth.method.AuthKeyboardInteractive;
import net.schmizz.sshj.userauth.method.ChallengeResponseProvider;
import net.schmizz.sshj.userauth.password.Resource;
import java.util.concurrent.TimeUnit;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.connection.channel.direct.Session;
import net.schmizz.sshj.connection.ConnectionException;
import net.schmizz.sshj.transport.TransportException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Integration checks restricted to the disposable localhost fixture launched by verify.sh. */
@Timeout(value = 75, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class IsolationTest {
    private final Path scratch = Path.of(System.getProperty("x11.fixture"));
    private final int port = Integer.getInteger("x11.port");

    /** Opens the configured ephemeral port and verifies the server key using only fixture material. */
    private SSHClient connect(String knownHosts) throws IOException {
        var ssh = new SSHClient();
        try {
            ssh.setConnectTimeout(5000);
            ssh.setTimeout(8000);
            ssh.loadKnownHosts(scratch.resolve(knownHosts).toFile());
            ssh.connect("127.0.0.1", port);
            return ssh;
        } catch (IOException | RuntimeException e) {
            ssh.close();
            throw e;
        }
    }

    /** Logs in with the encrypted fixture key. */
    private void login(SSHClient ssh, String account) throws IOException {
        ssh.authPublickey(account, ssh.loadKeys(scratch.resolve("key").toString(), "fixture-passphrase"));
    }

    /** Tests two simultaneously live PTYs on the same host and exercises both remote UID boundaries. */
    @Test void simultaneousDisplays() throws Exception {
        try (var a = new Terminal("alice"); var b = new Terminal("alice")) {
            assertNotEquals(a.address, b.address);
            String first = a.holdClient();
            String second = b.holdClient();
            assertNotEquals(first, second);
            a.noListener();
            b.noListener();
            a.finishClient();
            b.finishClient();
            a.shell.changeWindowDimensions(99, 37, 0, 0);
            assertTrue(a.run("stty size", 0).contains("37 99"));
            a.rejectOwnCookieAt(b);
            b.rejectOwnCookieAt(a);

            // The documented OS boundary: stock xauth supplies either display's correct cookie to the same UID.
            assertEquals(second, a.vendorAt(b.address));
            assertEquals(first, b.vendorAt(a.address));
            a.run("umask 077; xauth extract \"$HOME/expired-entry\" \"$DISPLAY\"", 0);
            a.close();
            assertEquals(second, b.vendor());
            try (var fresh = new Terminal("alice")) {
                assertNotEquals(first, fresh.vendor());
                fresh.run("display-probe \"$DISPLAY\" fixture-auth < \"$HOME/expired-entry\"", 1);
                assertEquals(1, fresh.display.rejected.get());
                assertEquals(second, b.vendor());
            }
            try (var other = new Terminal("bob")) {
                assertNotEquals(second, other.vendor());
                b.run("display-probe " + other.address, 1);
                other.run("display-probe " + b.address, 1);
                other.rejectOwnCookieAt(b);
                assertEquals(second, b.vendor());
            }
            System.out.printf("Two simultaneous PTYs %s and %s: separate helper identities, cross-cookie rejection both ways, same-UID shared authority confirmed, different-UID isolation confirmed.%n", a.address, b.address);
        }
    }

    /** A terminal owns a transport, negotiated session, PTY and helper process. */
    private final class Terminal implements AutoCloseable {
        private final SSHClient ssh;
        private PrivateDisplay display;
        private Session.Shell shell;
        private BufferedReader lines;
        private String address;
        private boolean closed;

        Terminal(String user) throws Exception {
            ssh = connect("known");
            try {
                login(ssh, user);
                Session session = ssh.startSession();
                session.allocatePTY("xterm", 80, 24, 0, 0, Map.of());
                display = new PrivateDisplay();
                display.negotiate(ssh, session);
                shell = session.startShell();
                lines = new BufferedReader(new InputStreamReader(shell.getInputStream(), StandardCharsets.UTF_8));
                run("stty -echo; PS1=''", 0);
                address = run("printenv DISPLAY", 0).strip();
                assertTrue(address.matches("localhost:[0-9]+\\.0"), address);
            } catch (Exception | AssertionError failure) {
                close();
                throw failure;
            }
        }

        /** Collects PTY lines up to a line-delimited exit status, without running a local shell. */
        String run(String command, int expectedStatus) throws IOException {
            shell.getOutputStream().write((command + "; printf '\\nX11PROOF-%d\\n' $?\n").getBytes(StandardCharsets.UTF_8));
            shell.getOutputStream().flush();
            StringBuilder output = new StringBuilder();
            String line;
            while ((line = lines.readLine()) != null) {
                if (line.matches("X11PROOF-[0-9]+")) {
                    assertEquals("X11PROOF-" + expectedStatus, line, output::toString);
                    return output.toString().strip();
                }
                if (output.length() > 16384) throw new IOException("Unexpected fixture output");
                output.append(line).append('\n');
            }
            throw new EOFException("Terminal closed before command completion");
        }

        /** Keeps an Xlib client alive on the PTY while the second display completes its roundtrip. */
        String holdClient() throws IOException {
            send("display-probe \"$DISPLAY\" hold; printf 'X11DONE-%d\\n' $?\n");
            String vendor = lines.readLine();
            assertNotNull(vendor);
            assertTrue(vendor.matches("VENDOR=WeirdX-[0-9a-f-]{36}"), vendor);
            return vendor;
        }

        /** Releases the held client's stdin and waits for its second roundtrip and close. */
        void finishClient() throws IOException {
            send("\n");
            assertEquals("X11DONE-0", lines.readLine());
        }

        /** Writes human terminal input through the SSH PTY. */
        void send(String input) throws IOException {
            shell.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
            shell.getOutputStream().flush();
        }

        /** Reads the current session's display identity. */
        String vendor() throws IOException { return vendorAt(address); }

        /** Requires a completed Xlib roundtrip and reads this helper's public identifier. */
        String vendorAt(String target) throws IOException {
            String result = run("display-probe " + target, 0);
            assertTrue(result.matches("VENDOR=WeirdX-[0-9a-f-]{36}"), result);
            return result;
        }

        /** Explicitly presents the calling session's fixture authorization to the other display. */
        void rejectOwnCookieAt(Terminal other) throws IOException {
            int before = other.display.rejected.get();
            run("xauth extract - \"$DISPLAY\" | display-probe " + other.address + " fixture-auth", 1);
            assertEquals(before + 1, other.display.rejected.get());
        }

        /** A real, running helper must have no TCP listener. */
        void noListener() throws Exception {
            assertTrue(ProcessHandle.of(display.pid()).orElseThrow().isAlive());
            var inspect = new ProcessBuilder("lsof", "-nP", "-a", "-p", Long.toString(display.pid()),
                    "-iTCP", "-sTCP:LISTEN").redirectErrorStream(true).start();
            String output = new String(inspect.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(inspect.waitFor(5, TimeUnit.SECONDS));
            assertEquals("", output);
            assertEquals(1, inspect.exitValue());
        }

        @Override public void close() throws Exception {
            if (closed) return;
            closed = true;
            try { ssh.close(); } finally {
                if (display != null) {
                    display.close();
                    assertTrue(ProcessHandle.of(display.pid()).isEmpty());
                }
            }
        }
    }

    /** Checks host identity failure, cancellation before authentication, and a real PAM dialogue. */
    @Test void loginControls() throws Exception {
        assertThrows(TransportException.class, () -> connect("unknown"));
        assertThrows(TransportException.class, () -> connect("changed"));
        try (var ssh = connect("known")) {
            ssh.authPassword("interactive", Files.readString(scratch.resolve("interactive")).strip().toCharArray());
            assertTrue(ssh.isAuthenticated());
        }
    }

    /** Cancels an actual in-flight keyboard-interactive prompt before releasing the prompt callback. */
    @Test void cancelDuringLogin() throws Exception {
        var prompted = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        var provider = new ChallengeResponseProvider() {
            @Override public List<String> getSubmethods() { return List.of(); }
            @Override public void init(Resource resource, String name, String instruction) { }
            @Override public char[] getResponse(String prompt, boolean echo) {
                prompted.countDown();
                try {
                    if (!released.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Prompt timed out");
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                }
                return new char[0];
            }
            @Override public boolean shouldRetry() { return false; }
        };
        try (var ssh = connect("known"); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var auth = executor.submit(() -> {
                ssh.auth("interactive", new AuthKeyboardInteractive(provider));
                return ssh.isAuthenticated();
            });
            try {
                assertTrue(prompted.await(5, TimeUnit.SECONDS));
                ssh.getSocket().close();
            } finally {
                released.countDown();
            }
            assertThrows(ExecutionException.class, () -> auth.get(8, TimeUnit.SECONDS));
            assertFalse(ssh.isConnected());
        }
    }

    /** A server may accept a PTY while refusing x11-req. */
    @Test void forwardingRefused() throws Exception {
        try (var ssh = connect("known"); var display = new PrivateDisplay()) {
            login(ssh, "denied");
            try (var session = ssh.startSession()) {
                session.allocateDefaultPTY();
                assertThrows(ConnectionException.class, () -> display.negotiate(ssh, session));
                try (var command = session.exec("test -z \"$DISPLAY\"")) {
                    command.join(5, TimeUnit.SECONDS);
                    assertEquals(0, command.getExitStatus());
                }
            }
        }
    }
}
