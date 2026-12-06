package de.kneitzel.model;

/** The initial virtual keyboard layout advertised by an integrated X11 display. */
public enum X11KeyboardLayout {
    /** Uses the helper's US layout. */
    US,
    /** Uses the helper's German layout. */
    GERMAN;

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return switch (this) {
            case US -> "US";
            case GERMAN -> "Deutsch";
        };
    }
}
