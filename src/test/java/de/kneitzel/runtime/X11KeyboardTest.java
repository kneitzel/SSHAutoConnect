package de.kneitzel.runtime;

import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardSource;
import de.kneitzel.model.X11KeyboardLayout;
import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataInputStream;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies the application side of the standalone WeirdX startup protocol. */
class X11KeyboardTest {
    /** Creates the application-side keyboard protocol fixture. */
    X11KeyboardTest() { }

    /** Temporary directory for the versioned payload fixture. */
    @TempDir Path temp;

    /**
     * Keeps a per-session snapshot with correctly ordered text and target-chord records.
     * @throws Exception if the version-one fixture file cannot be written or read
     */
    @Test
    void writesResolvedKeyboardPolicy() throws Exception {
        var rules = new ArrayList<>(List.of(
                new KeyboardRule(KeyCode.L, Set.of(KeyCode.ALT), "@", null, Set.of()),
                new KeyboardRule(KeyCode.DIGIT8, Set.of(KeyCode.SHIFT, KeyCode.ALT), null,
                        KeyCode.DIGIT2, Set.of(KeyCode.SHIFT))));
        var keyboard = new X11Keyboard(KeyboardSource.GERMAN_APPLE, X11KeyboardLayout.GERMAN, rules);
        rules.clear();
        assertFalse(X11Keyboard.LEGACY.enabled());
        assertTrue(keyboard.enabled());
        Path file = temp.resolve(X11Keyboard.FILE);
        keyboard.write(file);
        try (var in = new DataInputStream(Files.newInputStream(file))) {
            assertTrue(in.readBoolean());
            assertTrue(in.readBoolean());
            assertEquals(2, in.readUnsignedShort());
            assertEquals("L", in.readUTF());
            assertEquals(4, in.readUnsignedByte());
            assertEquals(0, in.readUnsignedByte());
            assertEquals("@", in.readUTF());
            assertEquals("DIGIT8", in.readUTF());
            assertEquals(5, in.readUnsignedByte());
            assertEquals(1, in.readUnsignedByte());
            assertEquals("DIGIT2", in.readUTF());
            assertEquals(1, in.readUnsignedByte());
            assertEquals(-1, in.read());
        }
    }

    /**
     * Reports an older launcher that exits without acknowledging the versioned keyboard option.
     * @throws Exception if the simulated launcher cannot be started or cleaned up
     */
    @Test
    void requiresAcknowledgementOnlyForConfiguredKeyboard() throws Exception {
        // The JVM launcher rejects the helper options and never writes an acknowledgement.
        String executable = File.separatorChar == '/' ? "java" : "java.exe";
        Path launcher = Path.of(System.getProperty("java.home"), "bin", executable);
        var keyboard = new X11Keyboard(KeyboardSource.GERMAN_APPLE, X11KeyboardLayout.US, List.of());
        try (var server = LocalX11Server.start(launcher, new byte[16], false, false, keyboard)) {
            var failure = assertThrows(LocalX11Server.UnsupportedKeyboardException.class, server::connect);
            assertTrue(failure.getMessage().contains("Install the matching WeirdX"));
        }
        try (var server = LocalX11Server.start(launcher, new byte[16], false, false, X11Keyboard.LEGACY)) {
            var failure = assertThrows(java.io.IOException.class, server::connect);
            assertFalse(failure instanceof LocalX11Server.UnsupportedKeyboardException);
        }
    }
}
