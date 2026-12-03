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
 */
public record DesktopEndpoint(
        String id, String name, DesktopProtocol protocol, String host, int port,
        String sshTargetId, String windowsHost, String username, String domain) {

    @Override
    public String toString() {
        return name + " (" + protocol + ")";
    }
}
