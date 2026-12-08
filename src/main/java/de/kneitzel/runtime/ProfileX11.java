package de.kneitzel.runtime;

import de.kneitzel.SshConfig;
import de.kneitzel.config.Configurations;
import de.kneitzel.model.X11ForwardingMode;
import de.kneitzel.security.Credentials;
import net.schmizz.sshj.SSHClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns the display and terminal forwarding resources of one connected SSH profile. */
final class ProfileX11 implements AutoCloseable {
    /** Opens a terminal on a prepared backend. */
    @FunctionalInterface
    interface ShellFactory {
        /**
         * Opens an independent terminal for the requested initial size.
         * @param columns initial terminal width
         * @param rows initial terminal height
         * @return newly opened terminal shell
         * @throws Exception if a channel or PTY could not be opened
         */
        SshShell open(int columns, int rows) throws Exception;
    }

    /** Resolves a system backend with the captured trust settings. */
    @FunctionalInterface
    interface SystemProbe {
        /**
         * Probes the available system display.
         * @param target captured profile and trust settings
         * @return terminal opener for the verified local system display
         * @throws IOException if a display or prerequisite is unavailable
         * @throws InterruptedException if discovery is cancelled
         */
        ShellFactory prepare(SshConfig target) throws IOException, InterruptedException;
    }

    /** Captured profile used for both backends. */
    private final SshConfig target;
    /** Path to the host-key file already used by the profile's main transport. */
    private final Path knownHosts;
    /** Keyboard settings captured when the connection was requested. */
    private final X11Keyboard keyboard;
    /** Finds the installed WeirdX helper, if any. */
    private final Supplier<Path> discover;
    /** Finds and validates a running system display for fallback. */
    private final SystemProbe probe;
    /** All terminal tabs opened over the chosen forwarding backend. */
    private final Set<OwnedShell> shells = new HashSet<>();
    /** Closes the underlying socket of an SSHJ login that may still be opening. */
    private Runnable cancelLogin = () -> { };
    /** WeirdX resources for this connection, cleared before attempting fallback. */
    private PrivateDisplay display;
    /** Authenticated terminal transport for this connection, if WeirdX was selected. */
    private SSHClient ssh;
    /** Selected terminal backend, or null when only an ordinary shell is available. */
    private ShellFactory terminal;
    /** Whether the profile connection is shutting down. */
    private boolean closed;
    /** Current backend or failure diagnostic for the profile and its terminal tabs. */
    private volatile String status = "Preparing X11 forwarding…";

    /**
     * Creates the profile's forwarding resources using native backend discovery.
     * @param target captured SSH profile
     * @param knownHosts host keys already used by the primary SSH connection
     * @param keyboard private display input settings
     */
    ProfileX11(SshConfig target, Path knownHosts, X11Keyboard keyboard) {
        this(target, knownHosts, keyboard, LocalX11Server::discover, settings -> X11Terminal.prepareSystem(settings)::open);
    }

    /**
     * Creates an owned backend with explicit discovery functions.
     * @param target captured SSH profile
     * @param knownHosts host keys already used by the primary SSH connection
     * @param keyboard private display input settings
     * @param discover discovers WeirdX startup files
     * @param probe probes a system display and its Xauthority context
     */
    ProfileX11(SshConfig target, Path knownHosts, X11Keyboard keyboard, Supplier<Path> discover, SystemProbe probe) {
        this.target = Configurations.copy(target, SshConfig.class);
        this.knownHosts = knownHosts;
        this.keyboard = keyboard;
        this.discover = discover;
        this.probe = probe;
    }

    /**
     * Starts WeirdX before accepting normal terminals, or probes a running system display.
     * @param credentials authenticated profile credentials used for the terminal transport
     * @throws InterruptedException if this connection is cancelled or interrupted
     */
    void prepare(Credentials credentials) throws InterruptedException {
        if (target.getX11Forwarding() == X11ForwardingMode.DISABLED) {
            status = "";
            return;
        }
        boolean restricted = target.getX11Forwarding() == X11ForwardingMode.UNTRUSTED;
        Path launcher = discover.get();
        String privateFailure = "WeirdX is unavailable";
        if (launcher != null) {
            try {
                preparePrivate(launcher, restricted, credentials);
                return;
            } catch (IOException | RuntimeException error) {
                releaseDisplay();
                privateFailure = "WeirdX unavailable: " + diagnostic(error);
            }
        }
        ensureOpen();
        target.setTrustedX11(!restricted);
        try {
            ShellFactory fallback = probe.prepare(target);
            choose(fallback, "X11 · system display via OpenSSH · " + trustText(restricted)
                    + " forwarding requested");
        } catch (IOException | RuntimeException error) {
            status = "X11 unavailable · " + privateFailure + " · " + diagnostic(error)
                    + " · SSH shell available";
        }
    }

    /**
     * Readies a per-profile helper and authenticates a shared terminal transport.
     * @param launcher discovered WeirdX executable or standalone server JAR
     * @param restricted whether to request untrusted forwarding
     * @param credentials captured authentication material
     * @throws IOException if the helper or terminal transport cannot start
     * @throws InterruptedException if the connection is cancelled
     */
    private void preparePrivate(Path launcher, boolean restricted, Credentials credentials)
            throws IOException, InterruptedException {
        PrivateDisplay prepared;
        synchronized (this) {
            ensureOpen();
            prepared = new PrivateDisplay(launcher, this::updateStatus, restricted, target.isRootlessX11(), keyboard);
            display = prepared;
        }
        prepared.prepare();
        ensureOpen();
        var connection = PrivateX11Shell.signIn(target, knownHosts, new PrivateX11Shell.Login() {
            /** {@inheritDoc} */
            @Override public Credentials credentials(boolean prompt) throws InterruptedException {
                ensureOpen();
                return prompt ? null : credentials;
            }

            /** {@inheritDoc} */
            @Override public void cancelWith(Runnable action) {
                synchronized (ProfileX11.this) {
                    if (closed) {
                        action.run();
                        throw new java.util.concurrent.CancellationException("X11 preparation cancelled");
                    }
                    cancelLogin = action;
                }
            }
        });
        String description = "WeirdX · " + trustText(restricted) + " forwarding"
                + (target.isRootlessX11() ? " · separate windows" : "");
        synchronized (this) {
            if (closed || Thread.currentThread().isInterrupted()) {
                PrivateX11Shell.closeTransport(connection);
                throw new InterruptedException("X11 preparation cancelled");
            }
            ssh = connection;
            cancelLogin = () -> { };
            if (!prepared.active()) throw new IOException("WeirdX stopped during SSH authentication.");
            choose((columns, rows) -> PrivateX11Shell.onConnection(connection, prepared, columns, rows, description),
                    description + " ready");
        }
    }

    /**
     * Publishes helper failures in order with the readiness status set after authentication.
     * @param description user-facing helper diagnostic
     */
    private synchronized void updateStatus(String description) {
        if (!closed && display != null) status = description;
    }

    /**
     * Installs a ready terminal backend and its diagnostic unless the profile already closed.
     * @param selected opener for the chosen forwarding backend
     * @param description user-facing diagnostic
     * @throws InterruptedException if the connection is cancelled
     */
    private synchronized void choose(ShellFactory selected, String description) throws InterruptedException {
        ensureOpen();
        terminal = selected;
        status = description;
    }

    /**
     * Refuses new work after disconnect, including during preparation.
     * @throws InterruptedException if the connection is closing
     */
    private synchronized void ensureOpen() throws InterruptedException {
        if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedException("X11 preparation cancelled");
    }

    /**
     * Reports the resolved forwarding backend or the reason for ordinary SSH fallback.
     * @return current forwarding status for this connection
     */
    String status() { return status; }

    /**
     * Opens a shell from the prepared backend or opens the normal SSH channel after a forwarding failure.
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param plain opens a terminal on the existing ordinary SSH transport
     * @return independently closeable shell owned by this profile while open
     * @throws Exception if the selected backend and ordinary SSH shell cannot open
     */
    SshShell openShell(int columns, int rows, ShellFactory plain) throws Exception {
        ShellFactory chosen;
        synchronized (this) {
            ensureOpen();
            chosen = terminal;
        }
        SshShell shell = null;
        if (chosen != null) {
            try { shell = chosen.open(columns, rows); }
            catch (IOException | RuntimeException error) {
                status = "X11 forwarding unavailable · " + diagnostic(error) + " · SSH shell available";
            }
        }
        boolean forwarded = shell != null;
        if (shell == null) {
            ensureOpen();
            shell = plain.open(columns, rows);
        }
        var owned = new OwnedShell(shell, forwarded ? "" : status);
        synchronized (this) {
            if (!closed) {
                shells.add(owned);
                return owned;
            }
        }
        owned.close();
        throw new InterruptedException("SSH connection is closing");
    }

    /** Ends setup and releases every shell and private display owned by the profile. */
    @Override public void close() {
        ArrayList<OwnedShell> opened;
        synchronized (this) {
            if (closed) return;
            closed = true;
            cancelLogin.run();
            opened = new ArrayList<>(shells);
            shells.clear();
        }
        releaseDisplay();
        opened.forEach(OwnedShell::close);
    }

    /** Releases integrated resources independently of the system fallback and shell collection. */
    private void releaseDisplay() {
        SSHClient connection;
        PrivateDisplay prepared;
        synchronized (this) {
            connection = ssh;
            ssh = null;
            prepared = display;
            display = null;
        }
        if (connection != null) PrivateX11Shell.closeTransport(connection);
        if (prepared != null) {
            try { prepared.close(); }
            catch (IOException cleanup) {
                System.getLogger(ProfileX11.class.getName()).log(System.Logger.Level.WARNING,
                        "Private X11 cleanup failed", cleanup);
            }
        }
    }

    /**
     * Names the trust policy consistently across both backends.
     * @param restricted whether intradisplay authorization is restricted
     * @return policy label for the connection status
     */
    private static String trustText(boolean restricted) { return restricted ? "untrusted" : "trusted"; }

    /**
     * Produces a startup diagnostic when the underlying exception has no message.
     * @param error forwarding failure
     * @return diagnostic for the connection status
     */
    private static String diagnostic(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    /** A terminal that deregisters itself when the tab no longer owns its channel. */
    private final class OwnedShell implements SshShell {
        /** Backend shell, with its own remote PTY and status. */
        private final SshShell delegate;
        /** Forwarding failure for an ordinary SSH fallback shell. */
        private final String fallbackStatus;
        /** Whether the tab or profile already closed this shell. */
        private boolean released;

        /**
         * Tracks an open terminal until either its tab or the profile connection closes it.
         * @param delegate established shell on the selected backend
         * @param fallbackStatus forwarding diagnostic if the shell uses ordinary SSH
         */
        OwnedShell(SshShell delegate, String fallbackStatus) {
            this.delegate = delegate;
            this.fallbackStatus = fallbackStatus;
        }

        /** {@inheritDoc} */
        @Override public InputStream output() { return delegate.output(); }
        /** {@inheritDoc} */
        @Override public OutputStream input() { return delegate.input(); }
        /** {@inheritDoc} */
        @Override public boolean connected() { return delegate.connected(); }
        /** {@inheritDoc} */
        @Override public boolean transportConnected() { return delegate.transportConnected(); }
        /** {@inheritDoc} */
        @Override public int exitStatus() { return delegate.exitStatus(); }
        /** {@inheritDoc} */
        @Override public void resize(int columns, int rows) { delegate.resize(columns, rows); }
        /** {@inheritDoc} */
        @Override public void watchStatus(Consumer<String> listener) {
            if (fallbackStatus.isEmpty()) delegate.watchStatus(listener);
            else listener.accept(fallbackStatus);
        }
        /** {@inheritDoc} */
        @Override public void close() {
            synchronized (ProfileX11.this) {
                if (released) return;
                released = true;
                shells.remove(this);
            }
            delegate.close();
        }
    }
}
