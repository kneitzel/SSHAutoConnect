package de.kneitzel.ui;

import de.kneitzel.input.SessionKeyboard;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.runtime.DesktopForward;
import de.kneitzel.runtime.VncConnection;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static javafx.scene.input.KeyCode.*;
import static javafx.scene.input.KeyEvent.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Captures keyboard messages accepted by a loopback RFB server. */
class VncKeyboardTest {
    /**
     * One RFB key transition as received over the wire.
     * @param keysym X11 symbol sent by the client
     * @param pressed whether the key was pressed
     */
    private record Transition(int keysym, boolean pressed) {}

    /**
     * Verifies Option text, a shortcut, navigation, repeat, and release at focus loss.
     * @throws Exception when the loopback fixture cannot negotiate or read the stream
     */
    @Test
    @Timeout(12)
    void sendsOnlyMappedRfbEvents() throws Exception {
        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             var connection = new VncConnection(CompletableFuture.completedFuture(new DesktopForward() {
                 @Override
                 public InetSocketAddress address() {
                     return (InetSocketAddress) listener.getLocalSocketAddress();
                 }

                 @Override
                 public void close() {}
             }), "", frame -> {});
             var peer = listener.accept()) {
            peer.setSoTimeout(3500);
            var input = new DataInputStream(peer.getInputStream());
            var output = new DataOutputStream(peer.getOutputStream());
            negotiate(input, output);
            var keyboard = new SessionKeyboard(true,
                    List.of(new KeyboardRule(F2, Set.of(), null, DIGIT2, Set.of(SHIFT))),
                    new SessionKeyboard.Sink() {
                        @Override
                        public void text(String text) {
                            text.codePoints().forEach(cp -> connection.type(VncDesktopView.textKeysym(cp)));
                        }

                        @Override
                        public void key(KeyCode key, boolean down) {
                            connection.key(VncDesktopView.targetKeysym(key), down);
                        }
                    });

            keyboard.press(press(ALT, false, true));
            keyboard.press(press(L, false, true));
            keyboard.typed(new KeyEvent(KEY_TYPED, "@", "", UNDEFINED, false, false, true, false));
            keyboard.release(new KeyEvent(KEY_RELEASED, CHAR_UNDEFINED, "", ALT, false, false, false, false));
            keyboard.press(press(CONTROL, true, false));
            keyboard.press(press(C, true, false));
            keyboard.clear();
            keyboard.press(press(F5, false, false));
            keyboard.clear();
            keyboard.press(press(LEFT, false, false));
            keyboard.press(press(LEFT, false, false));
            keyboard.clear();
            keyboard.press(press(F2, false, false));
            keyboard.clear();

            var expected = List.of(
                    new Transition(0x40, true), new Transition(0x40, false),
                    new Transition(0xffe3, true), new Transition('c', true),
                    new Transition('c', false), new Transition(0xffe3, false),
                    new Transition(0xffc2, true), new Transition(0xffc2, false),
                    new Transition(0xff51, true), new Transition(0xff51, true), new Transition(0xff51, false),
                    new Transition(0xffe1, true), new Transition('2', true),
                    new Transition('2', false), new Transition(0xffe1, false));
            assertEquals(expected, readKeys(input, expected.size()));
        }
    }

    /**
     * Opens a disposable RFB 3.8 test session using No Authentication.
     * @param input messages from the client
     * @param output messages toward the client
     * @throws IOException if a message cannot be transferred
     */
    private static void negotiate(DataInputStream input, DataOutputStream output) throws IOException {
        output.write("RFB 003.008\n".getBytes(StandardCharsets.US_ASCII));
        assertEquals("RFB 003.008\n", new String(input.readNBytes(12), StandardCharsets.US_ASCII));
        output.write(new byte[] {1, 1});
        assertEquals(1, input.readUnsignedByte());
        output.writeInt(0);
        input.readUnsignedByte();
        output.writeShort(1);
        output.writeShort(1);
        output.write(new byte[] {32, 24, 0, 1, 0, (byte) 255, 0, (byte) 255, 0, (byte) 255, 16, 8, 0, 0, 0, 0});
        output.writeInt(0);
        output.flush();
    }

    /**
     * Reads keyboard input while skipping ordinary client setup and framebuffer requests.
     * @param input messages from the client
     * @param count number of expected key transitions
     * @return ordered key transitions
     * @throws IOException for an unexpected or incomplete message
     */
    private static List<Transition> readKeys(DataInputStream input, int count) throws IOException {
        var received = new ArrayList<Transition>();
        while (received.size() < count) {
            switch (input.readUnsignedByte()) {
                case 0 -> input.skipNBytes(19);
                case 2 -> {
                    input.readUnsignedByte();
                    input.skipNBytes(4L * input.readUnsignedShort());
                }
                case 3 -> input.skipNBytes(9);
                case 4 -> {
                    boolean down = input.readUnsignedByte() != 0;
                    input.skipNBytes(2);
                    received.add(new Transition(input.readInt(), down));
                }
                default -> throw new IOException("Unexpected RFB client message");
            }
        }
        return received;
    }

    /**
     * Creates a virtual keyboard press for the test session.
     * @param key virtual code
     * @param control whether Control is active
     * @param alt whether Alt is active
     * @return virtual press event
     */
    private static KeyEvent press(KeyCode key, boolean control, boolean alt) {
        return new KeyEvent(KEY_PRESSED, CHAR_UNDEFINED, "", key, false, control, alt, false);
    }
}
