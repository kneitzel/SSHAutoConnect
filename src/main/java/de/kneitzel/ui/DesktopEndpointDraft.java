package de.kneitzel.ui;

import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.model.DesktopProtocol;
import de.kneitzel.model.RdpKeyboardLayout;

import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Observable editor values kept separate from saved desktop settings. */
@Getter
@Setter
public final class DesktopEndpointDraft {
    /** Endpoint identity retained across edits. */
    private final String id;
    /** Protocol selected when the endpoint was added. */
    private final DesktopProtocol protocol;
    /** Display name entered for the endpoint. */
    private String name;
    /** Address entered for the TCP destination. */
    private String host;
    /** Port text pending conversion and validation. */
    private String port;
    /** Whether the desktop connects through this profile's SSH target. */
    private boolean viaSsh;
    /** Windows identity used for the RDP certificate check. */
    private String windowsHost;
    /** Optional Windows account name. */
    private String username;
    /** Optional Windows domain or computer name. */
    private String domain;
    /** Layout expected by this Windows desktop. */
    private RdpKeyboardLayout keyboardLayout;
    /** Whether committed text is sent as Windows target keys. */
    private boolean rdpTargetKeys;

    /**
     * Creates a draft for an existing endpoint or a new endpoint of the chosen protocol.
     *
     * @param protocol protocol to configure
     * @param saved saved values to copy, or null when adding
     */
    DesktopEndpointDraft(DesktopProtocol protocol, DesktopEndpoint saved) {
        this.protocol = protocol;
        id = saved == null ? UUID.randomUUID().toString() : saved.id();
        name = saved == null ? "" : saved.name();
        host = saved == null ? "" : saved.host();
        port = Integer.toString(saved == null ? protocol.getDefaultPort() : saved.port());
        viaSsh = protocol == DesktopProtocol.VNC || (saved != null && saved.sshTargetId() != null);
        windowsHost = saved == null || saved.windowsHost() == null ? "" : saved.windowsHost();
        username = saved == null || saved.username() == null ? "" : saved.username();
        domain = saved == null || saved.domain() == null ? "" : saved.domain();
        keyboardLayout = saved == null ? RdpKeyboardLayout.LEGACY : saved.keyboardLayout();
        rdpTargetKeys = saved != null && saved.rdpTargetKeys();
    }

    /**
     * Converts the draft to immutable validated settings.
     *
     * @param sshTargetId enabled SSH target's ID, or null
     * @return detached desktop settings
     */
    DesktopEndpoint endpoint(String sshTargetId) {
        int destinationPort;
        try {
            destinationPort = Integer.parseInt(port.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Port must be 1–65535", e);
        }
        if (viaSsh && sshTargetId == null)
            throw new IllegalArgumentException("Enable the profile's SSH target to use this route");
        String identity = windowsHost.isBlank() ? host.strip() : windowsHost.strip();
        return new DesktopEndpoint(id, name.strip(), protocol, host.strip(), destinationPort,
                viaSsh ? sshTargetId : null, protocol == DesktopProtocol.RDP ? identity : null,
                protocol == DesktopProtocol.RDP ? username.strip() : null,
                protocol == DesktopProtocol.RDP ? domain.strip() : null, keyboardLayout,
                protocol == DesktopProtocol.RDP && rdpTargetKeys);
    }
}
