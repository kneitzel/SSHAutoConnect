package de.kneitzel.input;

import de.kneitzel.model.KeyboardRule;
import javafx.event.EventType;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static javafx.scene.input.KeyCode.*;
import static javafx.scene.input.KeyEvent.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Exercises the action stream before the protocol-specific encoding. */
class SessionKeyboardTest {
    /** Ordered transitions and writes observed by the test. */
    private final List<String> sent = new ArrayList<>();

    /** Apple Option text uses the finalized OS value, including multi-code-point input. */
    @Test
    void commitsTextExactlyOnce() {
        var keyboard = keyboard();
        keyboard.press(key(KEY_PRESSED, ALT, false, false, true));
        keyboard.press(key(KEY_PRESSED, L, false, false, true));
        keyboard.typed(typed("@", false, true));
        keyboard.composed(ime("@"));
        keyboard.release(key(KEY_RELEASED, ALT, false, false, false));
        keyboard.release(key(KEY_RELEASED, L, false, false, false));

        keyboard.press(key(KEY_PRESSED, DEAD_ACUTE, false, false, false));
        keyboard.typed(typed(CHAR_UNDEFINED, false, false));
        keyboard.release(key(KEY_RELEASED, DEAD_ACUTE, false, false, false));
        keyboard.press(key(KEY_PRESSED, E, false, false, false));
        keyboard.composed(ime("e\u0301"));
        keyboard.typed(typed("e\u0301", false, false));

        assertEquals(List.of("@", "e\u0301"), sent);
    }

    /** The complete character fixture preserves the source's case and symbol choices. */
    @Test
    void preservesFinalizedCharacters() {
        var keyboard = keyboard();
        var symbols = List.of("@", "€", "[", "]", "{", "}", "|", "\\", "~",
                "ä", "ö", "ü", "ß", "y", "z", "é");
        for (String symbol : symbols) {
            keyboard.press(key(KEY_PRESSED, UNDEFINED, true, false, true));
            keyboard.typed(typed(symbol, true, true));
        }
        assertEquals(symbols, sent);
    }

    /** Exact rules beat text and preserve their release after the trigger modifiers change. */
    @Test
    void ruleAndRepeat() {
        var keyboard = keyboard(new KeyboardRule(L, Set.of(ALT), null, DIGIT2, Set.of(SHIFT)));
        keyboard.press(key(KEY_PRESSED, ALT, false, false, true));
        keyboard.press(key(KEY_PRESSED, L, false, false, true));
        keyboard.typed(typed("@", false, true));
        keyboard.press(key(KEY_PRESSED, L, false, false, true));
        keyboard.release(key(KEY_RELEASED, ALT, false, false, false));
        keyboard.release(key(KEY_RELEASED, L, false, false, false));
        assertEquals(List.of("+SHIFT", "+DIGIT2", "+DIGIT2", "-DIGIT2", "-SHIFT"), sent);
        sent.clear();
        keyboard.press(key(KEY_PRESSED, ALT, false, false, true));
        keyboard.press(key(KEY_PRESSED, L, true, false, true));
        keyboard.typed(typed("ﬁ", true, true));
        keyboard.clear();
        assertEquals(List.of("ﬁ"), sent);
    }

    /** A synthetic stroke borrows Shift without releasing the physical owner's Shift. */
    @Test
    void sharesHeldModifiersAndClearsOnFocusLoss() {
        var keyboard = keyboard(new KeyboardRule(L, Set.of(ALT, SHIFT), null, DIGIT2, Set.of(SHIFT)));
        keyboard.press(key(KEY_PRESSED, SHIFT, true, false, false));
        keyboard.press(key(KEY_PRESSED, LEFT, true, false, false));
        keyboard.press(key(KEY_PRESSED, ALT, true, false, true));
        keyboard.press(key(KEY_PRESSED, L, true, false, true));
        keyboard.release(key(KEY_RELEASED, L, true, false, true));
        keyboard.clear();
        keyboard.clear();
        assertEquals(List.of("+SHIFT", "+LEFT", "+DIGIT2", "-DIGIT2", "-LEFT", "-SHIFT"), sent);
    }

    /** A text rule removes a source modifier already sent by an earlier shortcut. */
    @Test
    void releasesNaturalModifierBeforeTextRule() {
        var keyboard = keyboard(new KeyboardRule(F, Set.of(CONTROL), "@", null, Set.of()));
        keyboard.press(key(KEY_PRESSED, CONTROL, false, true, false));
        keyboard.press(key(KEY_PRESSED, C, false, true, false));
        keyboard.release(key(KEY_RELEASED, C, false, true, false));
        keyboard.press(key(KEY_PRESSED, F, false, true, false));
        keyboard.release(key(KEY_RELEASED, CONTROL, false, false, false));
        assertEquals(List.of("+CONTROL", "+C", "-C", "-CONTROL", "@"), sent);
    }

    /** A mapped chord omits an already sent, incompatible modifier from the source. */
    @Test
    void releasesNaturalModifierBeforeTargetChord() {
        var keyboard = keyboard(new KeyboardRule(L, Set.of(ALT), null, DIGIT2, Set.of(SHIFT)));
        keyboard.press(key(KEY_PRESSED, ALT, false, false, true));
        keyboard.press(key(KEY_PRESSED, LEFT, false, false, true));
        keyboard.release(key(KEY_RELEASED, LEFT, false, false, true));
        keyboard.press(key(KEY_PRESSED, L, false, false, true));
        keyboard.release(key(KEY_RELEASED, L, false, false, true));
        keyboard.release(key(KEY_RELEASED, ALT, false, false, false));
        assertEquals(List.of("+ALT", "+LEFT", "-LEFT", "-ALT", "+SHIFT", "+DIGIT2", "-DIGIT2", "-SHIFT"), sent);
    }

    /** An unmodified tap and an Option navigation chord still reach the target. */
    @Test
    void sendsGenuineAltShortcuts() {
        var keyboard = keyboard();
        keyboard.press(key(KEY_PRESSED, ALT, false, false, true));
        assertEquals(List.of(), sent);
        keyboard.release(key(KEY_RELEASED, ALT, false, false, false));
        keyboard.press(key(KEY_PRESSED, ALT, false, false, true));
        keyboard.press(key(KEY_PRESSED, LEFT, false, false, true));
        keyboard.release(key(KEY_RELEASED, LEFT, false, false, true));
        keyboard.release(key(KEY_RELEASED, ALT, false, false, false));
        assertEquals(List.of("+ALT", "-ALT", "+ALT", "+LEFT", "-LEFT", "-ALT"), sent);
    }

    /** A recorded AltGr chord matches a session even when JavaFX also reports synthetic Control. */
    @Test
    void normalizesRecordedAltGrAgainstSessionEvents() {
        KeyEvent press = key(KEY_PRESSED, Q, false, true, true);
        var recorded = SessionKeyboard.activeModifiers(press, Set.of(ALT_GRAPH));
        assertEquals(Set.of(ALT_GRAPH), recorded);
        assertEquals(Set.of(ALT_GRAPH, CONTROL),
                SessionKeyboard.activeModifiers(press, Set.of(ALT_GRAPH, CONTROL)));
        var keyboard = keyboard(new KeyboardRule(Q, recorded, "@", null, Set.of()));
        keyboard.press(key(KEY_PRESSED, ALT_GRAPH, false, true, true));
        keyboard.press(press);
        assertEquals(List.of("@"), sent);
    }

    /**
     * Creates independent Apple input state writing to the observation list.
     * @param rules optional user replacements
     * @return session keyboard
     */
    private SessionKeyboard keyboard(KeyboardRule... rules) {
        return new SessionKeyboard(true, List.of(rules), new SessionKeyboard.Sink() {
            @Override
            public void text(String text) {
                sent.add(text);
            }

            @Override
            public void key(KeyCode key, boolean down) {
                sent.add((down ? "+" : "-") + key);
            }
        });
    }

    /**
     * Builds a virtual press or release fixture.
     * @param type event type
     * @param code virtual key
     * @param shift active Shift flag
     * @param control active Control flag
     * @param alt active Alt flag
     * @return JavaFX fixture
     */
    private static KeyEvent key(EventType<KeyEvent> type, KeyCode code, boolean shift, boolean control, boolean alt) {
        return new KeyEvent(type, CHAR_UNDEFINED, "", code, shift, control, alt, false);
    }

    /**
     * Builds a finalized typed fixture.
     * @param text committed value
     * @param shift active Shift flag
     * @param alt active Alt flag
     * @return JavaFX fixture
     */
    private static KeyEvent typed(String text, boolean shift, boolean alt) {
        return new KeyEvent(KEY_TYPED, text, "", UNDEFINED, shift, false, alt, false);
    }

    /**
     * Builds a finalized input-method fixture.
     * @param text committed value
     * @return JavaFX fixture
     */
    private static InputMethodEvent ime(String text) {
        return new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, List.of(), text, 0);
    }
}
