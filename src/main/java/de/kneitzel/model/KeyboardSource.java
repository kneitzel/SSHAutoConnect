package de.kneitzel.model;

/** Describes the local operating system's active keyboard input source. */
public enum KeyboardSource {
    /** Keeps the original adapter behavior for existing installations. */
    LEGACY,
    /** Uses text composed by the German Apple keyboard input source. */
    GERMAN_APPLE;

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return switch (this) {
            case LEGACY -> "Previous behavior";
            case GERMAN_APPLE -> "Deutsch (Apple)";
        };
    }
}
