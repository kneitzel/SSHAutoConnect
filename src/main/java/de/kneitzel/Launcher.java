package de.kneitzel;

/** Separate launcher permits JavaFX on the application classpath in jpackage. */
public final class Launcher {
    /**
     * Launches the desktop application through the classpath-compatible entry point.
     *
     * @param args command-line arguments passed to the application launcher
     */
    public static void main(String[] args) {
        javafx.application.Application.launch(SSHAutoConnect.class, args);
    }

    /** Prevents instantiation of the launcher. */
    private Launcher() {}
}
