package de.kneitzel.model;

import lombok.Getter;
import lombok.Setter;

import java.util.*;

/** Versioned root of the application's persisted profile configuration. */
@Getter
@Setter
public class AppConfig {

    /** Creates an instance of {@code AppConfig}. */
    public AppConfig() {}

    /** Schema revision supported by this application. */
    public static final int VERSION = 4;
    /** Schema revision recorded in this document. */
    private int schemaVersion = VERSION;
    /** Whether to hide the main window when a tray backend is available at startup. */
    private boolean startInTray;
    /** Overall time budget in seconds for shutdown commands. */
    private int cleanupTimeoutSeconds = 60;
    /** Configured local operating system keyboard input source. */
    private KeyboardSource keyboardSource = KeyboardSource.LEGACY;
    /** Whether terminal sessions use Option as Meta with an Escape prefix. */
    private boolean terminalOptionAsMeta;
    /** Ordered collection of user-defined profiles. */
    private List<Profile> profiles = new ArrayList<>();
}
