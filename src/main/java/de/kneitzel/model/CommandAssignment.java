package de.kneitzel.model;

import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/** Links a named command to a session or forwarding lifecycle event. */
@Getter
@Setter
public class CommandAssignment {
    /** Stable identity of this assignment across edits. */
    private String id = UUID.randomUUID().toString();
    /** Identity of the named command to execute. */
    private String commandId;
    /** Lifecycle transition at which to invoke the command. */
    private CommandEvent event;
    /** Whether failure of this command blocks successful setup. */
    private boolean required;

    /** Creates an assignment with model defaults for editing or deserialization. */
    public CommandAssignment() {}

    /**
     * Creates an assignment for the given command and lifecycle event.
     *
     * @param commandId stable identifier of the named command
     * @param event session or forwarding lifecycle transition
     */
    public CommandAssignment(String commandId, CommandEvent event) {
        this.commandId = commandId;
        this.event = event;
    }
}
