package de.kneitzel.model;

import lombok.Getter;

/** Remote desktop protocol and its standard TCP port. */
public enum DesktopProtocol {
    /** Windows Remote Desktop Protocol. */
    RDP(3389),
    /** Remote Framebuffer protocol. */
    VNC(5900);

    /** Suggested destination port when adding an endpoint. */
    @Getter private final int defaultPort;

    /**
     * Declares the protocol's default endpoint settings.
     * @param defaultPort standard destination port
     */
    DesktopProtocol(int defaultPort) {
        this.defaultPort = defaultPort;
    }
}
