package de.kneitzel.model;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javafx.scene.input.KeyCode;

/**
 * Named replacements applied before the application's built-in keyboard behavior.
 *
 * @param id stable identity shared by connection settings
 * @param name display name
 * @param rules ordered replacements for distinct local chords
 */
public record KeyboardRuleSet(String id, String name, List<KeyboardRule> rules) {
    /** Validates and snapshots the named set. */
    public KeyboardRuleSet {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Rule set ID is required.");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Rule set name is required.");
        name = name.strip();
        rules = List.copyOf(rules);
        Set<Trigger> triggers = new HashSet<>();
        for (KeyboardRule rule : rules) {
            if (!triggers.add(new Trigger(rule.trigger(), rule.modifiers()))) {
                throw new IllegalArgumentException("Two rules use the same local shortcut: "
                        + rule.trigger().getName() + ".");
            }
        }
    }

    /**
     * Exact local shortcut, independent of the replacement.
     *
     * @param key local virtual key
     * @param modifiers exact local modifiers
     */
    private record Trigger(KeyCode key, Set<KeyCode> modifiers) {}

    /** {@inheritDoc} */
    @Override
    public String toString() {
        return name;
    }
}
