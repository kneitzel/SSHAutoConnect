package de.kneitzel.ui;

import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardSource;
import de.neitzel.fx.rdp.RdpDesktopView;
import de.neitzel.rdp.RdpEvent;
import de.neitzel.rdp.RdpInput;
import de.neitzel.rdp.RdpOptions;
import de.neitzel.rdp.RdpSession;
import javafx.application.Platform;
import javafx.event.EventType;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Qualifies the app mapper and the RDP view together against recorded protocol actions. */
final class RdpKeyboardTest {
    /** Creates the RDP fixture. */
    RdpKeyboardTest() {
    }

    /**
     * Initializes JavaFX so focus-surface handlers can process synthetic fixtures.
     * @throws InterruptedException if toolkit startup is interrupted
     */
    @BeforeAll
    static void startToolkit() throws InterruptedException {
        assumeTrue(!System.getProperty("os.name").startsWith("Linux") || System.getenv("DISPLAY") != null,
                "JavaFX requires a display; run under xvfb on Linux");
        var started = new CountDownLatch(1);
        try {
            Platform.startup(() -> {
                Platform.setImplicitExit(false);
                started.countDown();
            });
        } catch (IllegalStateException running) {
            started.countDown();
        }
        assertTrue(started.await(15, TimeUnit.SECONDS));
    }

    /** Delivers the Option character once when the server accepts Unicode. */
    @Test
    void optionTextUsesUnicodeWithoutAlt() {
        assertEquals(List.of(new RdpInput.Text("@")), optionL(RdpOptions.Layout.GERMAN, true, false, List.of()));
        assertEquals(List.of(new RdpInput.Text("@")), optionL(RdpOptions.Layout.US, true, false, List.of()));
    }

    /** Delivers the layout-dependent stroke when Unicode is unavailable or target keys are forced. */
    @Test
    void optionTextUsesTheSelectedTargetKeyStroke() {
        for (boolean serverUnicode : List.of(false, true)) {
            boolean forceTargetKeys = serverUnicode;
            assertEquals(List.of(key(0x38, RdpInput.KeyPrefix.E0, true), key(0x10, true),
                    key(0x10, false), key(0x38, RdpInput.KeyPrefix.E0, false)),
                    optionL(RdpOptions.Layout.GERMAN, serverUnicode, forceTargetKeys, List.of()));
            assertEquals(List.of(key(0x2a, true), key(0x03, true), key(0x03, false), key(0x2a, false)),
                    optionL(RdpOptions.Layout.US, serverUnicode, forceTargetKeys, List.of()));
        }
    }

    /** An explicit Shift+2 rule remains a scan-code chord on a Unicode-enabled German desktop. */
    @Test
    void explicitTargetKeyRuleWinsOverUnicode() {
        var rule = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), null, KeyCode.DIGIT2, Set.of(KeyCode.SHIFT));
        assertEquals(List.of(key(0x2a, true), key(0x03, true), key(0x03, false), key(0x2a, false)),
                optionL(RdpOptions.Layout.GERMAN, true, false, List.of(rule)));
    }

    /**
     * Sends one Option-L event sequence to the same adapter used in the session tab.
     * @param layout selected Windows layout
     * @param unicode server's advertised Unicode support
     * @param forceTargetKeys configured force-target-keys option
     * @param rules resolved rules for this session
     * @return the ordered sent actions
     */
    private static List<RdpInput> optionL(RdpOptions.Layout layout, boolean unicode,
                                          boolean forceTargetKeys, List<KeyboardRule> rules) {
        var sent = new ArrayList<RdpInput>();
        var view = Fx.call(RdpDesktopView::new);
        var attachment = Fx.call(() -> {
            var keyboard = new RdpKeyboard(view, KeyboardSource.GERMAN_APPLE, rules,
                    forceTargetKeys, layout, message -> { throw new AssertionError(message); });
            var next = view.begin(layout, keyboard, ignored -> { });
            next.bind(new RdpSession() {
                /** {@inheritDoc} */
                @Override
                public Submission send(RdpInput input) {
                    sent.add(input);
                    return Submission.QUEUED;
                }

                /** {@inheritDoc} */
                @Override
                public void close() {
                }
            });
            return next;
        });
        attachment.accept(new RdpEvent.Activated(new RdpEvent.Desktop(10, 10), unicode));
        return Fx.call(() -> {
            view.fireEvent(local(KeyEvent.KEY_PRESSED, "", KeyCode.ALT, true));
            view.fireEvent(local(KeyEvent.KEY_PRESSED, "", KeyCode.L, true));
            view.fireEvent(local(KeyEvent.KEY_TYPED, "@", KeyCode.UNDEFINED, true));
            view.fireEvent(local(KeyEvent.KEY_RELEASED, "", KeyCode.L, true));
            view.fireEvent(local(KeyEvent.KEY_RELEASED, "", KeyCode.ALT, false));
            view.detach();
            return List.copyOf(sent);
        });
    }

    /**
     * Builds a typed or physical FX event for the keyboard fixture.
     * @param type event type
     * @param text committed character, when supplied
     * @param key virtual key
     * @param alt whether Option is held
     * @return local FX event
     */
    private static KeyEvent local(EventType<KeyEvent> type, String text, KeyCode key, boolean alt) {
        return new KeyEvent(type, text, "", key, false, false, alt, false);
    }

    /**
     * Creates an ordinary expected Scan 1 transition.
     * @param code expected scan code
     * @param pressed whether this is a press
     * @return expected transition
     */
    private static RdpInput.Key key(int code, boolean pressed) {
        return key(code, RdpInput.KeyPrefix.NONE, pressed);
    }

    /**
     * Creates an expected Scan 1 transition with the supplied prefix.
     * @param code expected scan code
     * @param prefix expected prefix
     * @param pressed whether this is a press
     * @return expected transition
     */
    private static RdpInput.Key key(int code, RdpInput.KeyPrefix prefix, boolean pressed) {
        return new RdpInput.Key(code, prefix, pressed);
    }
}
