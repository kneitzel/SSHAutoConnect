package de.kneitzel.runtime;

import de.neitzel.weirdx.core.Setup;
import static de.neitzel.weirdx.core.DisplayProtocol.*;
import java.io.*;
import java.nio.*;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.common.SSHPacket;
import net.schmizz.sshj.common.Message;
import net.schmizz.sshj.connection.channel.Channel;
import net.schmizz.sshj.connection.channel.OpenFailException;
import net.schmizz.sshj.connection.channel.direct.Session;

/** One authenticated SSH transport with a bounded set of clients sharing a private display process. */
final class PrivateDisplay implements AutoCloseable {
    /** Proxy authority registered with the remote sshd. */
    private final byte[] proxy = new byte[16];
    /** Independent private authority for the child process. */
    private final byte[] local = new byte[16];
    /** Whether forwarded clients must be admitted with a restricted SECURITY authorization. */
    private final boolean restricted;
    /** Local helper protocol selecting the presentation mode for this transport. */
    private final int version;
    /** Helper-generated authorization used only for the restricted forwarding policy. */
    private byte[] restrictedCookie;
    /** Dedicated child, never shared between transports. */
    private volatile Process helper;
    /** Distinguishes bootstrap from a process ready to accept the first setup. */
    private volatile boolean ready;
    /** Serializes bootstrap and final process cleanup. */
    private final Object startup = new Object();
    /** Fixed launcher group resolved from application packaging. */
    private final Path images;
    /** Publishes display faults independently from the SSH shell. */
    private final java.util.function.Consumer<String> failureStatus;
    /** Framed writes protected by the fair IPC lock. */
    private DataOutputStream toHelper;
    /** Framed responses paired with writes under the same lock. */
    private DataInputStream fromHelper;
    /** One in-flight IPC exchange, FIFO access for waiting client threads. No SSH I/O under this lock. */
    private final ReentrantLock pipe = new ReentrantLock(true);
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
    /** Restricts this display to one transport registration. */
    private boolean registered;

    /** Creates the transport's authorization and defers the helper until an X client arrives. */
    PrivateDisplay(Path images) { this(images, message -> {}); }

    /** Creates a private display and reports helper failures to the owning terminal. */
    PrivateDisplay(Path images, java.util.function.Consumer<String> failureStatus) {
        this(images, failureStatus, false);
    }

    /** Creates a private display with a fixed transport trust policy. */
    PrivateDisplay(Path images, java.util.function.Consumer<String> failureStatus, boolean restricted) {
        this(images, failureStatus, restricted, false);
    }

    /** Creates a display with fixed authorization and local presentation settings. */
    PrivateDisplay(Path images, java.util.function.Consumer<String> failureStatus, boolean restricted,
                   boolean rootless) {
        this.images = images;
        this.failureStatus = failureStatus;
        this.restricted = restricted;
        this.version = rootless ? ROOTLESS_VERSION : VERSION;
        var random = new SecureRandom();
        random.nextBytes(proxy);
        random.nextBytes(local);
        deadlines.setRemoveOnCancelPolicy(true);
    }

    /** Starts at most one helper after a valid setup, joining a concurrent first client. */
    private void ensureStarted() throws IOException {
        synchronized (startup) {
            if (!granted) throw new IOException("Private display closed");
            if (helper != null) return;
            var launcher = new ProcessBuilder(launcher(images).toString());
            launcher.environment().keySet().retainAll(java.util.Set.of("DISPLAY", "XAUTHORITY",
                    "WAYLAND_DISPLAY", "XDG_RUNTIME_DIR", "GDK_SCALE", "HOME", "SystemRoot"));
            try {
                helper = launcher.redirectError(ProcessBuilder.Redirect.INHERIT).start();
                toHelper = new DataOutputStream(helper.getOutputStream());
                fromHelper = new DataInputStream(helper.getInputStream());
                var expiry = killOnTimeout();
                try {
                    toHelper.writeInt(version);
                    synchronized (this) {
                        if (closed) throw new IOException("Private display closed");
                        toHelper.write(local);
                    }
                    toHelper.flush();
                    if (fromHelper.readInt() != version) throw new IOException("Unexpected display greeting");
                } finally {
                    expiry.cancel(false);
                }
                byte[] authorization = restricted ? generateRestrictedAuthorization() : null;
                synchronized (this) {
                    if (!granted) {
                        if (authorization != null) Arrays.fill(authorization, (byte) 0);
                        throw new IOException("Private display closed");
                    }
                    restrictedCookie = authorization;
                    ready = true;
                }
                helper.onExit().thenRun(() -> {
                    if (!closed) {
                        revoke();
                        failureStatus.accept("WeirdX helper stopped. This SSH shell remains available.");
                    }
                });
            } catch (IOException | RuntimeException failure) {
                if (helper != null) helper.destroyForcibly();
                revoke();
                if (!closed) failureStatus.accept(restricted
                        ? "WeirdX could not establish an untrusted authorization. This SSH shell remains available."
                        : "WeirdX helper could not start. Check the installed helper image.");
                throw failure;
            }
        }
    }

    /** Uses a private control setup to mint the cookie for all forwarded untrusted clients. */
    private byte[] generateRestrictedAuthorization() throws IOException {
        int control = CLIENTS;
        byte[] setup = ByteBuffer.allocate(Setup.SIZE).put((byte) 'B').putShort(2, (short) 11)
                .putShort(6, (short) 18).putShort(8, (short) 16)
                .put(12, "MIT-MAGIC-COOKIE-1".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                .array();
        synchronized (this) {
            if (!granted) throw new IOException("Private display closed");
            Setup.replaceCookie(setup, local);
        }
        try {
            exchange(control, OPEN, setup);
        } finally {
            Arrays.fill(setup, (byte) 0);
        }
        try {
            var discovery = ByteBuffer.allocate(16).put(0, (byte) 98).putShort(2, (short) 4)
                    .putShort(4, (short) 8)
                    .put(8, "SECURITY".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            var extension = securityReply(control, discovery, 32);
            int opcode = Byte.toUnsignedInt(extension.get(9));
            if (extension.get(8) != 1 || opcode < 128) throw new IOException("Helper lacks X11 SECURITY");
            var query = ByteBuffer.allocate(8).put(0, (byte) opcode).putShort(2, (short) 2)
                    .putShort(4, (short) 1);
            var version = securityReply(control, query, 32);
            if (version.getShort(8) != 1 || version.getShort(10) != 0)
                throw new IOException("Unsupported helper X11 SECURITY version");
            var request = ByteBuffer.allocate(40).put(0, (byte) opcode).put(1, (byte) 1)
                    .putShort(2, (short) 10).putShort(4, (short) 18)
                    .putInt(8, 3).put(12, "MIT-MAGIC-COOKIE-1".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                    .putInt(32, 0).putInt(36, 1);
            var generated = securityReply(control, request, 48);
            try {
                if (generated.getShort(12) != 16 || generated.getInt(8) == 0)
                    throw new IOException("Invalid helper authorization");
                return Arrays.copyOfRange(generated.array(), 32, 48);
            } finally {
                Arrays.fill(generated.array(), (byte) 0);
            }
        } finally {
            exchange(control, CLOSE, new byte[0]);
        }
    }

    /** Checks the fixed reply format from the isolated helper's control connection. */
    private ByteBuffer securityReply(int slot, ByteBuffer request, int expected) throws IOException {
        byte[] response = exchange(slot, REQUEST, request.array());
        if (response.length != expected || response[0] != 1) {
            Arrays.fill(response, (byte) 0);
            throw new IOException("Helper rejected X11 SECURITY setup");
        }
        return ByteBuffer.wrap(response);
    }

    /** Resolves the installed launcher from the application-owned package root. */
    static Path launcher(Path images) {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String binary = os.startsWith("mac") ? "WeirdXHelper.app/Contents/MacOS/WeirdXHelper"
                : os.startsWith("win") ? "WeirdXHelper/WeirdXHelper.exe" : "WeirdXHelper/bin/WeirdXHelper";
        return images.resolve(binary).toAbsolutePath();
    }

    /** Installs this transport's listener and enables admission after x11-req succeeds. */
    void negotiate(SSHClient ssh, Session session) throws IOException {
        synchronized (this) {
            if (closed || registered) throw new IOException("Display unavailable");
            registered = true;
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
        }
        session.reqX11Forwarding("MIT-MAGIC-COOKIE-1", HexFormat.of().formatHex(proxy), 0);
        synchronized (this) {
            if (closed) throw new IOException("Display has stopped");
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

    /** Runs on SSHJ's per-channel callback thread. No SSH stream operations on the helper loop. */
    private void handle(SSHClient ssh, Channel.Forwarded channel) throws IOException {
        int slot = acquire();
        if (slot == 0) {
            refuse(ssh, channel);
            return;
        }
        boolean opened = false;
        boolean confirmed = false;
        Thread events = null;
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
                var deadline = interruptOnTimeout();
                try {
                    setup = Setup.read(in);
                    synchronized (this) {
                        if (!granted || ((restricted || !ready) && !Setup.usesCookie(setup, proxy))) {
                            Arrays.fill(setup, (byte) 0);
                            throw new IOException("X11 setup rejected");
                        }
                    }
                } finally {
                    deadline.cancel(false);
                }
            } catch (IOException invalid) {
                rejected.incrementAndGet();
                return;
            } finally {
                setups.release();
            }
            var order = Setup.order(setup[0]);
            var out = channel.getOutputStream();
            try {
                ensureStarted();
                synchronized (this) {
                    if (!granted) return;
                    if (Setup.usesCookie(setup, proxy)) {
                        if (restricted && restrictedCookie == null) return;
                        Setup.replaceCookie(setup, restricted ? restrictedCookie : local);
                    }
                }
                byte[] response;
                try {
                    response = exchange(slot, OPEN, setup);
                } catch (IOException denied) {
                    rejected.incrementAndGet();
                    return;
                }
                opened = true;
                deliver(out, response);
            } finally {
                Arrays.fill(setup, (byte) 0);
            }
            Object deliveryOrder = new Object();
            Thread reader = Thread.currentThread();
            events = Thread.ofVirtual().name("X11 events").start(() -> {
                try {
                    while (granted) {
                        Thread.sleep(25);
                        synchronized (deliveryOrder) {
                            deliver(out, exchange(slot, EVENTS, new byte[0]));
                        }
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                } catch (IOException failure) {
                    reader.interrupt();
                }
            });
            while (granted) {
                int opcode = in.read(); // Idle clients own only their slot.
                if (opcode < 0) break;
                var deadline = interruptOnTimeout();
                byte[] request;
                try {
                    byte[] header = {(byte) opcode, 0, 0, 0};
                    in.readFully(header, 1, 3);
                    int size = 4 * Short.toUnsignedInt(ByteBuffer.wrap(header).order(order).getShort(2));
                    if (size < 4 || size > FRAME_BYTES) throw new IOException("Invalid request length");
                    request = Arrays.copyOf(header, size);
                    in.readFully(request, 4, size - 4);
                } finally {
                    deadline.cancel(false);
                }
                synchronized (deliveryOrder) { deliver(out, exchange(slot, REQUEST, request)); }
            }
        } finally {
            if (events != null) {
                events.interrupt();
                // Do not recycle this slot while its event writer can still reach it.
                while (events.isAlive()) {
                    try { events.join(); } catch (InterruptedException stopped) { events.interrupt(); }
                }
            }
            Thread.interrupted(); // A timed-out SSH read must still release its display state.
            try {
                if (opened && granted) exchange(slot, CLOSE, new byte[0]);
            } finally {
                try { if (confirmed) channel.close(); }
                finally { synchronized (this) { owners[slot] = null; } }
            }
        }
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

    /** Writes a bounded reply outside the IPC lock, applying backpressure to this client only. */
    private void deliver(OutputStream out, byte[] response) throws IOException {
        if (response.length == 0) return;
        var deadline = interruptOnTimeout();
        try {
            out.write(response);
            out.flush();
        } finally {
            deadline.cancel(false);
        }
    }

    /** An unresponsive child invalidates only this transport's display. */
    private ScheduledFuture<?> killOnTimeout() {
        return deadlines.schedule(helper::destroyForcibly, TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** SSHJ's input wait and remote-window wait honor interruption. */
    private ScheduledFuture<?> interruptOnTimeout() {
        return deadlines.schedule(Thread.currentThread()::interrupt, TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Drains a single bounded pipe transaction before another client is scheduled. */
    private byte[] exchange(int slot, int type, byte[] frame) throws IOException {
        pipe.lock();
        try {
            if (!granted) throw new IOException("Display closed");
            var expiry = killOnTimeout();
            try {
                toHelper.writeByte(type);
                toHelper.writeByte(slot);
                toHelper.writeInt(frame.length);
                toHelper.write(frame);
                toHelper.flush();
                int size = fromHelper.readInt();
                if (size == REJECTED) throw new IOException("Display rejected client frame");
                if (size < 0 || size > FRAME_BYTES) {
                    helper.destroyForcibly();
                    throw new IOException("Invalid display reply");
                }
                byte[] response = new byte[size];
                fromHelper.readFully(response);
                return response;
            } finally {
                expiry.cancel(false);
            }
        } finally {
            pipe.unlock();
        }
    }

    /** Process identifier for OS-level qualification. */
    long pid() { return helper == null ? 0 : helper.pid(); }

    /** Stops admission and wakes active clients, including clients waiting on an SSH window. */
    private synchronized void revoke() {
        granted = false;
        Arrays.fill(proxy, (byte) 0);
        Arrays.fill(local, (byte) 0);
        if (restrictedCookie != null) Arrays.fill(restrictedCookie, (byte) 0);
        for (Thread owner : owners) if (owner != null) owner.interrupt();
    }

    /** Revokes the channels, closes the bootstrap pipe, bounds shutdown and reaps the child. */
    @Override public void close() throws IOException {
        synchronized (this) {
            if (closed) return;
            closed = true;
            revoke();
            // Keep the rejecting callback until its dedicated SSH transport closes.
        }
        Process starting = helper;
        if (starting != null && !ready) starting.destroyForcibly();
        synchronized (startup) {
            if (helper == null) {
                deadlines.shutdownNow();
                return;
            }
            var expiry = killOnTimeout();
            try {
                try {
                    toHelper.close();
                } catch (IOException closedPipe) {
                    if (helper.isAlive()) throw closedPipe;
                }
            } finally {
                try {
                    if (helper.onExit().completeOnTimeout(null, 2, TimeUnit.SECONDS).join() == null) {
                        helper.destroyForcibly();
                        if (helper.onExit().completeOnTimeout(null, 3, TimeUnit.SECONDS).join() == null)
                            throw new IOException("Display failed to exit");
                    }
                } finally {
                    expiry.cancel(false);
                    deadlines.shutdownNow();
                    fromHelper.close();
                }
            }
        }
    }
}
