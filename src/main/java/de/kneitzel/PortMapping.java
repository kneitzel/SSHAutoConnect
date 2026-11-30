package de.kneitzel;

import de.kneitzel.model.CommandAssignment;

import lombok.Getter;
import lombok.Setter;

import java.util.*;

/** Defines a loopback port forwarding and its ordered lifecycle commands. */
@Getter
@Setter
public class PortMapping {

    /** Creates an instance of {@code PortMapping}. */
    public PortMapping() {}

    /** Stable identifier used to track this forwarding across edits. */
    private String id = UUID.randomUUID().toString();
    /** TCP port bound on the local loopback interface. */
    private int localPort = 8080;
    /** Destination port on the SSH server's localhost. */
    private int remotePort = 8080;
    /** Commands associated with this forwarding in execution order. */
    private List<CommandAssignment> assignments = new ArrayList<>();

    @Override
    public String toString() {
        return localPort + " → localhost:" + remotePort;
    }
}
