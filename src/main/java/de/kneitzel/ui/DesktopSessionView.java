package de.kneitzel.ui;

import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.runtime.TargetCoordinator;

import javafx.application.Platform;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.BorderPane;
import javafx.stage.Window;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** A dockable desktop view the workspace can focus and release with its SSH route. */
public abstract class DesktopSessionView extends BorderPane implements AutoCloseable {
    /** Endpoint snapshot for this view's attempts. */
    protected final DesktopEndpoint endpoint;
    /** Whether an attempt is running or still negotiating. */
    protected final SimpleBooleanProperty running = new SimpleBooleanProperty();
    /** Whether the desktop is ready for input. */
    protected final SimpleBooleanProperty active = new SimpleBooleanProperty();
    /** Docking action that changes the native full-screen state. */
    private final Runnable fullScreenAction;
    /** Receives cleanup work so the application can await it during Quit. */
    private final Consumer<CompletableFuture<Void>> cleanupObserver;
    /** Whether input focus should return to the desktop when this window is reactivated. */
    private boolean restoreFocus;
    /** Whether close has permanently retired the Dockable. */
    private boolean closed;

    /**
     * Initializes the state shared by both desktop protocols.
     * @param endpoint endpoint selected when the view opened
     * @param fullScreenAction docking action for this Dockable
     * @param cleanupObserver receiver of asynchronous resource cleanup
     */
    protected DesktopSessionView(DesktopEndpoint endpoint, Runnable fullScreenAction,
                                 Consumer<CompletableFuture<Void>> cleanupObserver) {
        this.endpoint = endpoint;
        this.fullScreenAction = fullScreenAction;
        this.cleanupObserver = cleanupObserver;
    }

    /**
     * Determines whether the view belongs to the SSH target, including before sign-in.
     * @param targetId identity of the target being disconnected
     * @return whether the endpoint's route uses this target
     */
    public final boolean usesSshTarget(String targetId) {
        return targetId.equals(endpoint.sshTargetId());
    }

    /**
     * Binds full-screen availability and maintains desktop focus across native windows.
     * @param fullScreen session's full-screen button
     * @param desktop keyboard input surface
     */
    protected final void bindDesktopControls(Button fullScreen, Node desktop) {
        SessionFullScreen.bindButton(fullScreen, active);
        sceneProperty().flatMap(Scene::windowProperty).flatMap(Window::focusedProperty)
                .addListener((property, previous, focused) -> {
                    if (!active.get() || getScene() == null) return;
                    if (Boolean.FALSE.equals(focused) && getScene().getFocusOwner() == desktop) {
                        restoreFocus = true;
                        requestFocus();
                    } else if (Boolean.TRUE.equals(focused) && restoreFocus) {
                        restoreFocus = false;
                        desktop.requestFocus();
                    }
                });
    }

    /**
     * Runs the native full-screen action and restores keyboard focus when possible.
     * @param desktop keyboard input surface
     * @param status diagnostic label in this view
     */
    protected final void toggleFullScreen(Node desktop, Label status) {
        try {
            fullScreenAction.run();
            Platform.runLater(() -> {
                if (!closed && active.get()) desktop.requestFocus();
            });
        } catch (IllegalStateException e) {
            status.setText(Fx.message(e));
        }
    }

    /**
     * Resets the shared controls after a protocol detaches its desktop.
     * @param status diagnostic label in this view
     * @param message result of the attempt
     */
    protected final void resetDesktopState(Label status, String message) {
        restoreFocus = false;
        active.set(false);
        running.set(false);
        status.setText(message);
    }

    /**
     * Tracks a protocol's detached resources until they close.
     * @param cleanup completion of the attempt cleanup
     */
    protected final void trackCleanup(CompletableFuture<Void> cleanup) {
        cleanupObserver.accept(cleanup);
    }

    /**
     * Checks whether this Dockable has been permanently closed.
     * @return whether new events and connections must be ignored
     */
    protected final boolean isClosed() {
        return closed;
    }

    /**
     * Retires the view once and clears credentials that were never submitted.
     * @param password transient login control
     * @return whether the caller should release the remaining protocol resources
     */
    protected final boolean beginClose(PasswordField password) {
        if (closed) return false;
        closed = true;
        password.clear();
        return true;
    }

    /**
     * Locates the keyboard target when the Dockable is activated.
     * @return the control that should receive focus
     */
    public abstract Node focusTarget();

    /**
     * Ends any active attempt that uses the specified SSH connection.
     *
     * @param target connection that is being closed
     * @return cleanup completion, or an already completed future if unrelated
     */
    public abstract CompletableFuture<Void> sshDisconnected(TargetCoordinator target);

    /** Checks whether the active attempt's SSH route has been lost. */
    public abstract void checkRoute();

    /** Releases the view and its active attempt. */
    @Override
    public abstract void close();
}
