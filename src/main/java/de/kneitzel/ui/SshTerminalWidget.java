package de.kneitzel.ui;

import com.techsenger.jeditermfx.core.TerminalDisplay;
import com.techsenger.jeditermfx.core.input.InputEvent;
import com.techsenger.jeditermfx.core.model.JediTerminal;
import com.techsenger.jeditermfx.core.model.StyleState;
import com.techsenger.jeditermfx.core.model.TerminalTextBuffer;
import com.techsenger.jeditermfx.ui.JediTermFxWidget;
import com.techsenger.jeditermfx.ui.settings.DefaultSettingsProvider;

import static java.awt.event.InputEvent.ALT_DOWN_MASK;
import static java.awt.event.InputEvent.CTRL_DOWN_MASK;
import static java.awt.event.InputEvent.META_DOWN_MASK;
import static java.awt.event.InputEvent.SHIFT_DOWN_MASK;

/** Bridges JavaFX terminal key events to JediTermFX's key encoder. */
final class SshTerminalWidget extends JediTermFxWidget {
    /** Creates the terminal with the standard key actions and rendering settings. */
    SshTerminalWidget() {
        super(new DefaultSettingsProvider());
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
