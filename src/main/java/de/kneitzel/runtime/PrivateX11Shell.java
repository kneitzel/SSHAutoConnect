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

    /** Display owned by this standalone tab, or null when the profile owns it. */
    private final PrivateDisplay display;

    /** Whether closing the tab also closes its dedicated SSH login. */
    private final boolean ownsTransport;

    /** Prevents double cleanup from emulator exit and tab close. */
    private boolean closed;

    /** Latest status, including failures before the FX view attaches. */
    private final Status status;

    /**
     * Records ownership of the SSH shell and any additional resources owned by its tab.
     * @param ssh authenticated SSH transport used for this terminal
     * @param shell connected shell channel
     * @param display display owned by the tab, or null when owned by the profile
     * @param ownsTransport whether closing the tab should close the SSH transport
     * @param status diagnostic published to this terminal view
     */
    private PrivateX11Shell(SSHClient ssh, SessionChannel shell, PrivateDisplay display, boolean ownsTransport,
                            Status status) {
        this.ssh = ssh;
        this.shell = shell;
        this.display = display;
        this.ownsTransport = ownsTransport;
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
        return openDedicated(target, columns, rows, login, restricted, keyboard, false);
    }

    /**
     * Opens a standalone tab after proving WeirdX readiness without contacting the SSH host.
     * @param target captured settings of the SSH profile
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param login supplies credentials and cancellation
     * @param restricted whether to use the restricted display policy
     * @param keyboard private display input settings
     * @return terminal using the preferred WeirdX backend
     * @throws Unavailable if the local helper is missing or fails before attaching the shell
     * @throws IOException if the terminal cannot be opened
     * @throws InterruptedException if opening is cancelled
     */
    static SshShell openPreferred(SshConfig target, int columns, int rows, Login login, boolean restricted,
                                  X11Keyboard keyboard) throws IOException, InterruptedException {
        return openDedicated(target, columns, rows, login, restricted, keyboard, true);
    }

    /**
     * Opens a tab that owns both its authentication and its integrated display.
     * @param target captured SSH profile
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param login supplies credentials and cancellation
     * @param restricted whether to use restricted display authorization
     * @param keyboard private display input settings
     * @param probeHelper whether to start WeirdX eagerly or allow the ordinary dedicated shell
     * @return terminal owned by the independent X11 tab
     * @throws IOException if helper, authentication or shell startup fails
     * @throws InterruptedException if opening is cancelled
     */
    private static SshShell openDedicated(SshConfig target, int columns, int rows, Login login, boolean restricted,
            X11Keyboard keyboard, boolean probeHelper) throws IOException, InterruptedException {
        Path launcher = LocalX11Server.discover();
        if (probeHelper && launcher == null) throw new Unavailable(null);
        var status = new Status();
        PrivateDisplay display = launcher == null ? null
                : new PrivateDisplay(launcher, status::set, restricted, target.isRootlessX11(), keyboard);
        SSHClient ssh = null;
        boolean attached = false;
        try {
            if (probeHelper) {
                try { display.prepare(); }
                catch (IOException | RuntimeException error) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException("X11 opening cancelled");
                    throw new Unavailable(error);
                }
            }
            ssh = signIn(target, Path.of(System.getProperty("user.home"), ".ssh", "known_hosts"), login);
            if (probeHelper && !display.active())
                throw new Unavailable(new IOException("WeirdX stopped during SSH authentication."));
            String description = display == null
                    ? "WeirdX server unavailable. Install SSHAutoConnect-WeirdX or choose System display. SSH shell available."
                    : "WeirdX · private SSH display · " + (target.isRootlessX11() ? "separate windows · " : "")
                            + (restricted ? "untrusted forwarding selected" : "applications in this remote account share trust");
            var result = openChannel(ssh, display, columns, rows, description, status, true);
            attached = true;
            return result;
        } finally {
            if (!attached) {
                if (ssh != null) closeSocket(ssh);
                release(ssh, display);
            }
        }
    }

    /** A local helper readiness failure that permits selecting the system display instead. */
    static final class Unavailable extends IOException {
        /**
         * Records why WeirdX could not be selected locally.
         * @param error local startup failure, or null when the helper was not found
         */
        Unavailable(Throwable error) {
            super("WeirdX is unavailable", error);
        }
    }

    /**
     * Authenticates a dedicated transport using the same host-key file as the profile connection.
     * @param target captured SSH settings
     * @param known verified host-key file for the profile's transport
     * @param login credentials and cancellation of the opening operation
     * @return authenticated SSHJ transport owned by the caller
     * @throws IOException if transport setup or authentication fails
     * @throws InterruptedException if credential resolution is cancelled
     */
    static SSHClient signIn(SshConfig target, Path known, Login login) throws IOException, InterruptedException {
        var ssh = new SSHClient();
        boolean attached = false;
        try {
            login.cancelWith(() -> closeSocket(ssh));
            ssh.setConnectTimeout(5000);
            ssh.setTimeout(8000);
            ssh.getTransport().setTimeoutMs(8000);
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
            if (saved == null && (target.getPrivateKeyPath() == null || target.getPrivateKeyPath().isBlank()))
                saved = login.credentials(true);
            try {
                authenticate(ssh, target, saved == null ? Credentials.EMPTY : saved);
            } catch (UserAuthException failure) {
                Credentials replacement = login.credentials(true);
                if (replacement == null) throw failure;
                authenticate(ssh, target, replacement);
            }
            attached = true;
            return ssh;
        } finally {
            if (!attached) closeTransport(ssh);
        }
    }

    /**
     * Opens a shell on the profile-owned X11 transport. The tab owns only its channel.
     * @param ssh authenticated connection that owns the display
     * @param display prepared WeirdX display for this profile connection
     * @param columns initial PTY width
     * @param rows initial PTY height
     * @param initialStatus status shown if forwarding is accepted
     * @return independent shell channel, with a specific diagnostic if forwarding was refused
     * @throws IOException if the shell channel cannot be started
     */
    static SshShell onConnection(SSHClient ssh, PrivateDisplay display, int columns, int rows, String initialStatus)
            throws IOException {
        return openChannel(ssh, display, columns, rows, initialStatus, new Status(), false);
    }

    /**
     * Allocates one PTY and requests forwarding before starting its shell channel.
     * @param ssh owning authenticated transport
     * @param display integrated display, or null to leave forwarding disabled
     * @param columns initial PTY width
     * @param rows initial PTY height
     * @param description initial diagnostic on the terminal tab
     * @param status listener handoff for this terminal's diagnostics
     * @param ownsTransport whether the tab owns the display and whole transport
     * @return terminal connected to the allocated PTY channel
     * @throws IOException if the terminal channel cannot be started
     */
    private static SshShell openChannel(SSHClient ssh, PrivateDisplay display, int columns, int rows,
            String description, Status status, boolean ownsTransport) throws IOException {
        var session = (SessionChannel) ssh.startSession();
        try {
            session.allocatePTY("xterm-256color", columns, rows, 0, 0, Map.of());
            status.set(description);
            if (display != null) {
                try {
                    display.negotiate(ssh, session);
                } catch (ConnectionException refused) {
                    if (!ssh.isConnected() || !session.isOpen() || Thread.currentThread().isInterrupted()) throw refused;
                    if (ownsTransport) display.close();
                    status.set("WeirdX · server refused X11 forwarding · check X11Forwarding and xauth on the SSH server · SSH shell available");
                }
            }
            session.startShell();
            return new PrivateX11Shell(ssh, session, ownsTransport ? display : null, ownsTransport, status);
        } catch (IOException | RuntimeException error) {
            try { session.close(); }
            catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
    }

    /**
     * Ends a SSHJ transport and interrupts blocked socket operations.
     * @param ssh transport whose socket and protocol should close
     */
    static void closeTransport(SSHClient ssh) {
        closeSocket(ssh);
        try { ssh.close(); }
        catch (IOException ignored) { /* A disconnected socket also ends the remote session. */ }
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
            if (display != null) display.close();
        } catch (IOException failure) {
            System.getLogger(PrivateX11Shell.class.getName())
                    .log(System.Logger.Level.WARNING, "Private X11 cleanup failed", failure);
        } finally {
            if (ssh != null) {
                try { ssh.close(); }
                catch (IOException ignored) { /* Transport loss also ends the remote shell. */ }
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
        if (ownsTransport) {
            closeSocket(ssh);
            release(ssh, display);
        } else {
            try { shell.close(); }
            catch (IOException ignored) { /* The owning profile may already have disconnected. */ }
        }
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
