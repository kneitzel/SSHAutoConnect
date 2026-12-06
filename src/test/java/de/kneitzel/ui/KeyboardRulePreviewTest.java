package de.kneitzel.ui;

import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.model.DesktopProtocol;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.RdpKeyboardLayout;
import de.kneitzel.model.X11KeyboardLayout;
import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies previews and output limits for the actual keyboard adapter routes. */
class KeyboardRulePreviewTest {
    /** Creates the preview test fixture. */
    KeyboardRulePreviewTest() {}

    /** RDP explains both negotiated cases, or only target strokes when explicitly selected. */
    @Test
    void showsTheRdpCapabilityDependentOutput() {
        var text = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), "@", null, Set.of());
        var de = new DesktopEndpoint("de", "German", DesktopProtocol.RDP, "windows", 3389,
                null, "windows", null, null, RdpKeyboardLayout.GERMAN, false);
        var us = new DesktopEndpoint("us", "US", DesktopProtocol.RDP, "windows", 3389,
                null, "windows", null, null, RdpKeyboardLayout.US, true);
        var german = KeyboardRulePreview.desktop(de.name(), de);
        var forcedUs = KeyboardRulePreview.desktop(us.name(), us);
        assertTrue(german.describe(text).contains("Unicode @"));
        assertTrue(german.describe(text).contains("AltGr+Q"));
        assertEquals("Shift+2", forcedUs.describe(text));
        var umlaut = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), "ä", null, Set.of());
        assertTrue(german.accepts(umlaut));
        assertFalse(forcedUs.accepts(umlaut));
    }

    /** Reflects the direct strokes of the initial German and US WeirdX maps. */
    @Test
    void previewsOnlyTextRepresentableByTheInitialX11Layout() {
        var german = KeyboardRulePreview.x11("German", X11KeyboardLayout.GERMAN);
        var us = KeyboardRulePreview.x11("US", X11KeyboardLayout.US);
        var at = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), "@", null, Set.of());
        var germanSymbols = new KeyboardRule(KeyCode.X, Set.of(), "äöüÄÖÜß€°²³µ§", null, Set.of());
        var backtick = new KeyboardRule(KeyCode.Y, Set.of(), "`", null, Set.of());
        assertTrue(german.accepts(at));
        assertTrue(us.accepts(at));
        assertTrue(german.accepts(germanSymbols));
        assertFalse(us.accepts(germanSymbols));
        assertFalse(german.accepts(backtick));
        assertTrue(german.describe(backtick).contains("no direct key"));
        assertTrue(us.accepts(backtick));
    }

    /** The terminal offers supported control sequences and otherwise expects text output. */
    @Test
    void filtersTargetChordsForTheTerminal() {
        var terminal = KeyboardRulePreview.terminal("SSH");
        var arrow = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), null, KeyCode.LEFT, Set.of());
        var text = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), "@", null, Set.of());
        var playback = new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), null,
                KeyCode.PLAY, Set.of());
        assertTrue(terminal.accepts(arrow));
        assertTrue(terminal.accepts(text));
        assertFalse(terminal.accepts(playback));
        assertEquals("UTF-8 @", terminal.describe(text));
    }
}
