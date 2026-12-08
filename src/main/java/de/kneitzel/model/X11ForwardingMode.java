package de.kneitzel.model;

/** X11 forwarding requested for ordinary terminals opened on a connected SSH profile. */
public enum X11ForwardingMode {
    /** Connects without preparing a display for ordinary terminal tabs. */
    DISABLED("Disabled"),
    /** Requests untrusted forwarding, equivalent to OpenSSH -X. */
    UNTRUSTED("Untrusted (-X)"),
    /** Requests trusted forwarding, equivalent to OpenSSH -Y. */
    TRUSTED("Trusted (-Y)");

    /** Label in the SSH profile editor. */
    private final String label;

    /**
     * Stores the display label of a forwarding policy.
     * @param label visible editor label
     */
    X11ForwardingMode(String label) {
        this.label = label;
    }

    /** {@inheritDoc} */
    @Override public String toString() { return label; }
}
