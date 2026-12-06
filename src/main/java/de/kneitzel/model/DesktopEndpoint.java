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
 */
public record DesktopEndpoint(
        String id, String name, DesktopProtocol protocol, String host, int port,
        String sshTargetId, String windowsHost, String username, String domain,
        RdpKeyboardLayout keyboardLayout) {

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
                RdpKeyboardLayout.LEGACY);
    }

    @Override
    public String toString() {
        return name + " (" + protocol + ")";
    }
}
