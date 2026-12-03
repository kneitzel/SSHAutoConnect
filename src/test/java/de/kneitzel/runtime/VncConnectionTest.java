package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Regression checks for cancelling Vernacular before the library has an active session. */
class VncConnectionTest {
    /** Initializes the loopback VNC fixture. */
    VncConnectionTest() {}

    /**
     * Cancels a blocked greeting read and closes both the client socket and the forwarding lease.
     *
     * @throws Exception if the connection fixture misses the cleanup deadline
     */
    @Test
    @Timeout(10)
    void cancelClosesTheSocketAndForwardBeforeServerGreeting() throws Exception {
        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setSoTimeout(3000);
            DesktopForward lease =
                    new DesktopForward() {
                        @Override
                        public InetSocketAddress address() {
                            return new InetSocketAddress(
                                    listener.getInetAddress(), listener.getLocalPort());
                        }

                        @Override
                        public void close() throws IOException {
                            listener.close();
                        }
                    };
            try (var connection =
                            new VncConnection(
                                    CompletableFuture.completedFuture(lease),
                                    "test-only",
                                    frame -> fail("No framebuffer should arrive"));
                    var peer = listener.accept()) {
                peer.setSoTimeout(3000);
                connection.close();
                assertEquals(-1, peer.getInputStream().read());
                assertEquals("Disconnected.", connection.completion().get(3, TimeUnit.SECONDS));
                assertTrue(listener.isClosed());
            }
        }
    }

    /**
     * Cancels the pending route request even when its worker will never open a listener.
     *
     * @throws Exception if the connection fixture misses the cleanup deadline
     */
    @Test
    void cancelDoesNotWaitForAnUnopenedForward() throws Exception {
        var route = new CompletableFuture<DesktopForward>();
        try (var connection = new VncConnection(route, "test-only", frame -> fail("Unopened"))) {
            connection.close();
            assertTrue(route.isCancelled());
            assertEquals("Disconnected.", connection.completion().get(3, TimeUnit.SECONDS));
        }
    }
}
