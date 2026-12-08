package de.kneitzel.ui;

import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardSource;
import de.kneitzel.runtime.TargetCoordinator;
import de.kneitzel.runtime.VncConnection;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.layout.HBox;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns the form and frame delivery for a VNC Dockable reached through SSH. */
public final class VncSessionView extends DesktopSessionView {
    /** Finds the currently authenticated SSH target when retrying. */
    private final Supplier<TargetCoordinator> route;

    /** Attempt entitled to update this view. Only the FX thread changes it. */
    private Attempt attempt;

    /** Password entry cleared immediately on handoff. */
    @FXML private PasswordField password;

    /** Authentication controls shown between attempts. */
    @FXML private HBox login;

    /** Cancels negotiation or closes an active desktop. */
    @FXML private Button disconnect;

    /** Enters or leaves the session's full-screen window. */
    @FXML private Button fullScreen;

    /** Displays route, negotiation and session outcomes. */
    @FXML private Label status;

    /** Remote display with separate keyboard and pointer state. */
    @FXML private VncDesktopView desktop;

    /**
     * Loads a dockable VNC viewer without starting network I/O.
     *
     * @param endpoint endpoint selected in the connection tab
     * @param source local keyboard source captured when the tab opens
     * @param rules keyboard rules captured when the tab opens
     * @param route lookup for the endpoint's managed SSH route
     * @param fullScreenAction workspace action for this Dockable
     * @param trackCleanup receiver of asynchronous resource cleanup
     */
    public VncSessionView(
            DesktopEndpoint endpoint,
            KeyboardSource source,
            List<KeyboardRule> rules,
            Supplier<TargetCoordinator> route,
            Runnable fullScreenAction,
            Consumer<CompletableFuture<Void>> trackCleanup) {
        super(endpoint, fullScreenAction, trackCleanup);
        this.route = route;
        var loader = new FXMLLoader(VncSessionView.class.getResource("VncSessionView.fxml"));
        loader.setController(this);
        loader.setRoot(this);
        try {
            loader.load();
            desktop.configureKeyboard(source == KeyboardSource.GERMAN_APPLE, rules);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load the VNC viewer", e);
        }
    }

    /** Binds controls to the route and framebuffer lifecycle. */
    @FXML
    private void initialize() {
        status.setText("Sign in to " + endpoint.name());
        login.visibleProperty().bind(running.not());
        login.managedProperty().bind(login.visibleProperty());
        disconnect.disableProperty().bind(running.not());
        disconnect.textProperty().bind(active.map(value -> value ? "Disconnect" : "Cancel"));
        bindDesktopControls(fullScreen, desktop);
    }

    @Override
    public Node focusTarget() {
        return active.get() ? desktop : password;
    }

    /** Opens the current SSH route and starts the VNC engine on a worker. */
    @FXML
    private void connect() {
        if (isClosed() || attempt != null) return;
        TargetCoordinator owner = route.get();
        if (endpoint.sshTargetId() == null
                || owner == null
                || !owner.connected()
                || owner.state() == TargetCoordinator.State.DISCONNECTING) {
            status.setText("Connect this profile's SSH target first.");
            return;
        }
        var current = new Attempt(owner);
        attempt = current;
        running.set(true);
        status.setText("Opening the SSH route…");
        var forward = owner.openDesktopForward(endpoint);
        forward.thenAccept(
                lease ->
                        Platform.runLater(
                                () -> {
                                    if (attempt == current && !active.get())
                                        status.setText("Negotiating VNC…");
                                }));
        current.connection =
                new VncConnection(forward, password.getText(), frame -> enqueue(current, frame));
        password.clear();
        desktop.attach(current.connection);
        current.connection
                .completion()
                .whenComplete(
                        (message, error) ->
                                Platform.runLater(
                                        () -> {
                                            if (attempt != current) return;
                                            if (!owner.connected())
                                                finish(current, "SSH route disconnected.");
                                            else
                                                finish(
                                                        current,
                                                        error == null
                                                                ? message
                                                                : Fx.message(error));
                                        }));
    }

    /**
     * Coalesces complete frames by keeping only the latest unpublished snapshot per attempt.
     *
     * @param current attempt that produced the frame
     * @param frame complete immutable-to-the-producer snapshot
     */
    private void enqueue(Attempt current, VncConnection.Frame frame) {
        current.latest.set(frame);
        schedulePaint(current);
    }

    /**
     * Posts at most one FX drain while frames arrive from the protocol worker.
     *
     * @param current attempt whose frames can be painted
     */
    private void schedulePaint(Attempt current) {
        if (current.paintQueued.compareAndSet(false, true)) Platform.runLater(() -> paint(current));
    }

    /**
     * Paints a snapshot if that connection is still attached to this tab.
     *
     * @param current attempt whose latest frame is ready
     */
    private void paint(Attempt current) {
        try {
            var frame = current.latest.getAndSet(null);
            if (attempt != current || frame == null) return;
            desktop.paint(frame);
            status.setText("Connected · " + frame.width() + " × " + frame.height());
            if (!active.get()) {
                active.set(true);
                desktop.requestFocus();
            }
        } finally {
            current.paintQueued.set(false);
            if (attempt == current && current.latest.get() != null) schedulePaint(current);
        }
    }

    /** Cancels negotiation or disconnects the active VNC desktop. */
    @FXML
    private void disconnect() {
        if (attempt != null)
            finish(attempt, active.get() ? "Disconnected." : "Connection cancelled.");
    }

    /** Toggles native full screen and returns keyboard focus to the desktop when available. */
    @FXML
    private void toggleFullScreen() {
        toggleFullScreen(desktop, status);
    }

    @Override
    public CompletableFuture<Void> sshDisconnected(TargetCoordinator owner) {
        if (attempt != null && attempt.owner == owner)
            return finish(attempt, "SSH route disconnected.");
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void checkRoute() {
        if (attempt != null && !attempt.owner.connected()) sshDisconnected(attempt.owner);
    }

    /**
     * Resets the view and retires the socket and its owned forwarding lease.
     *
     * @param current finished VNC attempt
     * @param message terminal status for this view
     * @return completion of cleanup
     */
    private CompletableFuture<Void> finish(Attempt current, String message) {
        attempt = null;
        current.latest.set(null);
        desktop.detach();
        resetDesktopState(status, message);
        current.connection.close();
        var cleanup = current.connection.completion().thenAccept(ignored -> {});
        trackCleanup(cleanup);
        return cleanup;
    }

    @Override
    public void close() {
        if (!beginClose(password)) return;
        if (attempt != null) finish(attempt, "Closed.");
    }

    /** Holds one independent attachment token and its coalesced frame queue. */
    private static final class Attempt {
        /** SSH session that owns this attempt's local listener. */
        private final TargetCoordinator owner;

        /** Connection and its resources once the route has been requested. */
        private VncConnection connection;

        /** Latest unpublished snapshot supplied by Vernacular's worker. */
        private final AtomicReference<VncConnection.Frame> latest = new AtomicReference<>();

        /** Whether a paint runnable is already pending on the FX thread. */
        private final AtomicBoolean paintQueued = new AtomicBoolean();

        /**
         * Associates the new attempt with the SSH session used for its route.
         *
         * @param owner authenticated coordinator at the start of this attempt
         */
        private Attempt(TargetCoordinator owner) {
            this.owner = owner;
        }
    }
}
