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
    /** Upper bound on simultaneous file changes across all sessions. */
    public static final int MAX_TRANSFERS = 16;
    /** Local navigation shortcuts. Drives expands at runtime on Windows. */
    private List<String> fileRoots = new ArrayList<>(System.getProperty("os.name").startsWith("Windows")
            ? List.of("Home", "Drives", "Computer") : List.of("Home", "/"));
    /** Global concurrency for file operations, shared across all windows. */
    private int maxTransfers = 3;
    /** Overall time budget in seconds for shutdown commands. */
    private int cleanupTimeoutSeconds = 60;
    /** Configured local operating system keyboard input source. */
    private KeyboardSource keyboardSource = KeyboardSource.LEGACY;
    /** Whether terminal sessions use Option as Meta with an Escape prefix. */
    private boolean terminalOptionAsMeta;
    /** Named keyboard rule sets available to all profiles. */
    private List<KeyboardRuleSet> keyboardRuleSets = new ArrayList<>();
    /** Global default rule-set ID, or null for built-in behavior. */
    private String defaultKeyboardRuleSetId;
    /** Ordered collection of user-defined profiles. */
    private List<Profile> profiles = new ArrayList<>();

    /**
     * Resolves keyboard replacements for a session, preserving their immutable snapshot.
     *
     * @param connectionRuleSetId selected rule-set ID, null to inherit, or empty for built-in behavior
     * @return rules to apply before automatic keyboard translation
     */
    public List<KeyboardRule> resolveKeyboardRules(String connectionRuleSetId) {
        String id = connectionRuleSetId == null ? defaultKeyboardRuleSetId : connectionRuleSetId;
        if (id == null || id.isEmpty()) return List.of();
        return keyboardRuleSets.stream()
                .filter(set -> set.id().equals(id))
                .findFirst()
                .map(KeyboardRuleSet::rules)
                .orElseThrow(() -> new IllegalArgumentException("Unknown keyboard rule set: " + id));
    }
}
