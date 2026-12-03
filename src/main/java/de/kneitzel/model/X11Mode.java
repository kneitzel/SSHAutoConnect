package de.kneitzel.model;

/** Selects the display backend for a newly opened X11 Terminal. */
public enum X11Mode {
    /** Use the existing OpenSSH and system X server integration. */
    SYSTEM("System display"),
    /** Use a separate WeirdX display for this SSH transport. */
    PRIVATE("Integrated display — trust applications in this session"),
    /** Check the discovered system display before considering WeirdX. */
    AUTOMATIC("Automatic");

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
