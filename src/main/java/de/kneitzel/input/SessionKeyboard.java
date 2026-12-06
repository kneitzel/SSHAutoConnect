package de.kneitzel.input;

import de.kneitzel.model.KeyboardRule;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** Routes focused JavaFX keyboard events to text or target keys for one session. */
public final class SessionKeyboard {
    /** Receives translated input before protocol encoding. */
    public interface Sink {
        /**
         * Writes the text finalized by the operating system or a user rule.
         * @param text the finalized text to write
         */
        void text(String text);

        /**
         * Sends a target key transition. A second press of a held key represents repeat.
         * @param key virtual target key
         * @param down true for press or repeat, false for release
         */
        void key(KeyCode key, boolean down);
    }

    /**
     * Records the complete output of a stroke.
     * @param keys target keys in press order, with the final key last
     */
    private record Stroke(List<KeyCode> keys) {}

    /** Source of the last finalized text for the current press. */
    private enum CommitSource {
        /** Committed by a JavaFX typed event. */
        TYPED,
        /** Committed by the operating system input method. */
        IME
    }

    /** Whether Option on the selected input source normally produces text. */
    private final boolean optionText;
    /** Rules in the order saved for this session. */
    private final List<KeyboardRule> rules;
    /** Encoder for this session. */
    private final Sink sink;
    /** Physical modifier keys currently held locally, even if not sent. */
    private final Set<KeyCode> modifiers = EnumSet.noneOf(KeyCode.class);
    /** Modifier presses used by a stroke or by committed text. */
    private final Set<KeyCode> usedModifiers = EnumSet.noneOf(KeyCode.class);
    /** Locally held modifiers that own a target transition. */
    private final Set<KeyCode> sentModifiers = EnumSet.noneOf(KeyCode.class);
    /** Physical keys whose target stroke is currently held. */
    private final EnumMap<KeyCode, Stroke> strokes = new EnumMap<>(KeyCode.class);
    /** Target key references in press order, including shared modifiers. */
    private final LinkedHashMap<KeyCode, Integer> held = new LinkedHashMap<>();
    /** Whether the last non-modifier press was handled without using a text event. */
    private boolean suppressCommit;
    /** Whether the terminal handles the most recent natural shortcut. */
    private boolean delegatedPress;
    /** Saved text for suppressing the equivalent commit from the other event source. */
    private String lastCommit;
    /** Source that produced the saved text. */
    private CommitSource lastSource;

    /**
     * Creates independent keyboard state for a session.
     * @param appleOptionText whether Option without Ctrl or Meta can generate text
     * @param rules user-defined replacements
     * @param sink protocol output
     */
    public SessionKeyboard(boolean appleOptionText, List<KeyboardRule> rules, Sink sink) {
        this.optionText = appleOptionText;
        this.rules = List.copyOf(rules);
        this.sink = sink;
    }

    /**
     * Resolves the exact rule for this press using virtual JavaFX keys.
     * @param event local key press
     * @return matching rule or null
     */
    public KeyboardRule ruleFor(KeyEvent event) {
        Set<KeyCode> active = activeModifiers(event);
        for (KeyboardRule rule : rules) {
            if (rule.trigger() == event.getCode() && rule.modifiers().equals(active)) return rule;
        }
        return null;
    }

    /**
     * Determines the chord from the event flags and modifiers reported by separate presses.
     * @param event local key event
     * @return normalized modifier keys
     */
    public Set<KeyCode> activeModifiers(KeyEvent event) {
        return activeModifiers(event, modifiers);
    }

    /**
     * Resolves the local shortcut identically in a session and in the shortcut recording field.
     * @param event local key event
     * @param held separately pressed local modifiers
     * @return normalized shortcut modifiers
     */
    public static Set<KeyCode> activeModifiers(KeyEvent event, Set<KeyCode> held) {
        var active = EnumSet.noneOf(KeyCode.class);
        if (event.isShiftDown()) active.add(KeyCode.SHIFT);
        if (event.isControlDown()
                && (!held.contains(KeyCode.ALT_GRAPH) || held.contains(KeyCode.CONTROL))) {
            active.add(KeyCode.CONTROL);
        }
        if (held.contains(KeyCode.ALT_GRAPH)) active.add(KeyCode.ALT_GRAPH);
        else if (event.isAltDown()) active.add(KeyCode.ALT);
        if (event.isMetaDown()) active.add(KeyCode.META);
        return active;
    }

    /**
     * Handles a key press, deferring modifier transitions until the intended stroke is known.
     * @param event local press
     * @return whether the session handled it
     */
    public boolean press(KeyEvent event) {
        return press(event, false);
    }

    /**
     * Routes the press while optionally preserving the terminal's native shortcuts.
     * @param event local press
     * @param delegateShortcuts whether the widget already handles natural shortcut keys
     * @return whether the session handled it
     */
    public boolean press(KeyEvent event, boolean delegateShortcuts) {
        KeyCode key = normalize(event.getCode());
        if (KeyboardRule.isModifier(key)) {
            modifiers.add(key);
            return !delegateShortcuts;
        }

        delegatedPress = false;
        lastCommit = null;
        lastSource = null;
        usedModifiers.addAll(modifiers);
        Stroke repeated = strokes.get(key);
        if (repeated != null) {
            sink.key(repeated.keys().getLast(), true);
            suppressCommit = true;
            return true;
        }

        KeyboardRule rule = ruleFor(event);
        if (rule != null) {
            suppressCommit = true;
            if (rule.target() == null) sendText(rule.text());
            else sendStroke(key, rule.target(), rule.targetModifiers(), false);
            return true;
        }

        Set<KeyCode> active = activeModifiers(event);
        boolean shortcut = active.contains(KeyCode.CONTROL) || active.contains(KeyCode.META)
                || (!optionText && active.contains(KeyCode.ALT));
        suppressCommit = key != KeyCode.UNDEFINED
                && (shortcut || key.isNavigationKey() || key.isArrowKey()
                || key.isFunctionKey() || key.isMediaKey() || isControlKey(key));
        if (suppressCommit) {
            if (delegateShortcuts) {
                delegatedPress = true;
                return false;
            }
            sendStroke(key, key, active, true);
        }
        return true;
    }

    /**
     * Releases a sent stroke, or sends a modifier tap when it was pressed on its own.
     * @param event local release
     * @return whether the session handled it
     */
    public boolean release(KeyEvent event) {
        KeyCode key = normalize(event.getCode());
        Stroke stroke = strokes.remove(key);
        if (stroke != null) releaseStroke(stroke);
        if (modifiers.remove(key)) {
            if (!usedModifiers.remove(key)) {
                acquire(key);
                relinquish(key);
            } else if (sentModifiers.remove(key)) {
                relinquish(key);
            }
        }
        return true;
    }

    /**
     * Handles text finalized by the native key event path.
     * @param event JavaFX typed event
     * @return whether the session handled it
     */
    public boolean typed(KeyEvent event) {
        if (delegatedPress) return false;
        Set<KeyCode> active = activeModifiers(event);
        if (!active.contains(KeyCode.CONTROL) && !active.contains(KeyCode.META)
                && (!active.contains(KeyCode.ALT) || optionText)) {
            commit(event.getCharacter(), CommitSource.TYPED);
        }
        return true;
    }

    /**
     * Handles finalized input-method text independently of visible composition.
     * @param event JavaFX input-method event
     * @return whether the session handled it
     */
    public boolean composed(InputMethodEvent event) {
        commit(event.getCommitted(), CommitSource.IME);
        return true;
    }

    /** Releases only keys sent to this session and resets local state on focus loss. */
    public void clear() {
        for (KeyCode key : List.copyOf(held.keySet()).reversed()) sink.key(key, false);
        held.clear();
        strokes.clear();
        modifiers.clear();
        usedModifiers.clear();
        sentModifiers.clear();
        suppressCommit = false;
        delegatedPress = false;
        lastCommit = null;
        lastSource = null;
    }

    /**
     * Sends finalized text, ignoring a duplicate reported through the other event path.
     * @param text committed text
     * @param source JavaFX route that supplied the text
     */
    private void commit(String text, CommitSource source) {
        if (suppressCommit || text.isEmpty() || KeyEvent.CHAR_UNDEFINED.equals(text)
                || text.codePoints().anyMatch(Character::isISOControl)) return;
        if (source != lastSource && text.equals(lastCommit)) {
            lastCommit = null;
            lastSource = null;
            return;
        }
        usedModifiers.addAll(modifiers);
        sendText(text);
        lastCommit = text;
        lastSource = source;
    }

    /**
     * Ends locally held text modifiers before emitting finalized characters.
     * @param text committed text or the output of a text rule
     */
    private void sendText(String text) {
        releaseNaturalModifiersExcept(Set.of());
        sink.text(text);
    }

    /**
     * Ends locally held source modifiers incompatible with the new action.
     * @param retained target modifiers also required for the new chord
     */
    private void releaseNaturalModifiersExcept(Set<KeyCode> retained) {
        for (KeyCode modifier : List.copyOf(held.keySet()).reversed()) {
            if (!retained.contains(modifier) && sentModifiers.remove(modifier)) relinquish(modifier);
        }
    }

    /**
     * Records the complete output of a press so releases are independent of later modifiers.
     * @param local key identifying the stroke until release
     * @param target target key
     * @param required target modifiers
     * @param natural whether locally held modifiers should stay down across natural strokes
     */
    private void sendStroke(KeyCode local, KeyCode target, Set<KeyCode> required, boolean natural) {
        if (!natural) releaseNaturalModifiersExcept(required);
        List<KeyCode> keys = new ArrayList<>();
        var ordered = EnumSet.noneOf(KeyCode.class);
        ordered.addAll(required);
        for (KeyCode modifier : ordered) {
            if (natural && modifiers.contains(modifier)) {
                if (sentModifiers.add(modifier)) acquire(modifier);
            } else {
                acquire(modifier);
                keys.add(modifier);
            }
        }
        acquire(target);
        keys.add(target);
        strokes.put(local, new Stroke(keys));
    }

    /**
     * Finishes a target stroke in reverse press order.
     * @param stroke accepted target stroke
     */
    private void releaseStroke(Stroke stroke) {
        for (KeyCode key : stroke.keys().reversed()) relinquish(key);
    }

    /**
     * Acquires a target key, sharing keys held on behalf of another stroke.
     * @param key virtual target key
     */
    private void acquire(KeyCode key) {
        if (held.merge(key, 1, Integer::sum) == 1) sink.key(key, true);
    }

    /**
     * Releases a target key when its last owner lets go.
     * @param key virtual target key
     */
    private void relinquish(KeyCode key) {
        int count = held.get(key);
        if (count == 1) {
            held.remove(key);
            sink.key(key, false);
        } else {
            held.put(key, count - 1);
        }
    }

    /**
     * Treats platform aliases as the same Meta modifier.
     * @param key local virtual key
     * @return normalized key
     */
    private static KeyCode normalize(KeyCode key) {
        return switch (key) {
            case COMMAND, WINDOWS -> KeyCode.META;
            default -> key;
        };
    }

    /**
     * Identifies non-printing keys whose meaning does not depend on committed text.
     * @param key virtual key
     * @return whether to send the key directly
     */
    private static boolean isControlKey(KeyCode key) {
        return switch (key) {
            case BACK_SPACE, TAB, ENTER, ESCAPE, INSERT, DELETE, CLEAR, PAUSE, PRINTSCREEN,
                    CAPS, NUM_LOCK, SCROLL_LOCK, CONTEXT_MENU, HELP -> true;
            default -> false;
        };
    }
}
