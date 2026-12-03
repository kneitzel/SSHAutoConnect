package de.kneitzel.ui;

import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import de.neitzel.fx.docking.*;

import javafx.beans.binding.Bindings;
import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.stage.Stage;

/** Toggles full screen for a single session without replacing its Dockable or Stage. */
public final class SessionFullScreen {
    /**
     * Keeps a desktop's full-screen control available for leaving a Space after disconnect.
     *
     * @param button desktop full-screen action
     * @param active whether a desktop is ready to enter full screen
     */
    public static void bindButton(Button button, ObservableBooleanValue active) {
        var mode = button.sceneProperty().flatMap(Scene::windowProperty)
                .flatMap(window -> window instanceof Stage stage ? stage.fullScreenProperty() : null)
                .orElse(false);
        button.textProperty().bind(mode.map(full -> full ? "Exit Full Screen" : "Full Screen"));
        button.disableProperty().bind(Bindings.createBooleanBinding(
                () -> !active.get() && !mode.getValue(), active, mode));
    }

    /**
     * Toggles full screen on the session's dedicated floating window.
     *
     * @param docking manager that owns the session view
     * @param id identity of the live session view
     * @param title unique window title used to identify the native window
     */
    public static void toggle(DockingManager docking, DockableId id, String title) {
        Dockable dockable = docking.findDockable(id)
                .orElseThrow(() -> new IllegalStateException("Session view is closed"));
        var host = docking.layout().windows().stream()
                .filter(window -> window.areas().stream()
                        .flatMap(area -> area.groups().stream())
                        .anyMatch(group -> group.dockableIds().contains(id)))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Session window is unavailable"));
        long views = host.areas().stream()
                .flatMap(area -> area.groups().stream())
                .mapToLong(group -> group.dockableIds().size())
                .sum();
        if (host.main() || views != 1) {
            ActionResult result = docking.move(id, DockTarget.floating());
            if (result instanceof ActionResult.Rejected rejection)
                throw new IllegalStateException(docking.describeFailure(rejection.failure()));
        }
        Stage stage = (Stage) dockable.getContent().getScene().getWindow();
        stage.setTitle(title);
        if (System.getProperty("os.name").startsWith("Mac")) {
            try {
                MacFullScreen.toggle(title);
            } catch (LinkageError e) {
                throw new IllegalStateException("Native full screen is unavailable", e);
            }
        } else {
            stage.setFullScreen(!stage.isFullScreen());
        }
    }

    /** Restricts instantiation of the full-screen utility. */
    private SessionFullScreen() {}

    /** Calls the public AppKit action that creates a native Space for an NSWindow. */
    private static final class MacFullScreen {
        /** Objective-C runtime, loaded only when the macOS action is used. */
        private static final NativeLibrary RUNTIME = NativeLibrary.getInstance("objc");
        /** Sends a selector to an Objective-C object. */
        private static final Function SEND = RUNTIME.getFunction("objc_msgSend");
        /** Looks up a selector name in the Objective-C runtime. */
        private static final Function SELECTOR = RUNTIME.getFunction("sel_registerName");

        /** Prevents construction of the native adapter. */
        private MacFullScreen() {}

        /**
         * Toggles AppKit full screen on the FX thread, which also owns these macOS windows.
         *
         * @param title title assigned to the dedicated floating Stage
         */
        private static void toggle(String title) {
            Pointer appClass = RUNTIME.getFunction("objc_getClass")
                    .invokePointer(new Object[] {"NSApplication"});
            Pointer app = send(appClass, "sharedApplication");
            Pointer windows = send(app, "windows");
            long count = SEND.invokeLong(arguments(windows, "count"));
            Pointer match = null;
            for (long i = 0; i < count; i++) {
                Pointer window = send(windows, "objectAtIndex:", i);
                Pointer name = send(send(window, "title"), "UTF8String");
                if (name != null && title.equals(name.getString(0, "UTF-8"))) {
                    if (match != null) throw new IllegalStateException("Session window title is ambiguous");
                    match = window;
                }
            }
            if (match == null) throw new IllegalStateException("Native session window is unavailable");
            SEND.invokeVoid(arguments(match, "toggleFullScreen:", Pointer.NULL));
        }

        /**
         * Sends an AppKit message with a pointer result.
         *
         * @param receiver target object
         * @param selector Objective-C method name
         * @param parameters arguments to the Objective-C method
         * @return returned object pointer
         */
        private static Pointer send(Pointer receiver, String selector, Object... parameters) {
            return SEND.invokePointer(arguments(receiver, selector, parameters));
        }

        /**
         * Creates the receiver, selector, and arguments for an AppKit message.
         *
         * @param receiver target object
         * @param selector Objective-C method name
         * @param parameters arguments to the Objective-C method
         * @return ordered argument array for the runtime
         */
        private static Object[] arguments(Pointer receiver, String selector, Object... parameters) {
            Object[] result = new Object[parameters.length + 2];
            result[0] = receiver;
            result[1] = SELECTOR.invokePointer(new Object[] {selector});
            System.arraycopy(parameters, 0, result, 2, parameters.length);
            return result;
        }
    }
}
