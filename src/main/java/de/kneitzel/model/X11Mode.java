package de.kneitzel.model;

/** Selects the display backend for a newly opened X11 Terminal. */
public enum X11Mode {
    /** Prefer an available WeirdX helper and otherwise use an authenticated system display. */
    WEIRDX_FIRST("WeirdX, then system display"),
    /** Use the existing OpenSSH and system X server integration. */
    SYSTEM("System display"),
    /** Use a separate WeirdX display for this SSH transport. */
    PRIVATE("Integrated display — trust applications in this session"),
    /** Use a separate WeirdX display with restricted per-client authorization. */
    PRIVATE_UNTRUSTED("Integrated display — untrusted forwarding"),
    /** Check the discovered system display before considering WeirdX. */
    AUTOMATIC("System display, then WeirdX if allowed");

    /** Label shown in the profile editor. */
    private final String label;

    /** Initializes the display choice with its editor label. */
    X11Mode(String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
