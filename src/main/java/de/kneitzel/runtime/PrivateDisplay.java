package de.kneitzel.runtime;

import java.io.*;
import java.nio.*;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.common.SSHPacket;
import net.schmizz.sshj.common.Message;
import net.schmizz.sshj.connection.channel.Channel;
import net.schmizz.sshj.connection.channel.OpenFailException;
import net.schmizz.sshj.connection.channel.direct.Session;

/** One authenticated SSH transport with a bounded set of clients sharing a private display process. */
final class PrivateDisplay implements AutoCloseable {
    /** Display admission and I/O limits, independent of the selected server. */
    private static final int CLIENTS = 8, SETUPS = 2, TIMEOUT_SECONDS = 5;

    /** Standard X11 connection setup fields for MIT-MAGIC-COOKIE-1. */
    private static final byte[] AUTHENTICATION = LocalX11Server.AUTHENTICATION.getBytes(StandardCharsets.US_ASCII);
    private static final int HEADER_SIZE = 12, AUTHENTICATION_SIZE = 20, COOKIE_SIZE = 16;

    /** Proxy authority registered with the remote sshd. */
    private final byte[] proxy = new byte[COOKIE_SIZE];
    /** Independent private authority for the child process. */
    private final byte[] local = new byte[COOKIE_SIZE];
    /** Whether forwarded clients must be admitted with a restricted SECURITY authorization. */
    private final boolean restricted;
    /** Whether the display presents one native window per top-level X11 window. */
    private final boolean rootless;
    /** Keyboard settings captured before opening this transport. */
    private final X11Keyboard keyboard;
    /** Dedicated server, never shared between transports. */
    private volatile LocalX11Server server;
    /** Whether the server has accepted a local connection. */
    private volatile boolean ready;
    /** Serializes bootstrap and final process cleanup. */
    private final Object startup = new Object();
    /** Separately installed local server launcher. */
    private final Path launcher;
    /** Publishes display faults independently from the SSH shell. */
    private final java.util.function.Consumer<String> failureStatus;
    /** Bounded candidate set, including client threads still authenticating. Slot zero is reserved. */
    private final Thread[] owners = new Thread[CLIENTS + 1];
    /** Limits concurrently waiting unauthenticated channels. */
    private final Semaphore setups = new Semaphore(SETUPS);
    /** Display-owned deadlines, with cancelled actions removed immediately. */
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("X11 deadlines").factory());
    /** Count of setup rejections, without client data. */
    final AtomicInteger rejected = new AtomicInteger();
    /** Admission is active only after successful negotiation. */
    private volatile boolean granted;
    /** Guards idempotent terminal shutdown. */
    private volatile boolean closed;
    /** Prevents reusing a corrupted or terminated helper and its revoked cookie. */
    private volatile boolean unavailable;
    /** Restricts this display to one transport registration. */
    private boolean registered;

    /**
     * Creates per-session authorizations and defers the server until an X client arrives.
     * @param launcher separately installed WeirdX executable
     * @param failureStatus receives display failures for the SSH tab
     * @param restricted whether the startup authorization is restricted
     * @param rootless whether managed X windows get separate native stages
     * @param keyboard snapshot of this integrated display's keyboard settings
     */
    PrivateDisplay(Path launcher, java.util.function.Consumer<String> failureStatus, boolean restricted,
                   boolean rootless, X11Keyboard keyboard) {
        this.launcher = launcher;
        this.failureStatus = failureStatus;
        this.restricted = restricted;
        this.rootless = rootless;
        this.keyboard = keyboard;
        var random = new SecureRandom();
        random.nextBytes(proxy);
        random.nextBytes(local);
        deadlines.setRemoveOnCancelPolicy(true);
    }

    /**
     * Checks that an eagerly started helper remained available through SSH authentication.
     * @return whether the private display listener can serve new terminal channels
     */
    boolean active() {
        var current = server;
        return ready && !unavailable && !closed && current != null && current.process().isAlive();
    }

    /**
     * Starts the helper at profile connection time and checks that it accepts a socket connection.
     * @throws IOException if the optional helper cannot launch or become ready
     */
    void prepare() throws IOException {
        try (var socket = connectToHelper(false)) {
            // Reaching the socket proves local readiness before a remote client is admitted.
        }
    }

    /**
     * Starts the helper if needed and opens one stream for the caller.
     * @param requireGrant whether this stream carries a forwarded client
     * @return connected private X11 stream
     * @throws IOException if startup or connection fails
     */
    private SocketChannel connectToHelper(boolean requireGrant) throws IOException {
        synchronized (startup) {
            if (closed || unavailable || (requireGrant && !granted)) throw new IOException("Display unavailable");
            if (server != null) return server.connect();
            try {
                synchronized (this) {
                    if (closed) throw new IOException("Display closed");
                    server = LocalX11Server.start(launcher, local, restricted, rootless, keyboard);
                }
                SocketChannel socket = server.connect();
                ready = true;
                server.process().onExit().thenRun(() -> {
                    if (!closed) {
                        unavailable = true;
                        revoke();
                        failureStatus.accept("WeirdX server stopped. This SSH shell remains available.");
                    }
                });
                return socket;
            } catch (IOException | RuntimeException failure) {
                if (server != null) {
                    try { server.close(); }
                    catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                    server = null;
                }
                if (!closed) {
                    unavailable = true;
                    revoke();
                    failureStatus.accept(failure instanceof LocalX11Server.UnsupportedKeyboardException
                            ? failure.getMessage() + " SSH shell available."
                            : "Could not start the optional WeirdX server. Check its installation.");
                }
                throw failure;
            }
        }
    }

    /**
     * Registers the transport handler once and requests X11 forwarding for this shell channel.
     * @param ssh authenticated owner of all forwarded X11 streams
     * @param session shell channel on which to send the X11 forwarding request
     * @throws IOException if the display closes or the server refuses forwarding
     */
    void negotiate(SSHClient ssh, Session session) throws IOException {
        synchronized (this) {
            if (closed || unavailable) throw new IOException("Display unavailable");
            if (!registered) {
                ssh.registerX11Forwarder(channel -> {
                    try {
                        handle(ssh, channel);
                    } catch (IOException failure) {
                        // Admission and teardown own the SSH OPEN/CLOSE handshake. Propagating a
                        // post-close error here makes SSHJ send a second OPEN_FAILURE.
                        System.getLogger(PrivateDisplay.class.getName()).log(System.Logger.Level.DEBUG,
                                "X11 channel ended ({0})", failure.getClass().getSimpleName());
                    }
                });
                registered = true;
            }
        }
        session.reqX11Forwarding(LocalX11Server.AUTHENTICATION, HexFormat.of().formatHex(proxy), 0);
        synchronized (this) {
            if (closed || unavailable) throw new IOException("Display has stopped");
            granted = true;
        }
    }

    /** Reserves a channel before reading untrusted setup bytes. */
    private synchronized int acquire() {
        if (!granted) return 0;
        for (int slot = 1; slot <= CLIENTS; slot++) {
            if (owners[slot] == null) {
                owners[slot] = Thread.currentThread();
                return slot;
            }
        }
        return 0;
    }

    /** Relays one stream while owning its SSH setup, socket and final channel cleanup. */
    private void handle(SSHClient ssh, Channel.Forwarded channel) throws IOException {
        int slot = acquire();
        if (slot == 0) {
            refuse(ssh, channel);
            return;
        }
        boolean confirmed = false;
        try {
            if (!setups.tryAcquire()) {
                refuse(ssh, channel);
                return;
            }
            var in = new DataInputStream(channel.getInputStream());
            byte[] setup;
            try {
                channel.setAutoExpand(false);
                channel.confirm();
                confirmed = true;
                setup = readSetup(in);
            } catch (IOException invalid) {
                rejected.incrementAndGet();
                return;
            } finally {
                setups.release();
            }
            try {
                relay(channel, in, setup);
            } finally {
                Arrays.fill(setup, (byte) 0);
            }
        } finally {
            Thread.interrupted(); // SSHJ must still send CLOSE after a timed-out transfer.
            try { if (confirmed) channel.close(); }
            finally { synchronized (this) { owners[slot] = null; } }
        }
    }

    /** Reads the bounded X11 setup and checks authorization before starting the server. */
    private byte[] readSetup(DataInputStream in) throws IOException {
        var timeout = interruptOnTimeout(Thread.currentThread());
        int credential = HEADER_SIZE + AUTHENTICATION_SIZE;
        var message = new byte[credential + COOKIE_SIZE];
        try {
            in.readFully(message, 0, HEADER_SIZE);
            var header = ByteBuffer.wrap(message).order(byteOrder(message[0]));
            if (header.getShort(2) != 11 || header.getShort(4) != 0
                    || header.getShort(6) != AUTHENTICATION.length || header.getShort(8) != COOKIE_SIZE)
                throw new IOException("Unsupported X11 setup");
            in.readFully(message, HEADER_SIZE, message.length - HEADER_SIZE);
            if (!Arrays.equals(message, HEADER_SIZE, HEADER_SIZE + AUTHENTICATION.length,
                    AUTHENTICATION, 0, AUTHENTICATION.length)) throw new IOException("Unsupported X11 authorization");
            synchronized (this) {
                if (!granted) throw new IOException("Display closed");
                byte[] candidate = Arrays.copyOfRange(message, credential, message.length);
                try {
                    if (MessageDigest.isEqual(proxy, candidate))
                        System.arraycopy(local, 0, message, credential, COOKIE_SIZE);
                    else if (restricted || !ready)
                        throw new IOException("X11 proxy authorization rejected");
                    // A running trusted display can also admit its own generated SECURITY cookies.
                } finally {
                    Arrays.fill(candidate, (byte) 0);
                }
            }
            return message;
        } catch (IOException failure) {
            Arrays.fill(message, (byte) 0);
            throw failure;
        } finally {
            timeout.cancel(false);
        }
    }

    /** Interprets an X11 setup byte-order marker. */
    private static ByteOrder byteOrder(byte marker) throws IOException {
        return switch (marker) {
            case 'B' -> ByteOrder.BIG_ENDIAN;
            case 'l' -> ByteOrder.LITTLE_ENDIAN;
            default -> throw new IOException("Invalid X11 byte order");
        };
    }

    /** Forwards the server's setup response, then streams ordinary bytes in both directions. */
    private void relay(Channel.Forwarded channel, InputStream sshInput, byte[] setup) throws IOException {
        Thread down = null;
        try (var socket = connectToHelper(true)) {
            var localInput = new DataInputStream(Channels.newInputStream(socket));
            var sshOutput = channel.getOutputStream();
            var owner = Thread.currentThread();
            if (!forwardSetup(socket, localInput, sshOutput, setup)) return;
            down = Thread.ofVirtual().name("X11 server to SSH").start(() -> copyReplies(localInput, sshOutput, owner));
            var data = new byte[8192];
            int size;
            while (granted && (size = sshInput.read(data)) != -1) {
                var timeout = interruptOnTimeout(owner);
                try { write(socket, ByteBuffer.wrap(data, 0, size)); }
                finally { timeout.cancel(false); }
            }
        } finally {
            if (down != null) {
                down.interrupt();
                while (down.isAlive()) {
                    try { down.join(); }
                    catch (InterruptedException stopped) { down.interrupt(); }
                }
            }
        }
    }

    /** Reads a bounded setup reply before starting the streaming relay. */
    private boolean forwardSetup(SocketChannel socket, DataInputStream in, OutputStream out, byte[] setup)
            throws IOException {
        var timeout = interruptOnTimeout(Thread.currentThread());
        try {
            try { write(socket, ByteBuffer.wrap(setup)); }
            finally { Arrays.fill(setup, HEADER_SIZE, setup.length, (byte) 0); }
            byte[] header = new byte[8];
            in.readFully(header);
            int words = Short.toUnsignedInt(ByteBuffer.wrap(header).order(byteOrder(setup[0])).getShort(6));
            if (words > 16384) throw new IOException("X11 setup response too large");
            byte[] body = new byte[words * 4];
            in.readFully(body);
            boolean accepted = header[0] == 1;
            if (!accepted) rejected.incrementAndGet();
            out.write(header);
            out.write(body);
            out.flush();
            return accepted;
        } finally {
            timeout.cancel(false);
        }
    }

    /** Forwards server replies and spontaneous events without modifying X11 packets. */
    private void copyReplies(InputStream in, OutputStream out, Thread owner) {
        try {
            var data = new byte[8192];
            int size;
            while ((size = in.read(data)) != -1) {
                var timeout = interruptOnTimeout(Thread.currentThread());
                try { out.write(data, 0, size); out.flush(); }
                finally { timeout.cancel(false); }
            }
        } catch (IOException disconnected) {
            // Releasing either peer ends this forwarding stream.
        } finally {
            owner.interrupt();
        }
    }

    /** Writes directly to the channel so simultaneous stream reads can proceed. */
    private static void write(SocketChannel socket, ByteBuffer buffer) throws IOException {
        while (buffer.hasRemaining()) socket.write(buffer);
    }

    /** Declines requests beyond this display's admission budgets. */
    private static void refuse(SSHClient ssh, Channel.Forwarded channel) throws IOException {
        // SSHJ 0.41.2 omits the language string in Forwarded.reject(). OpenSSH
        // requires all RFC 4254 §5.1 fields to keep the other channels alive.
        ssh.getTransport().write(new SSHPacket(Message.CHANNEL_OPEN_FAILURE)
                .putUInt32FromInt(channel.getRecipient())
                .putUInt32(OpenFailException.Reason.ADMINISTRATIVELY_PROHIBITED.getCode())
                .putString("Display unavailable").putString(""));
    }

    /** Interrupts incomplete I/O without giving idle clients a deadline. */
    private synchronized ScheduledFuture<?> interruptOnTimeout(Thread owner) throws IOException {
        if (closed) throw new IOException("Display closed");
        return deadlines.schedule(owner::interrupt, TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Process identifier for OS-level verification. */
    long pid() { return server == null ? 0 : server.process().pid(); }

    /** Revokes authorization and wakes active clients, including SSH window waits. */
    private synchronized void revoke() {
        granted = false;
        Arrays.fill(proxy, (byte) 0);
        Arrays.fill(local, (byte) 0);
        for (Thread owner : owners) if (owner != null && owner != Thread.currentThread()) owner.interrupt();
    }

    /** Reaps this tab's display process and releases the deadlines. */
    @Override public void close() throws IOException {
        synchronized (this) {
            if (closed) return;
            closed = true;
            revoke();
        }
        try {
            synchronized (startup) {
                if (server != null) server.close();
            }
        } finally {
            deadlines.shutdown();
        }
    }
}
