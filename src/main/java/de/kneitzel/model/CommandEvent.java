package de.kneitzel.model;

/** Lifecycle transitions at which a target can run a named command. */
public enum CommandEvent {
    /** Runs after SSH authentication and before forwarding setup. */
    AFTER_SSH_CONNECTED,
    /** Runs during cleanup before closing the SSH session. */
    BEFORE_SSH_DISCONNECTED,
    /** Runs before installing a local forwarding. */
    BEFORE_FORWARDING_START,
    /** Runs after installing a local forwarding. */
    AFTER_FORWARDING_START,
    /** Runs before removing a local forwarding. */
    BEFORE_FORWARDING_STOP,
    /** Runs after removing a local forwarding. */
    AFTER_FORWARDING_STOP;

    /**
     * Distinguishes session events from events scoped to an individual mapping.
     *
     * @return true for a transition scoped to the entire SSH session
     */
    public boolean sessionEvent() {
        return this == AFTER_SSH_CONNECTED || this == BEFORE_SSH_DISCONNECTED;
    }

    @Override
    public String toString() {
        return name().toLowerCase().replace('_', ' ');
    }
}
