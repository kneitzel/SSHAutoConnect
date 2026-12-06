package de.kneitzel.runtime;

import de.kneitzel.SshConfig;
import de.kneitzel.security.Credentials;

import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.common.DisconnectReason;
import net.schmizz.sshj.connection.ConnectionException;
import net.schmizz.sshj.connection.channel.direct.SessionChannel;
import net.schmizz.sshj.transport.TransportException;
import net.schmizz.sshj.userauth.UserAuthException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;

/** Owns a dedicated SSH login, remote PTY and lazily started private display. */
public final class PrivateX11Shell implements SshShell {
    /** Supplies credentials and cancellation for an opening tab. */
    public interface Login {
        /** Returns the existing credentials, or prompts when authentication requires them. */
        Credentials credentials(boolean prompt) throws IOException, InterruptedException;

        /** Registers an action to cancel a pending connect, authentication or channel request. */
        void cancelWith(Runnable action);
    }

    /** Transport registered with precisely one X11 handler. */
    private final SSHClient ssh;

    /** Remote shell channel and its allocated PTY. */
    private final SessionChannel shell;

    /** Holds the X11 authorization and eventual helper process. */
    private final PrivateDisplay display;

    /** Prevents double cleanup from emulator exit and tab close. */
    private boolean closed;

    /** Latest status, including failures before the FX view attaches. */
    private final Status status;

    /** Transfers ownership of the authenticated transport, shell and display. */
    private PrivateX11Shell(
            SSHClient ssh, SessionChannel shell, PrivateDisplay display, Status status) {
        this.ssh = ssh;
        this.shell = shell;
        this.display = display;
        this.status = status;
    }

    /**
     * Opens the dedicated transport and negotiates forwarding before starting the remote shell.
     * @param target captured settings of the SSH profile
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param login resolves credentials and supports cancellation
     * @param restricted whether the integrated display uses restricted authorization
     * @param keyboard immutable keyboard settings of the integrated display
     * @return dedicated remote shell with the selected display policy
     * @throws IOException if the SSH login or shell cannot be started
     * @throws InterruptedException if a credential request or another startup step is interrupted
     */
    static SshShell open(SshConfig target, int columns, int rows, Login login, boolean restricted,
                         X11Keyboard keyboard)
            throws IOException, InterruptedException {
        var ssh = new SSHClient();
        var status = new Status();
        Path launcher = LocalX11Server.discover();
        var display = new PrivateDisplay(launcher, status::set, restricted, target.isRootlessX11(), keyboard);
        boolean attached = false;
        try {
            login.cancelWith(() -> closeSocket(ssh));
            ssh.setConnectTimeout(5000);
            ssh.setTimeout(8000);
            ssh.getTransport().setTimeoutMs(8000);
            Path known = Path.of(System.getProperty("user.home"), ".ssh", "known_hosts");
            if (!Files.isRegularFile(known)) throw hostKeyFailure(null);
            ssh.loadKnownHosts(known.toFile());
            try {
                ssh.connect(target.getHostname(), target.getPort());
            } catch (TransportException failure) {
                if (failure.getDisconnectReason() == DisconnectReason.HOST_KEY_NOT_VERIFIABLE)
                    throw hostKeyFailure(failure);
                throw failure;
            }
            ssh.getSocket().setSoTimeout(0);
            Credentials saved = login.credentials(false);
            if (saved == null
                    && (target.getPrivateKeyPath() == null || target.getPrivateKeyPath().isBlank()))
                saved = login.credentials(true);
            try {
                authenticate(ssh, target, saved == null ? Credentials.EMPTY : saved);
            } catch (UserAuthException failure) {
                authenticate(ssh, target, login.credentials(true));
            }
            var session = (SessionChannel) ssh.startSession();
            session.allocatePTY("xterm-256color", columns, rows, 0, 0, Map.of());
            if (launcher == null) {
                display.close();
                status.set("WeirdX server unavailable. Install SSHAutoConnect-WeirdX or choose System display. SSH shell available.");
            } else {
                try {
                    display.negotiate(ssh, session);
                    status.set("WeirdX · private SSH display · "
                            + (target.isRootlessX11() ? "separate windows · " : "")
                            + (restricted ? "untrusted forwarding selected"
                                    : "applications in this remote account share trust"));
                } catch (ConnectionException refused) {
                    if (!ssh.isConnected()
                            || !session.isOpen()
                            || Thread.currentThread().isInterrupted()) throw refused;
                    display.close();
                    status.set("WeirdX · server refused X11 forwarding · SSH shell available");
                }
            }
            session.startShell();
            var result = new PrivateX11Shell(ssh, session, display, status);
            attached = true;
            return result;
        } finally {
            if (!attached) {
                closeSocket(ssh);
                release(ssh, display);
            }
        }
    }

    /** Builds a diagnostic with the ordinary SSH path for approving a new fingerprint. */
    private static IOException hostKeyFailure(IOException cause) {
        return new IOException(
                "SSH host key is unknown or changed. Verify its fingerprint using Connect and check"
                    + " known_hosts.",
                cause);
    }

    /** Authenticates with the configured explicit key or the supplied password. */
    private static void authenticate(SSHClient ssh, SshConfig target, Credentials credentials)
            throws IOException {
        String key = target.getPrivateKeyPath();
        if (key != null && !key.isBlank()) {
            Path path =
                    key.startsWith("~/")
                            ? Path.of(System.getProperty("user.home")).resolve(key.substring(2))
                            : Path.of(key);
            try {
                ssh.authPublickey(
                        target.getUsername(),
                        ssh.loadKeys(path.toString(), credentials.passphrase()));
            } catch (UserAuthException rejected) {
                if (credentials.password().isEmpty()) throw rejected;
                ssh.authPassword(target.getUsername(), credentials.password().toCharArray());
            }
        } else {
            ssh.authPassword(target.getUsername(), credentials.password().toCharArray());
        }
    }

    /** Wakes a pending SSH operation without waiting for a peer reply. */
    private static void closeSocket(SSHClient ssh) {
        try {
            var socket = ssh.getSocket();
            if (socket != null) socket.close();
        } catch (IOException ignored) {
            // The socket may already have closed on connection failure.
        }
    }

    /** Closes the display and the transport even when one has already failed. */
    private static void release(SSHClient ssh, PrivateDisplay display) {
        try {
            display.close();
        } catch (IOException failure) {
            System.getLogger(PrivateX11Shell.class.getName())
                    .log(System.Logger.Level.WARNING, "Private X11 cleanup failed", failure);
        } finally {
            try {
                ssh.close();
            } catch (IOException ignored) {
                // Transport loss also ends the remote shell.
            }
        }
    }

    @Override
    public InputStream output() {
        return shell.getInputStream();
    }

    @Override
    public OutputStream input() {
        return shell.getOutputStream();
    }

    @Override
    public boolean connected() {
        return shell.isOpen() && ssh.isConnected();
    }

    @Override
    public boolean transportConnected() {
        return ssh.isConnected() || shell.getExitStatus() != null;
    }

    @Override
    public int exitStatus() {
        return shell.getExitStatus() == null ? -1 : shell.getExitStatus();
    }

    @Override
    public void watchStatus(Consumer<String> listener) {
        status.watch(listener);
    }

    @Override
    public void resize(int columns, int rows) {
        try {
            if (connected()) shell.changeWindowDimensions(columns, rows, 0, 0);
        } catch (IOException failure) {
            if (connected()) status.set("WeirdX · SSH server rejected terminal resize");
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        closeSocket(ssh);
        release(ssh, display);
    }

    /** Forwards display state across the worker-to-view handoff. */
    private static final class Status {
        /** Most recent message, delivered to a listener even when it subscribes late. */
        private String message;

        /** Callback attached by the owning view. */
        private Consumer<String> listener;

        /** Stores and delivers an update in publication order. */
        synchronized void set(String value) {
            message = value;
            if (listener != null) listener.accept(value);
        }

        /** Attaches the view and delivers the currently effective status. */
        synchronized void watch(Consumer<String> observer) {
            listener = observer;
            if (message != null) listener.accept(message);
        }
    }
}
