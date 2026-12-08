package de.kneitzel.ui;

import com.techsenger.jeditermfx.core.model.JediTerminal;
import com.techsenger.jeditermfx.core.util.TermSize;

import de.kneitzel.model.KeyboardRule;
import de.kneitzel.runtime.SshShell;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Owns the terminal widget and the lifetime of one shell Dockable. */
public final class SshTerminalView extends BorderPane {
    /** Initial geometry used before the terminal surface has been laid out. */
    private static final TermSize INITIAL_SIZE = new TermSize(80, 24);

    /** Starts the chosen interactive connection once the view is placed. */
    private final ShellOpener opener;

    /** Initial status shown once the connector is ready for input. */
    private final String readyMessage;

    /** Terminal renderer and its emulator worker. */
    private final SshTerminalWidget terminal;

    /** Displays opening, disconnect, and shell exit results. */
    private final Label status = new Label("Opening terminal…");

    /** Session connector installed only after the shell opens. */
    private SshTtyConnector connector;

    /** The shell open operation, including any result that arrives after closing. */
    private CompletableFuture<SshShell> opening;

    /** Completion of the shell cleanup requested by tab close. */
    private CompletableFuture<Void> cleanup = CompletableFuture.completedFuture(null);

    /** Prevents late connection results from attaching to closed content. */
    private boolean closed;

    /**
     * Creates the terminal view without starting network I/O.
     *
     * @param opener opens the chosen connection outside the FX thread
     * @param readyMessage initial status after the shell attaches
     * @param appleOptionText whether Option can generate text
     * @param keyboardRules resolved replacements for this shell
     * @param toggleFullScreen action for this Dockable's window
     */
    public SshTerminalView(ShellOpener opener, String readyMessage, boolean appleOptionText,
                           List<KeyboardRule> keyboardRules, Runnable toggleFullScreen) {
        this.opener = opener;
        this.readyMessage = readyMessage;
        terminal = new SshTerminalWidget(appleOptionText, keyboardRules);
        setCenter(terminal.getPane());
        Button fullScreen = new Button();
        var host = sceneProperty().flatMap(Scene::windowProperty);
        var fullScreenMode =
                host.flatMap(
                        window ->
                                window instanceof Stage stage ? stage.fullScreenProperty() : null);
        fullScreen
                .textProperty()
                .bind(
                        fullScreenMode
                                .map(active -> active ? "Exit Full Screen" : "Full Screen")
                                .orElse("Full Screen"));
        host.flatMap(Window::focusedProperty)
                .addListener(
                        (property, previous, focused) -> {
                            if (Boolean.TRUE.equals(focused)
                                    && Boolean.TRUE.equals(fullScreenMode.getValue()))
                                focusTarget().requestFocus();
                        });
        fullScreen.setOnAction(
                event -> {
                    try {
                        toggleFullScreen.run();
                        Platform.runLater(
                                () -> {
                                    if (!closed && getScene() != null) focusTarget().requestFocus();
                                });
                    } catch (IllegalStateException failure) {
                        status.setText(failure.getMessage());
                    }
                });
        HBox controls = new HBox(8, fullScreen, status);
        controls.setPadding(new Insets(4, 8, 4, 8));
        setTop(controls);
    }

    /**
     * Checks whether a keyboard-rule target can be encoded in a terminal.
     * @param key virtual target key
     * @param modifiers requested target modifiers
     * @return whether the entire target chord can be sent as terminal input
     */
    public static boolean supportsKeyboardChord(KeyCode key, Set<KeyCode> modifiers) {
        return SshTerminalWidget.supportsChord(key, modifiers);
    }

    /** Creates an interactive shell with the terminal's measured geometry. */
    @FunctionalInterface
    public interface ShellOpener {
        /**
         * Opens a shell without blocking the FX thread.
         *
         * @param columns terminal width in cells
         * @param rows terminal height in cells
         * @return the shell or an asynchronous connection error
         */
        CompletableFuture<SshShell> open(int columns, int rows);

        /** Cancels any pending opening without waiting on the JavaFX thread. */
        default void cancel() {}
    }

    /**
     * Opens the PTY after the Dockable has been placed.
     *
     * @param name label for JediTermFX's I/O worker
     */
    public void start(String name) {
        if (closed || opening != null) return;
        TermSize measured = terminal.getTerminalPanel().getTerminalSizeFromComponent();
        TermSize size =
                measured == null ? INITIAL_SIZE : JediTerminal.ensureTermMinimumSize(measured);
        opening = opener.open(size.getColumns(), size.getRows());
        opening.whenComplete(
                (shell, error) ->
                        Platform.runLater(
                                () -> {
                                    if (closed) return;
                                    if (error != null) {
                                        status.setText(
                                                "Could not open terminal: " + Fx.message(error));
                                        return;
                                    }
                                    connector = new SshTtyConnector(shell, name);
                                    terminal.setTtyConnector(connector);
                                    terminal.addListener(
                                            widget -> {
                                                String message = connector.endMessage();
                                                Platform.runLater(
                                                        () -> {
                                                            if (!closed) status.setText(message);
                                                        });
                                            });
                                    status.setText(readyMessage);
                                    shell.watchStatus(message -> Platform.runLater(() -> {
                                        if (!closed && shell.connected()) status.setText(message);
                                    }));
                                    terminal.start();
                                }));
    }

    /**
     * Locates the input surface that receives terminal keys.
     * @return the terminal canvas used as the Dockable's focus target
     */
    public Node focusTarget() {
        return terminal.getTerminalPanel().getCanvas();
    }

    /**
     * Stops the emulator and releases the shell, including one still being opened.
     *
     * @return completion of shell cleanup outside the FX thread
     */
    public CompletableFuture<Void> close() {
        if (closed) return cleanup;
        closed = true;
        opener.cancel();
        terminal.close();
        if (opening != null)
            cleanup =
                    opening.handle((shell, error) -> shell)
                            .thenAcceptAsync(
                                    shell -> {
                                        if (shell != null) shell.close();
                                    },
                                    Thread::startVirtualThread);
        return cleanup;
    }
}
