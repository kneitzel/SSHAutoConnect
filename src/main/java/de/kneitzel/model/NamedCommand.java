package de.kneitzel.model;

import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Defines a reusable command executed on a connected target. */
@Getter
@Setter
public class NamedCommand {

    /** Creates an instance of {@code NamedCommand}. */
    public NamedCommand() {}

    /** Stable identity referenced by command assignments. */
    private String id = UUID.randomUUID().toString();
    /** User-facing label in the command selector. */
    private String name = "Command";
    /** Command text sent to the remote shell. */
    private String command = "";
    /** Maximum time in seconds to wait for command completion. */
    private int timeoutSeconds = 30;

    @Override
    public String toString() {
        return name;
    }
}
