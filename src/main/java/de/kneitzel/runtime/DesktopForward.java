package de.kneitzel.runtime;

import java.io.IOException;
import java.net.InetSocketAddress;

/** A loopback listener leased to one desktop connection attempt. */
public interface DesktopForward extends AutoCloseable {
    /**
     * Locates the listener owned by the desktop attempt.
     * @return address the desktop client should connect to
     */
    InetSocketAddress address();

    /**
     * Releases the listener. The desktop client owns and closes its established socket separately.
     *
     * @throws IOException if a live transport fails to remove the forwarding
     */
    @Override
    void close() throws IOException;
}
