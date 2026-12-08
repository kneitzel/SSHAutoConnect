package de.kneitzel.model;

import javafx.scene.input.KeyCode;

import java.util.Set;

/**
 * An exact local chord and its replacement on a remote session.
 *
 * @param trigger virtual JavaFX key that activates the rule
 * @param modifiers exact local modifiers
 * @param text committed text to send, or null for a target chord
 * @param target virtual target key, or null for text
 * @param targetModifiers modifiers to use with the target key
 */
public record KeyboardRule(
        KeyCode trigger, Set<KeyCode> modifiers, String text, KeyCode target,
        Set<KeyCode> targetModifiers) {
    /** Validates and snapshots the two sides of the rule. */
    public KeyboardRule {
        modifiers = Set.copyOf(modifiers);
        targetModifiers = Set.copyOf(targetModifiers);
        if (!isChordKey(trigger) || !modifiers.stream().allMatch(KeyboardRule::isModifier)) {
            throw new IllegalArgumentException("Select a trigger key and its modifiers.");
        }
        if (target == null) {
            if (text == null || text.isEmpty() || text.codePoints().anyMatch(Character::isISOControl)
                    || !targetModifiers.isEmpty()) {
                throw new IllegalArgumentException("Enter printable replacement text.");
            }
        } else if (text != null || !isChordKey(target)
                || !targetModifiers.stream().allMatch(KeyboardRule::isModifier)) {
            throw new IllegalArgumentException("Select a target key and its modifiers.");
        }
    }

    /**
     * Identifies virtual keys that modify another key.
     * @param code JavaFX key code
     * @return whether the key can appear in the modifier set
     */
    public static boolean isModifier(KeyCode code) {
        return code != null && switch (code) {
            case SHIFT, CONTROL, ALT, ALT_GRAPH, META, COMMAND, WINDOWS -> true;
            default -> false;
        };
    }

    /**
     * Identifies keys that can form the non-modifier part of a chord.
     * @param code virtual key
     * @return whether the key is defined and is not a modifier
     */
    public static boolean isChordKey(KeyCode code) {
        return code != null && code != KeyCode.UNDEFINED && !isModifier(code);
    }
}
