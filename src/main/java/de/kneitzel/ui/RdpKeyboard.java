package de.kneitzel.ui;

import de.kneitzel.input.SessionKeyboard;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardSource;
import de.neitzel.fx.rdp.RdpDesktopView;
import de.neitzel.rdp.RdpOptions;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;

import java.util.List;
import java.util.function.Consumer;

/** Applies a tab's keyboard settings before queuing RDP input. */
final class RdpKeyboard implements RdpDesktopView.Keyboard, SessionKeyboard.Sink {
    /** Desktop and current activation used to send protocol input. */
    private final RdpDesktopView desktop;
    /** Whether text always follows the target key path. */
    private final boolean targetKeys;
    /** Layout sent to Windows for this attempt. */
    private final RdpOptions.Layout layout;
    /** Receiver for actionable keyboard messages. */
    private final Consumer<String> report;
    /** Resolved keyboard state for this attempt. */
    private final SessionKeyboard keyboard;

    /**
     * Creates a mapper for one RDP attempt.
     * @param desktop RDP view for the attempt
     * @param source configured local keyboard source
     * @param rules resolved custom keyboard rules
     * @param targetKeys whether Unicode text is intentionally bypassed
     * @param layout chosen Windows layout
     * @param report receiver for keyboard messages
     */
    RdpKeyboard(RdpDesktopView desktop, KeyboardSource source, List<KeyboardRule> rules,
                boolean targetKeys, RdpOptions.Layout layout, Consumer<String> report) {
        this.desktop = desktop;
        this.targetKeys = targetKeys;
        this.layout = layout;
        this.report = report;
        keyboard = new SessionKeyboard(source == KeyboardSource.GERMAN_APPLE, rules, this);
    }

    /** {@inheritDoc} */
    @Override
    public boolean press(KeyEvent event) {
        return keyboard.press(event);
    }

    /** {@inheritDoc} */
    @Override
    public boolean release(KeyEvent event) {
        return keyboard.release(event);
    }

    /** {@inheritDoc} */
    @Override
    public boolean typed(KeyEvent event) {
        return keyboard.typed(event);
    }

    /** {@inheritDoc} */
    @Override
    public boolean composed(InputMethodEvent event) {
        return keyboard.composed(event);
    }

    /** {@inheritDoc} */
    @Override
    public void clear() {
        keyboard.clear();
    }

    /** {@inheritDoc} */
    @Override
    public void text(String text) {
        if (!targetKeys && desktop.unicodeSupported()) {
            if (!desktop.sendText(text)) {
                report.accept("Windows input is temporarily unavailable.");
            }
            return;
        }
        switch (desktop.sendTextAsKeys(text)) {
            case SENT -> { }
            case UNREPRESENTABLE ->
                    report.accept("Some text has no direct key on the selected Windows layout (" + layout
                            + "). Use a matching layout or Unicode text when supported.");
            case NOT_QUEUED -> report.accept("Windows could not receive the complete keyboard input.");
        }
    }

    /** {@inheritDoc} */
    @Override
    public void key(KeyCode key, boolean down) {
        desktop.sendKey(key, down);
    }
}
