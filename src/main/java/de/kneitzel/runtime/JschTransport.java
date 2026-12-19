package de.kneitzel.runtime;

import com.jcraft.jsch.*;

import de.kneitzel.*;
import de.kneitzel.model.NamedCommand;
import de.kneitzel.model.X11ForwardingMode;
import de.kneitzel.security.Credentials;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Implements SSH sessions, forwarding, commands and SFTP using JSch. */
public final class JschTransport implements SshTransport {
    /** Local listener address shared by configured mappings and desktop forwards. */
    private static final String LOOPBACK = "127.0.0.1";
    /** Authenticated session used to open channels for this target. */
    private final Session session;
    /** File operations on the authenticated SSH session. */
    private final SftpFiles files;
    /** Verified host keys shared with a profile's optional X11 terminal transport. */
    private final Path knownHosts;
    /** Optional terminal forwarding state owned by this connection. */
    private volatile ProfileX11 x11;
    /** Serializes host-key trust checks and updates within this process. */
    private static final Object HOST_LOCK = new Object();

    /**
     * Wraps an authenticated session for coordinator operations.
     *
     * @param session authenticated JSch session owned by this transport
     * @param knownHosts path used to verify this transport's server key
     */
    private JschTransport(Session session, Path knownHosts) {
        this.session = session;
        this.knownHosts = knownHosts;
        this.files = new SftpFiles(session);
    }

    /**
     * Builds a transport factory using the supplied known-hosts file and trust callback.
     *
     * @param knownHosts file persisting accepted SSH host keys
     * @param trust callback deciding whether to accept a new host key
     * @return factory that checks host keys using these trust settings
     */
    public static Factory factory(Path knownHosts, VerifiedHostKeys.Trust trust) {
        return (config, credentials) -> {
            JSch jsch = new JSch();
            jsch.setHostKeyRepository(new VerifiedHostKeys(jsch, knownHosts, trust, HOST_LOCK));
            if (config.getPrivateKeyPath() != null && !config.getPrivateKeyPath().isBlank()) {
                String path = config.getPrivateKeyPath();
                if (path.startsWith("~/"))
                    path = System.getProperty("user.home") + path.substring(1);
                jsch.addIdentity(path, credentials.passphrase());
            }
            Session session =
                    jsch.getSession(config.getUsername(), config.getHostname(), config.getPort());
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("PreferredAuthentications", "publickey,password");
            if (credentials.password() != null && !credentials.password().isEmpty())
                session.setPassword(credentials.password());
            session.setServerAliveInterval(5000);
            session.setServerAliveCountMax(2);
            try {
                session.connect(15000);
                return new JschTransport(session, knownHosts);
            } catch (Exception e) {
                session.disconnect();
                throw e;
            }
        };
    }

    @Override
    public boolean connected() {
        return session.isConnected();
    }

    /** {@inheritDoc} */
    @Override
    public void prepareX11(SshConfig settings, Credentials credentials, X11Keyboard keyboard)
            throws InterruptedException {
        if (settings.getX11Forwarding() == X11ForwardingMode.DISABLED) return;
        ProfileX11 forwarding;
        synchronized (this) {
            if (!session.isConnected()) throw new InterruptedException("SSH connection is closing");
            forwarding = new ProfileX11(settings, knownHosts, keyboard);
            x11 = forwarding;
        }
        forwarding.prepare(credentials);
    }

    /** {@inheritDoc} */
    @Override public String x11Status() {
        var forwarding = x11;
        return forwarding == null ? "" : forwarding.status();
    }

    @Override
    public SshShell openShell(int columns, int rows) throws Exception {
        var forwarding = x11;
        return forwarding == null ? openPlainShell(columns, rows)
                : forwarding.openShell(columns, rows, this::openPlainShell);
    }

    /**
     * Opens the ordinary JSch shell channel without attempting forwarding.
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @return independent remote shell
     * @throws Exception if the SSH server does not open the shell
     */
    private SshShell openPlainShell(int columns, int rows) throws Exception {
        ChannelShell channel = (ChannelShell) session.openChannel("shell");
        InputStream output = null;
        try {
            channel.setPtyType("xterm-256color", columns, rows, 0, 0);
            output = channel.getInputStream();
            OutputStream input = channel.getOutputStream();
            channel.connect(10000);
            return new Shell(channel, session, output, input);
        } catch (Exception e) {
            channel.disconnect();
            try {
                if (output != null) output.close();
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    /**
     * Exposes a connected JSch channel through the shell boundary.
     *
     * @param channel shell and PTY channel
     * @param session owning transport session
     * @param output stream carrying remote terminal output
     * @param input stream carrying local terminal input
     */
    private record Shell(ChannelShell channel, Session session, InputStream output, OutputStream input)
            implements SshShell {
        @Override
        public boolean connected() {
            return channel.isConnected();
        }

        @Override
        public boolean transportConnected() {
            return session.isConnected();
        }

        @Override
        public int exitStatus() {
            return channel.getExitStatus();
        }

        @Override
        public void resize(int columns, int rows) {
            channel.setPtySize(columns, rows, 0, 0);
        }

        @Override
        public void close() {
            channel.disconnect();
        }
    }

    @Override
    public void forward(PortMapping m) throws Exception {
        session.setPortForwardingL(LOOPBACK, m.getLocalPort(), "localhost", m.getRemotePort());
    }

    @Override
    public void stopForward(PortMapping m) throws Exception {
        session.delPortForwardingL(LOOPBACK, m.getLocalPort());
    }

    @Override
    public synchronized DesktopForward openDesktopForward(String host, int port) throws JSchException {
        if (!session.isConnected()) throw new JSchException("SSH session is disconnected");
        int localPort = session.setPortForwardingL(LOOPBACK, 0, host, port);
        return new DesktopForward() {
            /** Records successful release so that later close calls are harmless. */
            private boolean released;

            @Override
            public InetSocketAddress address() {
                return new InetSocketAddress(LOOPBACK, localPort);
            }

            @Override
            public synchronized void close() throws IOException {
                if (released) return;
                try {
                    session.delPortForwardingL(LOOPBACK, localPort);
                } catch (JSchException e) {
                    if (session.isConnected()) throw new IOException("Could not close desktop forward", e);
                }
                released = true;
            }
        };
    }

    @Override
    public CommandResult execute(NamedCommand command, AtomicBoolean cancel, long deadline)
            throws Exception {
        ChannelExec channel = (ChannelExec) session.openChannel("exec");
        BoundedOutput output = new BoundedOutput(65536);
        try {
            channel.setCommand(command.getCommand());
            channel.setInputStream(null);
            channel.setOutputStream(output);
            channel.setErrStream(output);
            long end =
                    Math.min(
                            deadline,
                            System.nanoTime()
                                    + java.util.concurrent.TimeUnit.SECONDS.toNanos(
                                            command.getTimeoutSeconds()));
            if (cancel.get() || System.nanoTime() >= end)
                return CommandResult.unconfirmed("Cancelled before command started");
            channel.connect(
                    (int)
                            Math.max(
                                    1,
                                    Math.min(
                                            15000,
                                            java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
                                                    end - System.nanoTime()))));
            while (!channel.isClosed()) {
                if (cancel.get()
                        || Thread.currentThread().isInterrupted()
                        || System.nanoTime() >= end
                        || !session.isConnected())
                    return CommandResult.unconfirmed(
                            "Cancelled, timed out or SSH lost. Remote outcome unconfirmed.\n"
                                    + output);
                Thread.sleep(25);
            }
            int exit = channel.getExitStatus();
            return new CommandResult(
                    exit == 0
                            ? CommandResult.Outcome.SUCCEEDED
                            : exit < 0
                                    ? CommandResult.Outcome.UNCONFIRMED
                                    : CommandResult.Outcome.FAILED,
                    exit,
                    output.toString());
        } finally {
            channel.disconnect();
        }
    }

    @Override
    public void transfer(
            boolean upload,
            Path local,
            String remote,
            AtomicBoolean cancel,
            DoubleConsumer progress,
            BooleanSupplier overwrite)
            throws Exception {
        progress.accept(0);
        if (!transferFile(new FileTransfer(upload, local, remote), cancel, progress, overwrite))
            throw new IOException("Overwrite cancelled");
        progress.accept(1);
    }

    @Override
    public SftpFiles fileAccess() { return files; }

    @Override
    public RemoteDirectory listFiles(String path, AtomicBoolean cancel) throws Exception {
        return files.list(path, cancel);
    }

    @Override
    public void cancelListing(AtomicBoolean cancel) {
        files.cancelListing(cancel);
    }

    @Override
    public boolean transferFile(FileTransfer file, AtomicBoolean cancel, DoubleConsumer progress,
                                BooleanSupplier overwrite) throws Exception {
        return files.transfer(file, cancel, progress, overwrite);
    }

    @Override
    public void cancelTransfer() {
        files.cancel(null);
    }

    @Override
    public void cancelTransfer(AtomicBoolean cancel) {
        files.cancel(cancel);
    }

    @Override
    public void close() {
        ProfileX11 forwarding;
        synchronized (this) {
            session.disconnect();
            forwarding = x11;
            x11 = null;
        }
        if (forwarding != null) forwarding.close();
    }

    /** Captures command output up to a byte limit while allowing the channel to drain. */
    private static final class BoundedOutput extends OutputStream {
        /** Maximum number of output bytes retained. */
        private final int limit;
        /** Captured prefix of the command's output. */
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        /** Whether further output was discarded after reaching the limit. */
        private boolean truncated;

        /**
         * Creates an output collector with the specified byte limit.
         *
         * @param limit maximum number of output bytes retained
         */
        BoundedOutput(int limit) {
            this.limit = limit;
        }

        @Override
        public synchronized void write(int b) {
            if (buffer.size() < limit) buffer.write(b);
            else truncated = true;
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            int count = Math.min(len, limit - buffer.size());
            buffer.write(b, off, count);
            if (count < len) truncated = true;
        }

        @Override
        public synchronized String toString() {
            return buffer.toString(StandardCharsets.UTF_8)
                    + (truncated ? "\n[Output truncated]" : "");
        }
    }
}
