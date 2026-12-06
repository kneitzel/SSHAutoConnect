package de.kneitzel.ui;

import com.techsenger.jeditermfx.core.TerminalDisplay;
import com.techsenger.jeditermfx.core.input.InputEvent;
import com.techsenger.jeditermfx.core.model.JediTerminal;
import com.techsenger.jeditermfx.core.model.StyleState;
import com.techsenger.jeditermfx.core.model.TerminalTextBuffer;
import com.techsenger.jeditermfx.ui.JediTermFxWidget;
import com.techsenger.jeditermfx.ui.settings.DefaultSettingsProvider;
import de.kneitzel.input.SessionKeyboard;
import de.kneitzel.model.KeyboardRule;
import javafx.scene.Scene;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Window;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static java.awt.event.InputEvent.ALT_DOWN_MASK;
import static java.awt.event.InputEvent.CTRL_DOWN_MASK;
import static java.awt.event.InputEvent.META_DOWN_MASK;
import static java.awt.event.InputEvent.SHIFT_DOWN_MASK;

/** Bridges JavaFX terminal key events to JediTermFX's key encoder. */
final class SshTerminalWidget extends JediTermFxWidget {
    /**
     * Creates a terminal with independently selected Option handling and keyboard rules.
     * @param appleOptionText whether Option generates native text
     * @param rules resolved rules for this shell
     */
    SshTerminalWidget(boolean appleOptionText, List<KeyboardRule> rules) {
        super(new DefaultSettingsProvider() {
            @Override
            public boolean altSendsEscape() {
                return !appleOptionText;
            }
        });
        if (!appleOptionText && rules.isEmpty()) return;
        var canvas = getTerminalPanel().getCanvas();
        var modifiers = EnumSet.noneOf(KeyCode.class);
        var keyboard = new SessionKeyboard(appleOptionText, rules, new SessionKeyboard.Sink() {
            @Override
            public void text(String text) {
                if (getTerminalStarter() != null) getTerminalStarter().sendString(text, true);
            }

            @Override
            public void key(KeyCode key, boolean down) {
                if (KeyboardRule.isModifier(key)) {
                    if (down) modifiers.add(key);
                    else modifiers.remove(key);
                } else if (down) {
                    sendChord(key, modifiers);
                }
            }
        });
        getPane().addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getTarget() == canvas && isSessionRunning() && keyboard.press(event, true)) event.consume();
        });
        getPane().addEventFilter(KeyEvent.KEY_RELEASED, event -> {
            if (event.getTarget() == canvas) keyboard.release(event);
        });
        getPane().addEventFilter(KeyEvent.KEY_TYPED, event -> {
            if (event.getTarget() == canvas && isSessionRunning() && keyboard.typed(event)) event.consume();
        });
        getPane().addEventFilter(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, event -> {
            if (event.getTarget() != canvas || !isSessionRunning() || event.getCommitted().isEmpty()) return;
            keyboard.composed(event);
            var showComposition = canvas.getOnInputMethodTextChanged();
            if (showComposition != null) {
                showComposition.handle(new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                        event.getComposed(), "", event.getCaretPosition()));
            }
            event.consume();
        });
        canvas.focusedProperty().addListener((property, previous, focused) -> {
            if (!focused) keyboard.clear();
        });
        canvas.sceneProperty().flatMap(Scene::windowProperty).flatMap(Window::focusedProperty)
                .addListener((property, previous, focused) -> {
                    if (!Boolean.TRUE.equals(focused)) keyboard.clear();
                });
    }

    /**
     * Reports whether this terminal can encode a selected virtual chord.
     * @param key target key
     * @param modifiers requested target modifiers
     * @return whether the terminal can send the key as terminal input
     */
    static boolean supportsChord(KeyCode key, Set<KeyCode> modifiers) {
        if (!Set.of(KeyCode.SHIFT, KeyCode.CONTROL, KeyCode.ALT).containsAll(modifiers)) return false;
        String printable = key.getChar();
        if (key.isLetterKey() && printable.matches("[A-Z]")) return true;
        if ((key.isDigitKey() || key == KeyCode.SPACE) && printable.matches("[0-9 ]"))
            return !modifiers.contains(KeyCode.CONTROL) || key == KeyCode.SPACE;
        return switch (key) {
            case UP, DOWN, LEFT, RIGHT, HOME, END, PAGE_UP, PAGE_DOWN, INSERT, DELETE,
                    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12 -> true;
            case ENTER, ESCAPE, BACK_SPACE, TAB -> modifiers.isEmpty();
            default -> false;
        };
    }

    /**
     * Sends an explicit replacement through the terminal's encoder and UTF-8 connector.
     * @param key target key
     * @param modifiers target modifiers already acquired by the rule
     */
    private void sendChord(KeyCode key, Set<KeyCode> modifiers) {
        var starter = getTerminalStarter();
        if (starter == null || !supportsChord(key, modifiers)) return;
        int flags = (modifiers.contains(KeyCode.SHIFT) ? SHIFT_DOWN_MASK : 0)
                | (modifiers.contains(KeyCode.CONTROL) ? CTRL_DOWN_MASK : 0)
                | (modifiers.contains(KeyCode.ALT) ? ALT_DOWN_MASK : 0);
        byte[] encoded = getTerminal().getCodeForKey(key.getCode(), flags);
        if (encoded != null) {
            starter.sendBytes(encoded, true);
            return;
        }
        char value = key.getChar().charAt(0);
        if (modifiers.contains(KeyCode.CONTROL)) value = (char) (value & 0x1f);
        else if (!modifiers.contains(KeyCode.SHIFT)) value = Character.toLowerCase(value);
        else if (value >= '0' && value <= '9') value = ")!@#$%^&*(".charAt(value - '0');
        starter.sendString((modifiers.contains(KeyCode.ALT) ? "\u001b" : "") + value, true);
    }

    @Override
    protected JediTerminal createTerminal(
            TerminalDisplay display, TerminalTextBuffer buffer, StyleState style) {
        return new JediTerminal(display, buffer, style) {
            /**
             * Converts the widget's extended modifier masks to the encoder's compact masks.
             * @param key terminal key code
             * @param modifiers JavaFX modifier flags
             * @return encoded key sequence, or null if the encoder has no mapping
             */
            @Override
            public byte[] getCodeForKey(int key, int modifiers) {
                if (modifiers == 0) return super.getCodeForKey(key, 0);

                int encodedModifiers =
                        ((modifiers & SHIFT_DOWN_MASK) != 0 ? InputEvent.SHIFT_MASK : 0)
                                | ((modifiers & CTRL_DOWN_MASK) != 0 ? InputEvent.CTRL_MASK : 0)
                                | ((modifiers & ALT_DOWN_MASK) != 0 ? InputEvent.ALT_MASK : 0)
                                | ((modifiers & META_DOWN_MASK) != 0 ? InputEvent.META_MASK : 0);
                return super.getCodeForKey(key, encodedModifiers);
            }
        };
    }
}
