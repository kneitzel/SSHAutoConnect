package de.kneitzel.ui;

import de.kneitzel.model.KeyboardRule;
import de.kneitzel.runtime.SshShell;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static javafx.scene.input.KeyCode.*;
import static javafx.scene.input.KeyEvent.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Exercises finalized local input through the real JavaFX terminal and UTF-8 connector. */
class SshTerminalKeyboardTest {
    /** Initializes JavaFX itself when this fixture runs on its own. */
    @BeforeAll
    static void startToolkit() {
        assumeTrue(!System.getProperty("os.name").startsWith("Linux") || System.getenv("DISPLAY") != null);
        try {
            Platform.startup(() -> Platform.setImplicitExit(false));
        } catch (IllegalStateException running) {
            // Another JavaFX fixture initialized the toolkit in this JVM.
        }
    }

    /**
     * Writes Option text and UTF-8 once and delegates the editing keys to JediTermFX.
     * @throws Exception if the fixture cannot start or close the emulator
     */
    @Test
    @Timeout(10)
    void writesFinalizedUtf8AndKeepsTerminalKeys() throws Exception {
        byte[] expected = "@äöüe\u0301\\|\u0003\u001b[D".getBytes(StandardCharsets.UTF_8);
        try (var capture = new Capture()) {
            var terminal = startTerminal(capture, true, List.of());
            try {
                Fx.call(() -> {
                    press(terminal, L, "l", false, true);
                    typed(terminal, "@", true);
                    for (String text : List.of("äöü", "\\|")) typed(terminal, text, false);
                    press(terminal, E, "e", false, false);
                    Event.fireEvent(terminal.getTerminalPanel().getCanvas(),
                            new InputMethodEvent(InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                                    List.of(), "e\u0301", 0));
                    typed(terminal, "e\u0301", false);
                    press(terminal, C, "\u0003", true, false);
                    press(terminal, LEFT, "", false, false);
                    return null;
                });
                assertArrayEquals(expected, capture.await(expected.length));
            } finally {
                Fx.call(() -> { terminal.close(); return null; });
            }
        }
    }

    /**
     * Preserves Meta escape sequences while allowing an explicit text rule to override one chord.
     * @throws Exception if the fixture cannot start or close the emulator
     */
    @Test
    @Timeout(10)
    void substitutesOneMetaChord() throws Exception {
        try (var capture = new Capture()) {
            var terminal = startTerminal(capture, false,
                    List.of(new KeyboardRule(L, Set.of(ALT), "@", null, Set.of())));
            try {
                Fx.call(() -> {
                    press(terminal, F, "f", false, true);
                    typed(terminal, "ƒ", true);
                    press(terminal, L, "l", false, true);
                    typed(terminal, "@", true);
                    return null;
                });
                assertArrayEquals(new byte[] {27, 'f', '@'}, capture.await(3));
            } finally {
                Fx.call(() -> { terminal.close(); return null; });
            }
        }
    }

    /**
     * Starts the real emulator with an in-memory connected shell.
     * @param capture shell fixture
     * @param optionText whether Option generates native text
     * @param rules replacements for this fixture
     * @return running terminal widget
     */
    private static SshTerminalWidget startTerminal(Capture capture, boolean optionText, List<KeyboardRule> rules) {
        return Fx.call(() -> {
            var terminal = new SshTerminalWidget(optionText, rules);
            terminal.setTtyConnector(new SshTtyConnector(capture, "Keyboard fixture"));
            terminal.start();
            return terminal;
        });
    }

    /**
     * Delivers a virtual press to the terminal input surface.
     * @param terminal running terminal
     * @param key virtual key
     * @param text text metadata from the platform press
     * @param control whether Control is active
     * @param alt whether Option is active
     */
    private static void press(SshTerminalWidget terminal, KeyCode key, String text, boolean control, boolean alt) {
        Event.fireEvent(terminal.getTerminalPanel().getCanvas(),
                new KeyEvent(KEY_PRESSED, CHAR_UNDEFINED, text, key, false, control, alt, false));
    }

    /**
     * Delivers a native finalized value to the terminal input surface.
     * @param terminal running terminal
     * @param text finalized value
     * @param alt whether Option is active
     */
    private static void typed(SshTerminalWidget terminal, String text, boolean alt) {
        Event.fireEvent(terminal.getTerminalPanel().getCanvas(),
                new KeyEvent(KEY_TYPED, text, "", UNDEFINED, false, false, alt, false));
    }

    /** Owned shell whose input stream records exact bytes. */
    private static final class Capture implements SshShell {
        /** Blocks the emulator reader until the shell is closed. */
        private final PipedInputStream remoteOutput = new PipedInputStream();
        /** Keeps the remote output pipe connected. */
        private final PipedOutputStream remoteWriter;
        /** Records the bytes that would reach the remote process. */
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        /** Whether the shell is still open. */
        private volatile boolean open = true;

        /**
         * Connects the in-memory pipe.
         * @throws IOException if the fixture pipe cannot be connected
         */
        Capture() throws IOException {
            remoteWriter = new PipedOutputStream(remoteOutput);
        }

        /**
         * Waits for queued terminal writes without blocking the FX thread.
         * @param length expected byte count
         * @return bytes sent before the deadline
         * @throws InterruptedException if the fixture is interrupted
         */
        byte[] await(int length) throws InterruptedException {
            long deadline = System.nanoTime() + 2_000_000_000L;
            while (bytes.size() < length && System.nanoTime() < deadline) Thread.sleep(10);
            return bytes.toByteArray();
        }

        @Override public InputStream output() { return remoteOutput; }
        @Override public OutputStream input() { return bytes; }
        @Override public boolean connected() { return open; }
        @Override public boolean transportConnected() { return open; }
        @Override public int exitStatus() { return 0; }
        @Override public void resize(int columns, int rows) {}

        @Override
        public void close() {
            if (!open) return;
            open = false;
            try {
                remoteWriter.close();
                remoteOutput.close();
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        }
    }
}
