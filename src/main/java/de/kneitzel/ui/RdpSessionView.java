package de.kneitzel.ui;

import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardSource;
import de.kneitzel.model.RdpKeyboardLayout;
import de.kneitzel.runtime.DesktopForward;
import de.kneitzel.runtime.TargetCoordinator;
import de.neitzel.fx.rdp.RdpDesktopView;
import de.neitzel.rdp.RdpClient;
import de.neitzel.rdp.RdpEvent;
import de.neitzel.rdp.RdpOptions;
import de.neitzel.rdp.RdpSession;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.FlowPane;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owns the form, desktop attachment, and lifetimes of attempts in one RDP Dockable. */
public final class RdpSessionView extends DesktopSessionView {
    /** Finds the currently connected SSH target for a forwarded endpoint. */
    private final Supplier<TargetCoordinator> route;

    /** Local input source captured when this tab was opened. */
    private final KeyboardSource keyboardSource;

    /** Rules captured for this endpoint when the tab was opened. */
    private final List<KeyboardRule> keyboardRules;

    /** Concrete layout from the endpoint snapshot. */
    private final RdpKeyboardLayout defaultLayout;

    /** Attempt that may currently receive events. Only the FX thread changes it. */
    private Attempt attempt;

    /** Windows account name for the next sign-in. */
    @FXML private TextField username;

    /** Name of the local Windows computer or Windows domain. */
    @FXML private TextField domain;

    /** Password entry cleared immediately on handoff. */
    @FXML private PasswordField password;

    /** Keyboard mapping used by the desktop adapter. */
    @FXML private ComboBox<RdpKeyboardLayout> layout;

    /** Shows the local source and effective Windows layout, including during sign-in. */
    @FXML private Label keyboardSummary;

    /** Windows credential controls. */
    @FXML private FlowPane login;

    /** Starts a new attempt. */
    @FXML private Button connect;

    /** Cancels the current attempt or disconnects its desktop. */
    @FXML private Button disconnect;

    /** Enters or leaves a dedicated full-screen window. */
    @FXML private Button fullScreen;

    /** Shows progress, activation size, or the terminal result. */
    @FXML private Label status;

    /** NeitzelLib desktop surface with input handling and scaling. */
    @FXML private RdpDesktopView desktop;

    /**
     * Loads the login controls and desktop without starting a connection.
     *
     * @param endpoint endpoint selected in the profile
     * @param keyboardSource configured local source at the time the tab opens
     * @param route lookup for the endpoint's SSH target, or a supplier of null for a direct route
     * @param fullScreenAction docking action for this view
     * @param trackCleanup receiver of asynchronous resource cleanup
     */
    public RdpSessionView(
            DesktopEndpoint endpoint,
            KeyboardSource keyboardSource,
            Supplier<TargetCoordinator> route,
            Runnable fullScreenAction,
            Consumer<CompletableFuture<Void>> trackCleanup) {
        this(endpoint, keyboardSource, List.of(), route, fullScreenAction, trackCleanup);
    }

    /**
     * Loads the login controls and desktop with the endpoint's resolved keyboard rules.
     * @param endpoint endpoint selected in the profile
     * @param keyboardSource configured local source at the time the tab opens
     * @param keyboardRules rules resolved when this tab opens
     * @param route lookup for the endpoint's SSH target, or a supplier of null for a direct route
     * @param fullScreenAction docking action for this view
     * @param trackCleanup receiver of asynchronous resource cleanup
     */
    public RdpSessionView(
            DesktopEndpoint endpoint,
            KeyboardSource keyboardSource,
            List<KeyboardRule> keyboardRules,
            Supplier<TargetCoordinator> route,
            Runnable fullScreenAction,
            Consumer<CompletableFuture<Void>> trackCleanup) {
        super(endpoint, fullScreenAction, trackCleanup);
        this.route = route;
        this.keyboardSource = keyboardSource;
        this.keyboardRules = List.copyOf(keyboardRules);
        defaultLayout = endpoint.keyboardLayout().effective(Locale.getDefault());
        var loader = new FXMLLoader(RdpSessionView.class.getResource("RdpSessionView.fxml"));
        loader.setController(this);
        loader.setRoot(this);
        try {
            loader.load();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load the RDP desktop", e);
        }
    }

    /** Initializes profile defaults and binds command availability to the current attempt. */
    @FXML
    private void initialize() {
        username.setText(Objects.toString(endpoint.username(), ""));
        domain.setText(Objects.toString(endpoint.domain(), ""));
        layout.getItems().setAll(RdpKeyboardLayout.GERMAN, RdpKeyboardLayout.US);
        layout.setValue(defaultLayout);
        keyboardSummary.textProperty().bind(layout.valueProperty()
                .map(target -> "Keyboard: " + keyboardSource + " → " + target
                        + (endpoint.rdpTargetKeys() ? " · Target keys" : "")));
        status.setText("Sign in to " + endpoint.windowsHost());
        connect.disableProperty()
                .bind(
                        running.or(username.textProperty().isEmpty())
                                .or(password.textProperty().isEmpty())
                                .or(layout.valueProperty().isNull()));
        login.visibleProperty().bind(running.not());
        login.managedProperty().bind(login.visibleProperty());
        disconnect.disableProperty().bind(running.not());
        bindDesktopControls(fullScreen, desktop);
    }

    /**
     * Targets the login or the active Windows desktop.
     * @return focus destination for this tab
     */
    @Override
    public Node focusTarget() {
        return active.get() ? desktop : password;
    }

    /** Connects using the form's current Windows login and the endpoint snapshot. */
    @FXML
    private void connect() {
        if (isClosed() || attempt != null || connect.isDisabled()) return;
        String user = username.getText().strip();
        if (user.isEmpty()) {
            status.setText("Enter the Windows account name.");
            return;
        }
        TargetCoordinator owner = endpoint.sshTargetId() == null ? null : route.get();
        if (endpoint.sshTargetId() != null
                && (owner == null
                        || !owner.connected()
                        || owner.state() == TargetCoordinator.State.DISCONNECTING)) {
            status.setText("Connect this profile's SSH target first.");
            return;
        }

        var current = new Attempt(owner, password.getText().toCharArray());
        password.clear();
        attempt = current;
        running.set(true);
        disconnect.setText("Cancel");
        var options =
                new RdpOptions(
                                endpoint.windowsHost(),
                                endpoint.port(),
                                domain.getText().strip(),
                                user,
                                current::takePassword,
                                layout.getValue().resolve(Locale.getDefault()),
                                1280,
                                720,
                                Duration.ofSeconds(60),
                                RdpOptions.Authentication.NTLM_V2)
                        .viaAddress(endpoint.host())
                        .withCertificateApproval(
                                (fingerprint, trusted, subject) ->
                                        approve(current, fingerprint, trusted, subject));
        if (owner == null) {
            startDesktop(current, options);
        } else {
            status.setText("Opening the SSH route…");
            current.forward = owner.openDesktopForward(endpoint);
            current.forward.whenComplete(
                    (lease, error) ->
                            Platform.runLater(
                                    () -> {
                                        if (attempt != current) return;
                                        if (error == null)
                                            startDesktop(
                                                    current,
                                                    options.viaLocalPort(
                                                            lease.address().getPort()));
                                        else
                                            finish(
                                                    current,
                                                    "Could not open the SSH route. "
                                                            + Fx.message(error));
                                    }));
        }
    }

    /**
     * Binds a fresh desktop attachment to the classical NLA session.
     *
     * @param current attempt initiating the session
     * @param options expected Windows name and TCP route for the attempt
     */
    private void startDesktop(Attempt current, RdpOptions options) {
        status.setText("Connecting to Windows…");
        try {
            boolean customKeyboard = keyboardSource != KeyboardSource.LEGACY
                    || endpoint.rdpTargetKeys() || !keyboardRules.isEmpty();
            var keyboard = customKeyboard
                    ? new RdpKeyboard(desktop, keyboardSource, keyboardRules, endpoint.rdpTargetKeys(),
                            options.layout(), status::setText)
                    : null;
            var attachment = desktop.begin(options.layout(), keyboard, event -> report(current, event));
            current.session = RdpClient.connect(options, attachment);
            attachment.bind(current.session);
        } catch (RuntimeException e) {
            finish(current, "Could not start the Windows connection. " + Fx.message(e));
        }
    }

    /**
     * Accepts platform-trusted certificates or waits for a decision on an untrusted, matching leaf.
     * The RDP library checks the Windows name independently before calling this method.
     *
     * @param current attempt requesting trust
     * @param fingerprint leaf certificate SHA-256 fingerprint
     * @param trusted whether the JVM trusts the verified leaf and chain
     * @param subject leaf certificate subject
     * @return whether the worker can acquire credentials and proceed
     * @throws InterruptedException if cancellation interrupts the worker
     */
    private boolean approve(Attempt current, String fingerprint, boolean trusted, String subject)
            throws InterruptedException {
        if (trusted) return true;
        var answer = new CompletableFuture<Boolean>();
        Platform.runLater(
                () -> {
                    if (isClosed() || attempt != current || getScene() == null) {
                        answer.complete(false);
                        return;
                    }
                    ButtonType trust =
                            new ButtonType(
                                    "Trust for this connection", ButtonBar.ButtonData.OK_DONE);
                    var prompt =
                            new Alert(
                                    Alert.AlertType.CONFIRMATION,
                                    subject
                                            + "\n\nSHA-256\n"
                                            + fingerprint
                                            + "\n\n"
                                            + "Compare this fingerprint with the one from your"
                                            + " Windows administrator.",
                                    ButtonType.CANCEL,
                                    trust);
                    prompt.initOwner(getScene().getWindow());
                    prompt.setTitle("Verify Windows certificate");
                    prompt.setHeaderText(endpoint.windowsHost());
                    current.certificatePrompt = prompt;
                    prompt.setOnHidden(
                            event -> {
                                current.certificatePrompt = null;
                                answer.complete(prompt.getResult() == trust);
                            });
                    prompt.show();
                });
        try {
            return answer.get();
        } catch (ExecutionException e) {
            return false;
        }
    }

    /**
     * Updates the active tab from an ordered event delivered on the FX thread.
     *
     * @param current attempt that produced the event
     * @param event lifecycle, desktop or pointer notification
     */
    private void report(Attempt current, RdpEvent event) {
        if (attempt != current) return;
        switch (event) {
            case RdpEvent.Progress progress -> {
                status.setText(
                        switch (progress.stage()) {
                            case CONNECTING -> "Connecting to Windows…";
                            case NEGOTIATING_SECURITY -> "Negotiating RDP security…";
                            case TLS -> "Verifying the Windows certificate…";
                            case AUTHENTICATING -> "Signing in to Windows…";
                            case AUTHENTICATED -> "Credentials accepted. Joining RDP channels…";
                            case LICENSING -> "Checking Remote Desktop licensing…";
                            case ACTIVATING -> "Activating the desktop…";
                            case ACTIVE -> "Connected";
                            case SUSPENDED -> "Waiting for Windows to reactivate the desktop…";
                        });
                if (progress.stage() == RdpEvent.Stage.SUSPENDED) active.set(false);
            }
            case RdpEvent.Activated activation -> {
                status.setText(
                        "Connected · "
                                + activation.desktop().width()
                                + " × "
                                + activation.desktop().height());
                active.set(true);
                disconnect.setText("Disconnect");
                desktop.requestFocus();
            }
            case RdpEvent.Ended end -> finish(current, result(end));
            default -> {
                /* The desktop attachment renders pixels and pointer updates. */
            }
        }
    }

    /**
     * Converts a failure stage into an operator-facing outcome without credentials.
     *
     * @param end final session event
     * @return diagnostic for the finished attempt
     */
    private static String result(RdpEvent.Ended end) {
        return switch (end.reason()) {
            case CANCELLED -> "Connection cancelled.";
            case CLOSED -> "Disconnected.";
            case SERVER_DISCONNECTED -> "Windows ended the session.";
            case CERTIFICATE ->
                    "Windows certificate verification failed. Check the Windows name and"
                            + " certificate trust.";
            case AUTHENTICATION -> "Windows rejected the account or password.";
            case AUTHORIZATION -> "The Windows account is not allowed to use Remote Desktop.";
            case TIMEOUT -> "Windows connection timed out during " + end.stage() + ".";
            case TRANSPORT -> "Connection to Windows failed during " + end.stage() + ".";
            default -> "RDP ended during " + end.stage() + " (" + end.reason() + ").";
        };
    }

    /** Cancels sign-in or disconnects the active Windows desktop. */
    @FXML
    private void disconnect() {
        if (attempt != null)
            finish(attempt, active.get() ? "Disconnected." : "Connection cancelled.");
    }

    /** Triggers the same native full-screen action used by dockable terminals. */
    @FXML
    private void toggleFullScreen() {
        toggleFullScreen(desktop, status);
    }

    /**
     * Stops a desktop when its specific SSH route is being disconnected.
     *
     * @param owner disconnected target
     * @return completion of cleanup for this attempt, or an already completed future
     */
    @Override
    public CompletableFuture<Void> sshDisconnected(TargetCoordinator owner) {
        if (attempt != null && attempt.owner == owner)
            return finish(attempt, "SSH route disconnected.");
        return CompletableFuture.completedFuture(null);
    }

    /** Finishes a forwarded attempt after unexpected SSH connection loss. */
    @Override
    public void checkRoute() {
        if (attempt != null && attempt.owner != null && !attempt.owner.connected())
            sshDisconnected(attempt.owner);
    }

    /**
     * Clears a finished attempt, drops stale events and asynchronously releases its resources.
     *
     * @param current attempt being retired
     * @param message status shown until the next attempt
     * @return completion of connection and forward cleanup
     */
    private CompletableFuture<Void> finish(Attempt current, String message) {
        attempt = null;
        desktop.detach();
        layout.setValue(defaultLayout);
        resetDesktopState(status, message);
        var cleanup = current.close();
        trackCleanup(cleanup);
        return cleanup;
    }

    /** Releases the session and prevents further attempts after tab close. */
    @Override
    public void close() {
        if (!beginClose(password)) return;
        if (attempt != null) finish(attempt, "Closed.");
    }

    /** Owns authentication, attachment resources, and the forward for one attempt. */
    private static final class Attempt {
        /** Underlying SSH target, or null for a direct endpoint. */
        private final TargetCoordinator owner;

        /** Transfers the password once only, after Windows certificate validation. */
        private final AtomicReference<char[]> credential;

        /** Owned listener, including one still being opened. */
        private CompletableFuture<DesktopForward> forward = CompletableFuture.completedFuture(null);

        /** RDP connection opened after the route is ready. */
        private RdpSession session;

        /** Prompt that must be dismissed if the attempt closes. */
        private Alert certificatePrompt;

        /**
         * Captures a transient credential for this attempt.
         *
         * @param owner associated SSH target, or null
         * @param password mutable password transferred to this attempt
         */
        private Attempt(TargetCoordinator owner, char[] password) {
            this.owner = owner;
            credential = new AtomicReference<>(password);
        }

        /**
         * Moves the credential to the worker after certificate validation.
         * @return the password transferred to the library worker
         */
        private char[] takePassword() {
            char[] password = credential.getAndSet(null);
            if (password == null)
                throw new IllegalStateException("RDP authentication was cancelled");
            return password;
        }

        /**
         * Discards pending credentials, interrupts RDP, then releases this attempt's listener.
         *
         * @return completion of cleanup, including a forward that is still being opened
         */
        private CompletableFuture<Void> close() {
            char[] unused = credential.getAndSet(null);
            if (unused != null) Arrays.fill(unused, '\0');
            if (certificatePrompt != null) certificatePrompt.close();
            return CompletableFuture.runAsync(
                    () -> {
                        try {
                            if (session != null) session.close();
                        } finally {
                            DesktopForward lease = forward.handle((ready, error) -> ready).join();
                            if (lease != null) {
                                try {
                                    lease.close();
                                } catch (IOException e) {
                                    throw new CompletionException(e);
                                }
                            }
                        }
                    },
                    Thread::startVirtualThread);
        }
    }
}
