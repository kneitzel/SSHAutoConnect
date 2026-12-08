package de.kneitzel.runtime;

import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardSource;
import de.kneitzel.model.X11KeyboardLayout;
import javafx.scene.input.KeyCode;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Keyboard settings captured for a single integrated-display session.
 * @param source selected local keyboard source
 * @param layout initial keymap published by the virtual display
 * @param rules resolved replacements for this SSH target
 */
public record X11Keyboard(KeyboardSource source, X11KeyboardLayout layout, List<KeyboardRule> rules) {
    /** Preserves the original helper startup command for sessions without a keyboard policy. */
    public static final X11Keyboard LEGACY = new X11Keyboard(KeyboardSource.LEGACY, X11KeyboardLayout.US, List.of());

    /** Versioned option understood by the standalone WeirdX launcher. */
    static final String OPTION = "--keyboard-config-v1";

    /** Name of the keyboard config in the display's private directory. */
    static final String FILE = "keyboard-v1";

    /** Name of the acknowledgement marker created by a compatible helper. */
    static final String READY = FILE + ".ready";

    /** Maximum serialized rule count accepted by WeirdX. */
    private static final int MAX_RULES = 256;

    /** Maximum serialized file size accepted by WeirdX. */
    private static final int MAX_BYTES = 64 * 1024;

    /** Takes an immutable snapshot, keeping open tabs independent of edits to the profile. */
    public X11Keyboard {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(layout, "layout");
        rules = List.copyOf(rules);
    }

    /**
     * Indicates whether startup requires the version-one keyboard option.
     * @return whether the session requests settings beyond the original keyboard policy
     */
    boolean enabled() {
        return !equals(LEGACY);
    }

    /**
     * Serializes version-one settings in the existing access-controlled display directory.
     * @param file private startup file passed to the WeirdX launcher
     * @throws IOException if the settings exceed protocol limits or cannot be written
     */
    void write(Path file) throws IOException {
        if (rules.size() > MAX_RULES) throw new IOException("Too many WeirdX keyboard rules.");
        try (var out = new DataOutputStream(Files.newOutputStream(file))) {
            out.writeBoolean(source == KeyboardSource.GERMAN_APPLE);
            out.writeBoolean(layout == X11KeyboardLayout.GERMAN);
            out.writeShort(rules.size());
            for (var rule : rules) {
                chord(out, rule.trigger(), rule.modifiers());
                out.writeByte(rule.text() == null ? 1 : 0);
                if (rule.text() == null) chord(out, rule.target(), rule.targetModifiers());
                else out.writeUTF(rule.text());
                if (out.size() > MAX_BYTES) throw new IOException("WeirdX keyboard configuration is too large.");
            }
        }
    }

    /**
     * Encodes a virtual JavaFX key name and exact modifier mask.
     * @param out output positioned at the start of a chord
     * @param key virtual key at the center of the chord
     * @param modifiers exact modifiers of the chord
     * @throws IOException if a modifier is unsupported or the chord cannot be written
     */
    private static void chord(DataOutputStream out, KeyCode key, Set<KeyCode> modifiers) throws IOException {
        out.writeUTF(key.name());
        int bits = 0;
        for (KeyCode modifier : modifiers) {
            bits |= switch (modifier) {
                case SHIFT -> 1;
                case CONTROL -> 2;
                case ALT -> 4;
                case META, COMMAND, WINDOWS -> 8;
                case ALT_GRAPH -> 16;
                default -> throw new IOException("Unsupported WeirdX modifier: " + modifier);
            };
        }
        out.writeByte(bits);
    }
}
