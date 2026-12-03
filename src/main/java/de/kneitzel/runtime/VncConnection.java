package de.kneitzel.runtime;

import com.shinyhut.vernacular.client.VernacularClient;
import com.shinyhut.vernacular.client.VernacularConfig;
import com.shinyhut.vernacular.client.exceptions.*;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Owns a Vernacular connection, its application socket, and one SSH forwarding lease. */
public final class VncConnection implements AutoCloseable {
    /** Operation waiting to supply this connection's SSH listener. */
    private final CompletableFuture<DesktopForward> opening;

    /** One-use VNC password held until the library requests it. */
    private final AtomicReference<String> password;

    /** Reader callback that receives complete, detached snapshots. */
    private final Consumer<Frame> frames;

    /** Socket published before connecting so cancellation can interrupt any network operation. */
    private final Socket socket = new Socket();

    /** First protocol failure reported by Vernacular. */
    private final AtomicReference<VncException> failure = new AtomicReference<>();

    /** Serializes app input without blocking the JavaFX thread. */
    private final ArrayDeque<Consumer<VernacularClient>> input = new ArrayDeque<>();

    /** Whether the caller cancelled or disconnected. */
    private final AtomicBoolean closed = new AtomicBoolean();

    /** First complete frame arrived, ending the opening timeout. */
    private final AtomicBoolean receivedFrame = new AtomicBoolean();

    /** Completes after the engine, socket and forward are released. */
    private final CompletableFuture<String> completion;

    /**
     * Starts one VNC attempt on a background worker.
     *
     * @param opening SSH forwarding operation specific to this attempt
     * @param password transient VNC password
     * @param frames receives stable full-frame snapshots off the FX thread
     */
    public VncConnection(
            CompletableFuture<DesktopForward> opening, String password, Consumer<Frame> frames) {
        this.opening = opening;
        this.password = new AtomicReference<>(password);
        this.frames = frames;
        completion = CompletableFuture.supplyAsync(this::run, Thread::startVirtualThread);
    }

    /**
     * Snapshot copied before Vernacular's reader can change its reusable framebuffer.
     *
     * @param width remote desktop width
     * @param height remote desktop height
     * @param argb pixels in row-major order, owned by the recipient
     */
    public record Frame(int width, int height, int[] argb) {}

    /**
     * Observes the connection's final outcome without exposing its owned future.
     * @return completion with the final status after all connection resources close
     */
    public CompletableFuture<String> completion() {
        return completion.copy();
    }

    /**
     * Enqueues a physical or synthesized key transition.
     *
     * @param keysym X11 keysym used by RFB
     * @param pressed whether to press or release the key
     */
    public void key(int keysym, boolean pressed) {
        submit(client -> client.updateKey(keysym, pressed));
    }

    /**
     * Enqueues a committed character without holding a key between local events.
     *
     * @param keysym X11 keysym for the character
     */
    public void type(int keysym) {
        submit(client -> client.type(keysym));
    }

    /**
     * Enqueues remote pointer motion, replacing an adjacent unsent move.
     *
     * @param x remote horizontal position
     * @param y remote vertical position
     */
    public void move(int x, int y) {
        submit(new Motion(x, y));
    }

    /**
     * Enqueues a button transition after any pending pointer move.
     *
     * @param button RFB button number
     * @param pressed whether to press or release the button
     */
    public void button(int button, boolean pressed) {
        submit(client -> client.updateMouseButton(button, pressed));
    }

    /**
     * Enqueues a wheel click or several consecutive wheel clicks.
     *
     * @param button RFB scroll button
     * @param count number of wheel detents
     */
    public void scroll(int button, int count) {
        submit(
                client -> {
                    for (int i = 0; i < count; i++) client.click(button);
                });
    }

    /**
     * Adds input in order while preserving transitions at the boundaries of pointer movement.
     *
     * @param event input delivery on the connection worker
     */
    private void submit(Consumer<VernacularClient> event) {
        synchronized (input) {
            if (closed.get() || failure.get() != null) return;
            if (event instanceof Motion && input.peekLast() instanceof Motion) input.removeLast();
            input.addLast(event);
            input.notifyAll();
        }
    }

    /**
     * Establishes the routed VNC connection and runs the input queue until retirement.
     *
     * @return diagnostic for the finished attempt
     */
    private String run() {
        try (DesktopForward lease = opening.join()) {
            if (closed.get()) return "Disconnected.";
            try {
                socket.connect(lease.address(), 5000);
                socket.setSoTimeout(15000);
            } catch (IOException e) {
                return closed.get()
                        ? "Disconnected."
                        : "Could not reach the VNC server through SSH.";
            }

            var config = new VernacularConfig();
            config.setEnableExtendedClipboard(false);
            config.setEnableExtendedDesktopSize(true);
            config.setUseLocalMousePointer(true);
            config.setPasswordSupplier(() -> password.getAndSet(null));
            config.setErrorListener(
                    error -> {
                        failure.compareAndSet(null, error);
                        wakeInput();
                    });
            config.setScreenUpdateListener(
                    image -> {
                        if (closed.get() || failure.get() != null) return;
                        if (receivedFrame.compareAndSet(false, true)) {
                            try {
                                socket.setSoTimeout(0);
                            } catch (IOException e) {
                                if (!closed.get()) throw new CompletionException(e);
                                return;
                            }
                        }
                        frames.accept(
                                new Frame(
                                        image.getWidth(),
                                        image.getHeight(),
                                        image.getBuffer().clone()));
                    });
            VernacularClient client = new VernacularClient(config);
            try {
                client.start(socket);
                password.set(null);
                if (client.isRunning()) sendInput(client);
            } finally {
                closeSocket();
                client.stop();
            }
            return outcome();
        } catch (CancellationException | CompletionException e) {
            return closed.get() ? "Disconnected." : "Could not open the SSH forward.";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "VNC connection interrupted.";
        } catch (IOException e) {
            throw new CompletionException("Could not release the VNC forward", e);
        } finally {
            password.set(null);
            closeSocket();
        }
    }

    /**
     * Sends queued input from only this worker while the session is healthy.
     *
     * @param client connected protocol engine
     * @throws InterruptedException if the worker was interrupted while awaiting input
     */
    private void sendInput(VernacularClient client) throws InterruptedException {
        while (true) {
            Consumer<VernacularClient> event;
            synchronized (input) {
                while (input.isEmpty() && !closed.get() && failure.get() == null) input.wait();
                if (closed.get() || failure.get() != null) return;
                event = input.removeFirst();
            }
            event.accept(client);
        }
    }

    /**
     * Maps VNC shutdown and protocol errors to a desktop status.
     * @return terminal status based on the first failure exposed by the engine
     */
    private String outcome() {
        if (closed.get()) return "Disconnected.";
        return switch (failure.get()) {
            case AuthenticationFailedException ignored -> "VNC password rejected.";
            case AuthenticationRequiredException ignored ->
                    "The VNC server requires authentication.";
            case NoSupportedSecurityTypesException ignored ->
                    "Unsupported VNC security mode. Configure the server for VncAuth over SSH.";
            case SecurityTypeFailedException ignored ->
                    "VNC security negotiation failed. Check the server's authentication settings.";
            case UnsupportedProtocolVersionException ignored -> "Unsupported VNC protocol version.";
            case UnsupportedEncodingException ignored ->
                    "The server sent an unsupported VNC encoding.";
            case null, default -> {
                var error = failure.get();
                if (error != null && error.getCause() instanceof SocketTimeoutException)
                    yield "Timed out waiting for the VNC server.";
                yield receivedFrame.get()
                        ? "VNC connection to the server ended."
                        : "VNC negotiation did not complete. Check the SSH route and server.";
            }
        };
    }

    /** Wakes a worker waiting for either input or a terminal failure. */
    private void wakeInput() {
        synchronized (input) {
            input.clear();
            input.notifyAll();
        }
    }

    /** Cancels the attempt and interrupts blocked socket I/O off the calling thread. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            password.set(null);
            opening.cancel(false);
            wakeInput();
            Thread.startVirtualThread(this::closeSocket);
        }
    }

    /** Closes the socket even if Vernacular never finished constructing a session. */
    private void closeSocket() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // The socket may already have been closed by Vernacular.
        }
    }

    /**
     * A pending move may be replaced by the next move until a button or keyboard event intervenes.
     *
     * @param x remote horizontal position
     * @param y remote vertical position
     */
    private record Motion(int x, int y) implements Consumer<VernacularClient> {
        @Override
        public void accept(VernacularClient client) {
            client.moveMouse(x, y);
        }
    }
}
