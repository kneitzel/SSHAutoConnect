package de.kneitzel.model;

/**
 * Persisted desktop settings that also serve as an immutable session snapshot.
 *
 * @param id stable identity of the endpoint
 * @param name display name within its profile
 * @param protocol desktop protocol
 * @param host destination address as reached from the client or SSH server
 * @param port destination TCP port
 * @param sshTargetId owning profile's SSH target ID, or null for a direct connection
 * @param windowsHost RDP server identity used for certificate and authentication checks
 * @param username optional RDP account name
 * @param domain optional RDP domain or Windows computer name
 * @param keyboardLayout Windows keyboard layout, or the previous behavior for VNC
 * @param rdpTargetKeys whether RDP text uses target-layout keys even when Unicode is negotiated
 */
public record DesktopEndpoint(
        String id, String name, DesktopProtocol protocol, String host, int port,
        String sshTargetId, String windowsHost, String username, String domain,
        RdpKeyboardLayout keyboardLayout, boolean rdpTargetKeys) {

    /**
     * Creates an endpoint using the previous behavior for keyboard layout selection.
     *
     * @param id stable identity of the endpoint
     * @param name display name within its profile
     * @param protocol desktop protocol
     * @param host destination address as reached from the client or SSH server
     * @param port destination TCP port
     * @param sshTargetId owning profile's SSH target ID, or null for a direct connection
     * @param windowsHost RDP server identity used for certificate and authentication checks
     * @param username optional RDP account name
     * @param domain optional RDP domain or Windows computer name
     */
    public DesktopEndpoint(
            String id, String name, DesktopProtocol protocol, String host, int port,
            String sshTargetId, String windowsHost, String username, String domain) {
        this(id, name, protocol, host, port, sshTargetId, windowsHost, username, domain,
                RdpKeyboardLayout.LEGACY, false);
    }

    /**
     * Creates an endpoint that uses the negotiated RDP text capability.
     * @param id stable identity of the endpoint
     * @param name display name within its profile
     * @param protocol desktop protocol
     * @param host destination address as reached from the client or SSH server
     * @param port destination TCP port
     * @param sshTargetId owning profile's SSH target ID, or null for a direct connection
     * @param windowsHost RDP server identity used for certificate and authentication checks
     * @param username optional RDP account name
     * @param domain optional RDP domain or Windows computer name
     * @param keyboardLayout Windows keyboard layout, or the previous behavior for VNC
     */
    public DesktopEndpoint(
            String id, String name, DesktopProtocol protocol, String host, int port,
            String sshTargetId, String windowsHost, String username, String domain,
            RdpKeyboardLayout keyboardLayout) {
        this(id, name, protocol, host, port, sshTargetId, windowsHost, username, domain,
                keyboardLayout, false);
    }

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return name + " (" + protocol + ")";
    }
}
