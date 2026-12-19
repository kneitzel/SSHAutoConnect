package de.kneitzel.ui;

import com.sun.jna.*;
import javafx.scene.input.MouseEvent;

import static de.kneitzel.runtime.FileOperations.Action;

/**
 * Reads only copy/move modifiers during native drags. JavaFX DragEvent omits key flags.
 * @param copy explicit copy modifier
 * @param move explicit move modifier
 */
record DragModifiers(boolean copy, boolean move) {
    /** OS-specific reader, initialized once on the FX thread. */
    private static final Reader READER = reader();

    /** Supplies the current keyboard state or the initial flags if native lookup is unavailable. */
    private interface Reader {
        /**
         * Samples the current gesture.
         * @param initial flags from the drag-detected event
         * @return copy and move overrides
         */
        DragModifiers read(DragModifiers initial);
    }

    /**
     * Records the starting state for platforms without a native reader.
     * @param event initial pointer event
     * @return starting modifiers
     */
    static DragModifiers initial(MouseEvent event) {
        return Platform.isMac() ? new DragModifiers(event.isAltDown(), event.isMetaDown())
                : new DragModifiers(event.isControlDown(), event.isShiftDown());
    }

    /**
     * Samples the current gesture.
     * @return live flags or the initial flags if native lookup is unavailable
     */
    DragModifiers current() {
        return READER.read(this);
    }

    /**
     * Explicit copy takes precedence over move and volume defaults.
     * @param same same connection or local volume
     * @return requested action
     */
    Action effect(boolean same) {
        return !copy && (move || same) ? Action.MOVE : Action.COPY;
    }

    /**
     * Uses session flags on macOS, the event thread on Windows and GTK's keymap on Linux.
     * @return a platform reader with a portable fallback
     */
    private static Reader reader() {
        try {
            if (Platform.isMac()) {
                var flags = NativeLibrary.getInstance("CoreGraphics").getFunction("CGEventSourceFlagsState");
                return initial -> {
                    long mask = flags.invokeLong(new Object[]{0});
                    return new DragModifiers((mask & (1 << 19)) != 0, (mask & (1 << 20)) != 0);
                };
            }
            if (Platform.isWindows()) {
                var key = NativeLibrary.getInstance("user32").getFunction("GetKeyState", Function.ALT_CONVENTION);
                return initial -> new DragModifiers((key.invokeInt(new Object[]{0x11}) & 0x8000) != 0,
                        (key.invokeInt(new Object[]{0x10}) & 0x8000) != 0);
            }
            if (Platform.isLinux()) {
                var gdk = NativeLibrary.getInstance("gdk-3");
                var display = gdk.getFunction("gdk_display_get_default").invokePointer(new Object[0]);
                if (display != null) {
                    var keymap = gdk.getFunction("gdk_keymap_get_for_display").invokePointer(new Object[]{display});
                    var state = gdk.getFunction("gdk_keymap_get_modifier_state");
                    if (keymap != null) return initial -> {
                        int mask = state.invokeInt(new Object[]{keymap});
                        return new DragModifiers((mask & 4) != 0, (mask & 1) != 0);
                    };
                }
            }
        } catch (LinkageError | RuntimeException unavailable) {
            System.getLogger(DragModifiers.class.getName()).log(System.Logger.Level.DEBUG,
                    "Using drag-start modifiers", unavailable);
        }
        return initial -> initial;
    }
}
