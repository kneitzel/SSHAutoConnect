package de.kneitzel.input;

import javafx.scene.input.KeyEvent;

/** Recognizes a finalized string reported by both JavaFX input event routes. */
public final class CommittedText {
    /** Route that produced a text event. */
    public enum Source {
        /** Committed by a JavaFX typed event. */
        TYPED,
        /** Committed by the operating system input method. */
        IME
    }

    /** Most recent finalized text for this stroke. */
    private String previous;
    /** Event route that reported the saved value. */
    private Source previousSource;

    /** Creates empty state for a session's first stroke. */
    public CommittedText() {}

    /**
     * Accepts finalized text once when either event route supplies the same value.
     * @param text committed text
     * @param source JavaFX route that supplied the text
     * @return whether the string is printable and has not been reported by the other route
     */
    public boolean accept(String text, Source source) {
        if (text.isEmpty() || KeyEvent.CHAR_UNDEFINED.equals(text)
                || text.codePoints().anyMatch(Character::isISOControl)) return false;
        if (source != previousSource && text.equals(previous)) {
            reset();
            return false;
        }
        previous = text;
        previousSource = source;
        return true;
    }

    /** Clears the pairing after focus loss or when another key starts a fresh stroke. */
    public void reset() {
        previous = null;
        previousSource = null;
    }
}
