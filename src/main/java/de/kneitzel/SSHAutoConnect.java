package de.kneitzel;

import de.kneitzel.config.*;
import de.kneitzel.model.*;
import de.kneitzel.runtime.*;
import de.kneitzel.security.*;
import de.kneitzel.ui.*;
import de.neitzel.fx.docking.*;
import de.neitzel.fx.tray.TraySupport;

import javafx.application.*;
import javafx.beans.binding.Bindings;
import javafx.collections.*;
import javafx.fxml.FXMLLoader;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.*;

/** JavaFX application; persisted settings, editor drafts and active sessions are separate. */
public class SSHAutoConnect extends Application {
    /** Main docking destination shared by connection and session views. */
    private static final DockTarget SESSION_AREA = DockTarget.area("sessions");
    /** Identifies the reusable connection controls in the workspace. */
    private static final DockableId CONNECTION_VIEW = new DockableId("connection");
    /** Runs blocking configuration, connection and transfer work off the FX thread. */
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();
    /** Checks established SSH sessions for loss of connectivity. */
    private final ScheduledExecutorService poller =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread t = new Thread(r, "ssh-status");
                        t.setDaemon(true);
                        return t;
                    });
    /** Encrypts or unlocks credentials when persistence is requested. */
    private final CredentialProtection protection;
    /** Loads and commits the versioned application configuration. */
    private final ConfigurationRepository repository;
    /** Location of the legacy configuration inspected during first run. */
    private final Path legacyFile;
    /** Desktop integration used to install or remove the tray icon. */
    private final TraySupport.Backend trayBackend;
    /** Session credentials indexed by target identity. */
    private final Map<String, Credentials> credentials = new HashMap<>();
    /** Owns active connection lifecycles by target identity. */
    private final Map<String, TargetCoordinator> coordinators = new HashMap<>();
    /** Tracks targets whose dependent views and SSH transport are still closing. */
    private final ObservableMap<String, CompletableFuture<Void>> disconnectingTargets =
            FXCollections.observableHashMap();
    /** Links open terminal Dockables to the SSH target that owns their channels. */
    private final Map<DockableId, TargetCoordinator> terminalOwners = new HashMap<>();
    /** Terminal views still available to the docking workspace. */
    private final Set<SshTerminalView> openTerminals = new HashSet<>();
    /** Terminal shutdown operations still running after their Dockables close. */
    private final Set<CompletableFuture<Void>> terminalCleanup = new HashSet<>();
    /** Desktop views associated with their dockable session IDs. */
    private final Map<DockableId, DesktopSessionView> desktopViews = new HashMap<>();
    /** Browser views owned by the active docking workspace. */
    private final Set<KvmSessionView> kvmViews = new HashSet<>();
    /** Browser views still closing their native clients. */
    private final Set<CompletableFuture<Void>> kvmCleanup = new HashSet<>();
    /** Desktop sessions and forwarding listeners still being closed. */
    private final Set<CompletableFuture<Void>> desktopCleanup = new HashSet<>();
    /** Distinguishes multiple open desktop sessions for one profile. */
    private long desktopNumber;
    /** Files views remain associated with the connection that opened them. */
    private final Map<TargetCoordinator, OpenFiles> fileViews = new HashMap<>();
    /**
     * Identifies the Files Dockable owned by a connection.
     *
     * @param id identity in the docking workspace
     * @param view browser and transfer history for the connection
     */
    private record OpenFiles(DockableId id, FilesView view) {}
    /** Gives each terminal session a distinct window identity. */
    private long terminalNumber;
    /** Most recent coordinator snapshots used to render connection details. */
    private final Map<String, TargetCoordinator.Snapshot> states = new HashMap<>();
    /** Editor components retained by profile identity. */
    private final Map<String, SshConfigForm> forms = new HashMap<>();
    // Reuse released editor Components to bound NeitzelLib's global model cache by peak editor
    // count.
    /** Released components available for reuse with a new draft. */
    private final Deque<SshConfigForm> freeForms = new ArrayDeque<>();
    /** Window containing the profile list and session controls. */
    private Stage stage;
    /** Manages session views in the main window and floating windows. */
    private DockingManager docking;
    /** Window containing the active profile draft. */
    private Stage editor;
    /** Pending action for committing the editor draft. */
    private Runnable editorSave;
    /** Pending action for abandoning the editor draft. */
    private Runnable editorDiscard;
    /** Tests whether the current profile editor contains unsaved changes. */
    private BooleanSupplier editorDirty;
    /** Manages access to the application while its window is hidden. */
    private TraySupport tray;
    /** Last accepted application configuration. */
    private AppConfig config = new AppConfig();
    /** Whether a load error protects the original configuration from writes. */
    private boolean recovery;
    /** Whether legacy entries are still awaiting operator review. */
    private boolean migration;
    /** Whether the quit sequence has begun. */
    private boolean closing;
    /** Whether a configuration write is in flight. */
    private boolean saving;
    /** Whether a startup issue requires a visible window. */
    private boolean startupAttention;
    /** Whether a successful save should continue a pending quit. */
    private boolean quitAfterSave;
    /** Selectable list of configured profiles. */
    private final ListView<Profile> profiles = new ListView<>();
    /** Displays the selected target's session and forwarding details. */
    private final TextArea details = new TextArea();
    /** Displays operation results and errors. */
    private final Label status = new Label("Loading configuration…");
    /** RDP endpoint to open from the selected profile. */
    private final ComboBox<DesktopEndpoint> rdpEndpoint = new ComboBox<>();
    /** Opens the chosen Windows endpoint in a Dockable. */
    private final Button openRdp = new Button("Open RDP");
    /** VNC endpoint to open from the selected profile. */
    private final ComboBox<DesktopEndpoint> vncEndpoint = new ComboBox<>();
    /** Opens the chosen VNC endpoint in a Dockable. */
    private final Button openVnc = new Button("Open VNC");
    /** KVM device selected in the current profile. */
    private final ComboBox<KvmEndpoint> kvmEndpoint = new ComboBox<>();
    /** Opens the selected KVM console once its dockable adapter is available. */
    private final Button openKvm = new Button("Open KVM");
    /** Selector for a named command on the current target. */
    private final ComboBox<NamedCommand> command = new ComboBox<>();
    /** Starts the selected target's SSH session. */
    private final Button connect = new Button("Connect");
    /** Opens a terminal on the selected authenticated SSH connection. */
    private final Button embeddedTerminal = new Button("New terminal");
    /** Starts a separate OpenSSH login with X11 forwarding. */
    private final Button x11Terminal = new Button("X11 Terminal");
    /** Browses the selected authenticated SSH connection. */
    private final Button files = new Button("Files");
    /** Requests cleanup and closure of the selected session. */
    private final Button disconnect = new Button("Disconnect");
    /** Resumes incomplete setup operations on a connected target. */
    private final Button retry = new Button("Retry failed setup");
    /** Executes the selected named command. */
    private final Button run = new Button("Run command");
    /** Requests cancellation of the running command. */
    private final Button cancel = new Button("Cancel command");
    /** Opens SSH transports for newly connected targets. */
    private final SshTransport.Factory transport;

    /** Creates the application using platform configuration and credential storage. */
    public SSHAutoConnect() {
        this(
                new ConfigurationRepository(ConfigurationRepository.defaultPath()),
                new CredentialProtection(new NativeKeyStore()),
                Path.of(System.getProperty("user.home"), ".sshAutoConnect-configs.json"),
                null,
                null);
    }

    /**
     * Creates the application with selectable persistence, transport and tray services.
     *
     * @param repository application configuration repository
     * @param protection service for protecting persisted credentials
     * @param legacyFile path checked for an optional legacy configuration
     * @param transport factory for SSH session operations
     * @param trayBackend operating system tray integration
     */
    SSHAutoConnect(
            ConfigurationRepository repository,
            CredentialProtection protection,
            Path legacyFile,
            SshTransport.Factory transport,
            TraySupport.Backend trayBackend) {
        this.repository = repository;
        this.protection = protection;
        this.legacyFile = legacyFile;
        this.transport =
                transport == null
                        ? JschTransport.factory(
                                Path.of(System.getProperty("user.home"), ".ssh", "known_hosts"),
                                (host, fingerprint) ->
                                        Fx.call(
                                                () -> {
                                                    startupAttention = true;
                                                    stage.show();
                                                    return Fx.confirm(
                                                            "Trust SSH server?",
                                                            host
                                                                    + "\n"
                                                                    + fingerprint
                                                                    + "\n"
                                                                    + "Trust this unknown server"
                                                                    + " and save its key?");
                                                }))
                        : transport;
        this.trayBackend = trayBackend;
    }

    @Override
    public void start(Stage primary) {
        stage = primary;
        KvmSessionView.setBrowserQuitAction(this::requestQuit);
        Platform.setImplicitExit(false);
        command.setPrefWidth(260);
        command.setPromptText("Select a command");
        configureDesktopControl(rdpEndpoint, openRdp, "rdpEndpoint", "Select a Windows endpoint");
        configureDesktopControl(vncEndpoint, openVnc, "vncEndpoint", "Select a VNC endpoint");
        kvmEndpoint.setId("kvmEndpoint");
        kvmEndpoint.setPromptText("Select a KVM endpoint");
        kvmEndpoint.setPrefWidth(260);
        openKvm.disableProperty().bind(kvmEndpoint.valueProperty().isNull().or(kvmEndpoint.disableProperty()));
        openKvm.setOnAction(event -> {
            try {
                openSelectedKvm();
            } catch (RuntimeException | LinkageError failure) {
                System.getLogger(SSHAutoConnect.class.getName()).log(System.Logger.Level.WARNING,
                        "Could not open the KVM console", failure);
                status.setText("Could not open the KVM console. " + Fx.message(failure));
            }
        });
        stage.setTitle("SSH Auto Connect");
        stage.getIcons().add(new Image(SSHAutoConnect.class.getResource("/icon.png").toExternalForm()));
        details.setEditable(false);
        details.setWrapText(true);
        profiles.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> refresh());
        MenuItem saveReview = new MenuItem("Accept migration");
        saveReview.setVisible(false);
        saveReview.setOnAction(event -> saveConfiguration(config, () -> {
            migration = false;
            saveReview.setVisible(false);
            status.setText("Migration accepted. Original file preserved, including plaintext passwords.");
            autoConnect();
        }));
        connect.setOnAction(e -> connectSelected(false));
        embeddedTerminal.setOnAction(e -> openSelectedTerminal());
        x11Terminal.setOnAction(e -> openSelectedX11Terminal());
        files.setOnAction(e -> openSelectedFiles());
        disconnect.setOnAction(e -> disconnectSelected());
        retry.setOnAction(
                e -> {
                    TargetCoordinator c = selectedCoordinator();
                    if (c != null
                            && Fx.confirm(
                                    "Retry incomplete setup",
                                    "Only failed/incomplete setup will run. Interrupted commands"
                                            + " may already have had remote effects. Continue?"))
                        observe(c.retry());
                });
        run.setOnAction(
                e -> {
                    TargetCoordinator c = selectedCoordinator();
                    NamedCommand cmd = command.getValue();
                    if (c != null && cmd != null) observe(c.run(cmd.getId()));
                });
        cancel.setOnAction(
                e -> {
                    TargetCoordinator c = selectedCoordinator();
                    if (c != null) c.cancelCommand();
                });
        Button upload = button("Upload", () -> transfer(true)),
                download = button("Download", () -> transfer(false)),
                terminal = button("External terminal", this::terminal);
        var noSshTarget = Bindings.createBooleanBinding(
                () -> selected() == null || selected().sshTarget() == null,
                profiles.getSelectionModel().selectedItemProperty());
        upload.disableProperty().bind(noSshTarget);
        download.disableProperty().bind(noSshTarget);
        terminal.disableProperty().bind(noSshTarget);
        Label terminalNote =
                new Label(
                        "External terminals authenticate independently and remain open after"
                                + " disconnect.");
        terminalNote.setWrapText(true);
        VBox right =
                new VBox(
                        10,
                        new HBox(6, connect, disconnect, retry),
                        new HBox(6, command, run, cancel),
                        new HBox(6, files, upload, download),
                        new HBox(6, embeddedTerminal, x11Terminal, terminal),
                        new HBox(6, rdpEndpoint, openRdp),
                        new HBox(6, vncEndpoint, openVnc),
                        new HBox(6, kvmEndpoint, openKvm),
                        terminalNote,
                        details);
        VBox.setVgrow(details, Priority.ALWAYS);
        right.setPadding(new Insets(12));
        FXMLLoader loader = new FXMLLoader(SSHAutoConnect.class.getResource("/de/kneitzel/ui/MainShell.fxml"));
        BorderPane root;
        try {
            root = loader.load();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load the connection workspace", e);
        }
        StackPane profileListHost = (StackPane) loader.getNamespace().get("profileListHost");
        profileListHost.getChildren().add(profileSidebar());
        DockPane sessionDock = (DockPane) loader.getNamespace().get("sessionDock");
        var application = new Menu("Application", null,
                menuItem("Application settings", this::applicationSettings), saveReview,
                new SeparatorMenuItem(), menuItem("Quit", this::requestQuit));
        var profile = new Menu("Profile", null, profileMenuItems());
        var view = new Menu("View", null, menuItem("Connection", () -> showConnection(right)));
        var menuBar = new MenuBar(application, profile, view);
        menuBar.setId("mainMenu");
        root.setTop(menuBar);
        root.setBottom(status);
        BorderPane.setMargin(status, new Insets(8));
        stage.setScene(new Scene(root, 1080, 680));
        root.setDisable(true);
        // The split pane skin inserts its items into the Scene.
        stage.show();
        DockingOptions dockingOptions = new DockingOptions();
        dockingOptions.setMainWindowCloseMode(MainWindowCloseMode.APPLICATION_COORDINATED);
        dockingOptions.setFallbackTarget(SESSION_AREA);
        dockingOptions.setFloatingWindowCustomizer(window -> {
            window.setTitle("SSH Auto Connect");
            window.getIcons().addAll(stage.getIcons());
        });
        docking = DockingManager.attach(stage, sessionDock, dockingOptions);
        showConnection(right);
        stage.setOnCloseRequest(
                e -> {
                    e.consume();
                    requestQuit();
                });
        CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                boolean exists = Files.exists(repository.path());
                                AppConfig loaded = repository.load();
                                Path legacy = legacyFile;
                                return !exists && Files.exists(legacy)
                                        ? LegacyMigration.read(legacy)
                                        : new LegacyMigration.Review(loaded, Map.of(), List.of());
                            } catch (Exception e) {
                                throw new CompletionException(e);
                            }
                        },
                        background)
                .whenComplete(
                        (review, error) ->
                                Platform.runLater(
                                        () -> {
                                            if (closing) return;
                                            root.setDisable(false);
                                            if (error != null) {
                                                recovery = true;
                                                status.setText(
                                                        "Configuration recovery required: "
                                                                + repository.path());
                                                Fx.error(Fx.message(error));
                                            } else {
                                                config = review.config();
                                                credentials.putAll(review.credentials());
                                                migration = !review.notices().isEmpty();
                                                status.setText(
                                                        migration
                                                                ? String.join(" ", review.notices())
                                                                : repository.path().toString());
                                            }
                                            profiles.setItems(
                                                    FXCollections.observableArrayList(
                                                            config.getProfiles()));
                                            saveReview.setVisible(migration);
                                            if (!config.getProfiles().isEmpty())
                                                profiles.getSelectionModel().selectFirst();
                                            try {
                                                var image =
                                                        javax.imageio.ImageIO.read(
                                                                SSHAutoConnect.class.getResource(
                                                                        "/icon.png"));
                                                tray =
                                                        trayBackend == null
                                                                ? TraySupport.attach(
                                                                        stage,
                                                                        image,
                                                                        "SSH Auto Connect",
                                                                        () -> {
                                                                            requestQuit();
                                                                            return false;
                                                                        },
                                                                        () -> {})
                                                                : TraySupport.attach(
                                                                        stage,
                                                                        image,
                                                                        "SSH Auto Connect",
                                                                        () -> {
                                                                            requestQuit();
                                                                            return false;
                                                                        },
                                                                        () -> {},
                                                                        trayBackend);
                                                tray.availableProperty()
                                                        .addListener(
                                                                (o, a, available) -> {
                                                                    if (available
                                                                            && config
                                                                                    .isStartInTray()
                                                                            && !migration
                                                                            && !recovery
                                                                            && !closing
                                                                            && !startupAttention)
                                                                        stage.hide();
                                                                });
                                                if (tray.isAvailable()
                                                        && config.isStartInTray()
                                                        && !migration
                                                        && !recovery) stage.hide();
                                            } catch (Exception e) {
                                                stage.show();
                                                status.setText(
                                                        "Tray unavailable. Use Quit in this"
                                                                + " window.");
                                            }
                                            if (!migration && !recovery) autoConnect();
                                            refresh();
                                        }));
        poller.scheduleAtFixedRate(
                () ->
                        Platform.runLater(
                                () ->
                                        coordinators
                                                .values()
                                                .forEach(TargetCoordinator::pollConnection)),
                2,
                2,
                TimeUnit.SECONDS);
    }

    /**
     * Opens a session view or activates the existing Dockable with the same ID.
     *
     * @param id identity of the view for the duration of the session
     * @param factory creates the content and its resource callbacks for a new view
     * @return docking outcome, including a diagnostic for a rejected open
     */
    ActionResult openSessionView(DockableId id, Supplier<? extends Dockable> factory) {
        return docking.open(id, factory, SESSION_AREA);
    }

    /** Opens another interactive terminal on the selected authenticated target. */
    private void openSelectedTerminal() {
        var target = selectedCoordinator();
        var profile = selected();
        if (profile == null || !canOpenSshView(target)) return;
        openTerminal(profile, "Terminal", target, target::openShell, "Connected");
    }

    /** Opens an independent X11 terminal using the saved display policy. */
    private void openSelectedX11Terminal() {
        Profile profile = selected();
        if (profile == null || profile.sshTarget() == null || closing) return;
        SshConfig settings = Configurations.copy(profile.sshTarget(), SshConfig.class);
        Credentials cached = credentials.get(settings.getId());
        var keyboard = x11Keyboard(settings);
        var opening = new X11Opening(settings, () -> {
            if (cached != null) return cached;
            if (settings.getEncryptedCredentials() == null) return null;
            return protection.decrypt(settings.getId(), settings.getEncryptedCredentials());
        }, stage, keyboard);
        openTerminal(profile, "X11 Terminal", null, opening, "SSH connected");
    }

    /**
     * Resolves the local keyboard settings for an X11 display before opening a new connection.
     * @param target profile settings that select the virtual layout and replacements
     * @return detached keyboard settings for this display
     */
    private X11Keyboard x11Keyboard(SshConfig target) {
        return new X11Keyboard(config.getKeyboardSource(), target.getX11KeyboardLayout(),
                config.resolveKeyboardRules(target.getKeyboardRuleSetId()));
    }

    /**
     * Creates a dockable terminal using the given shell factory.
     *
     * @param profile profile supplying the name and keyboard settings
     * @param kind terminal type shown in the title
     * @param target underlying JSch connection to track, or null for an independent client
     * @param opener starts this terminal's shell
     * @param readyMessage initial status after the connector attaches
     */
    private void openTerminal(Profile profile, String kind, TargetCoordinator target,
                              SshTerminalView.ShellOpener opener, String readyMessage) {
        long number = ++terminalNumber;
        String title = profile.getName() + " — " + kind + " " + number;
        DockableId id = new DockableId("terminal-" + number);
        boolean appleOptionText = config.getKeyboardSource() == KeyboardSource.GERMAN_APPLE
                && !config.isTerminalOptionAsMeta();
        var keyboardRules = config.resolveKeyboardRules(profile.sshTarget().getKeyboardRuleSetId());
        ActionResult result = openSessionView(id, () -> {
            var view = new SshTerminalView(opener, readyMessage, appleOptionText, keyboardRules,
                    () -> SessionFullScreen.toggle(docking, id, title));
            Dockable dockable = new Dockable(id, view);
            dockable.setTitle(title);
            dockable.setFocusTarget(view::focusTarget);
            dockable.setOnDiscarded(() -> releaseTerminal(view));
            dockable.setOnClosed(() -> {
                terminalOwners.remove(id);
                releaseTerminal(view);
            });
            return dockable;
        });
        if (result instanceof ActionResult.Applied) {
            if (target != null) terminalOwners.put(id, target);
            docking.findDockable(id).ifPresent(dockable -> {
                var view = (SshTerminalView) dockable.getContent();
                openTerminals.add(view);
                Platform.runLater(() -> view.start(title));
            });
        } else if (result instanceof ActionResult.Rejected rejected) {
            status.setText(docking.describeFailure(rejected.failure()));
        }
    }

    /**
     * Releases a view and retains its cleanup future until the shell actually closes.
     *
     * @param view terminal whose Dockable is closing
     */
    private void releaseTerminal(SshTerminalView view) {
        openTerminals.remove(view);
        CompletableFuture<Void> cleanup = view.close();
        terminalCleanup.add(cleanup);
        cleanup.whenComplete((unused, failure) ->
                Platform.runLater(() -> terminalCleanup.remove(cleanup)));
    }

    /**
     * Configures a protocol selector and its open action.
     *
     * @param selector desktop endpoints for the selected profile
     * @param open action button for the selector
     * @param id selector identity in the connection view
     * @param prompt selector placeholder
     */
    private void configureDesktopControl(ComboBox<DesktopEndpoint> selector, Button open,
                                         String id, String prompt) {
        selector.setPromptText(prompt);
        selector.setPrefWidth(260);
        selector.setId(id);
        var routeClosing = Bindings.createBooleanBinding(
                () -> isDesktopRouteClosing(selector.getValue()), selector.valueProperty(),
                disconnectingTargets);
        open.disableProperty().bind(
                selector.valueProperty().isNull().or(selector.disableProperty()).or(routeClosing));
        open.setOnAction(event -> openSelectedDesktop(selector.getValue()));
    }

    /**
     * Opens a desktop session for an endpoint belonging to the selected profile.
     *
     * @param endpoint endpoint selected in the connection view
     */
    private void openSelectedDesktop(DesktopEndpoint endpoint) {
        Profile profile = selected();
        if (profile == null || endpoint == null || !profile.getDesktopEndpoints().contains(endpoint)
                || closing || recovery || migration || isDesktopRouteClosing(endpoint)) return;
        long number = ++desktopNumber;
        var protocol = endpoint.protocol();
        String title = profile.getName() + " — " + endpoint.name() + " · " + protocol + " " + number;
        DockableId id = new DockableId(protocol.name().toLowerCase(Locale.ROOT) + "-" + number);
        ActionResult result = openSessionView(id, () -> {
            Supplier<TargetCoordinator> route = () -> coordinators.get(endpoint.sshTargetId());
            Runnable fullScreen = () -> SessionFullScreen.toggle(docking, id, title);
            DesktopSessionView view = switch (protocol) {
                case RDP -> new RdpSessionView(
                        endpoint, config.getKeyboardSource(), config.resolveKeyboardRules(endpoint.keyboardRuleSetId()),
                        route, fullScreen, this::trackDesktopCleanup);
                case VNC -> new VncSessionView(
                        endpoint, config.getKeyboardSource(), config.resolveKeyboardRules(endpoint.keyboardRuleSetId()),
                        route, fullScreen,
                        this::trackDesktopCleanup);
            };
            Dockable dockable = new Dockable(id, view);
            dockable.setTitle(title);
            dockable.setFocusTarget(view::focusTarget);
            dockable.setOnDiscarded(view::close);
            dockable.setOnClosed(() -> {
                desktopViews.remove(id);
                view.close();
            });
            return dockable;
        });
        if (result instanceof ActionResult.Applied)
            docking.findDockable(id).ifPresent(dockable ->
                    desktopViews.put(id, (DesktopSessionView) dockable.getContent()));
        else if (result instanceof ActionResult.Rejected rejected)
            status.setText(docking.describeFailure(rejected.failure()));
    }

    /** Opens the selected device in an independent browser owned by its dockable. */
    private void openSelectedKvm() {
        Profile profile = selected();
        KvmEndpoint endpoint = kvmEndpoint.getValue();
        if (profile == null || endpoint == null || !profile.getKvmEndpoints().contains(endpoint)
                || closing || recovery || migration) return;

        DockableId id = new DockableId("kvm-" + endpoint.id());
        String title = profile.getName() + " — " + endpoint.name() + " · KVM";
        ActionResult result = openSessionView(id, () -> {
            var view = new KvmSessionView(endpoint.uri(), () -> SessionFullScreen.toggle(docking, id, title),
                    cleanup -> trackSessionCleanup(kvmCleanup, cleanup));
            Dockable dockable = new Dockable(id, view);
            dockable.setTitle(title);
            dockable.setFocusTarget(view::focusTarget);
            dockable.setOnDiscarded(view::close);
            dockable.setOnClosed(() -> {
                kvmViews.remove(view);
                view.close();
            });
            return dockable;
        });
        if (result instanceof ActionResult.Applied) {
            docking.findDockable(id).ifPresent(dockable -> kvmViews.add((KvmSessionView) dockable.getContent()));
        } else if (result instanceof ActionResult.Rejected rejected) {
            status.setText(docking.describeFailure(rejected.failure()));
        }
    }

    /**
     * Checks whether a saved desktop endpoint depends on an SSH target that is closing.
     * @param endpoint selected desktop endpoint, or null if nothing is selected
     * @return whether the endpoint's route is still being disconnected
     */
    private boolean isDesktopRouteClosing(DesktopEndpoint endpoint) {
        return endpoint != null && disconnectingTargets.containsKey(endpoint.sshTargetId());
    }

    /**
     * Checks whether an SSH connection can accept new Files or terminal work.
     * @param target selected SSH target, if available
     * @return whether the target has a live connection and its views can be opened
     */
    private boolean canOpenSshView(TargetCoordinator target) {
        return target != null && target.connected() && !closing
                && target.state() != TargetCoordinator.State.CONNECTING
                && !disconnectingTargets.containsKey(target.targetId());
    }

    /**
     * Tracks desktop cleanup so application quit can wait for owned forwards to close.
     *
     * @param cleanup completion of the attempt's cleanup
     */
    private void trackDesktopCleanup(CompletableFuture<Void> cleanup) {
        trackSessionCleanup(desktopCleanup, cleanup);
    }

    /**
     * Retains a closing session until its resources have been released.
     * @param pending close operations owned by the session type
     * @param cleanup completion of this session
     */
    private void trackSessionCleanup(Set<CompletableFuture<Void>> pending, CompletableFuture<Void> cleanup) {
        pending.add(cleanup);
        cleanup.whenComplete((unused, failure) -> Platform.runLater(() -> {
            pending.remove(cleanup);
            if (failure != null)
                System.getLogger(SSHAutoConnect.class.getName()).log(System.Logger.Level.WARNING,
                        "Could not finish session cleanup", failure);
        }));
    }

    /**
     * Updates an endpoint selector while preserving a still-available choice.
     *
     * @param profile currently selected profile, or null
     * @param protocol desktop protocol offered by the selector
     * @param selector controls for that protocol
     */
    private void refreshDesktopEndpoints(Profile profile, DesktopProtocol protocol,
                                         ComboBox<DesktopEndpoint> selector) {
        List<DesktopEndpoint> endpoints = profile == null ? List.of()
                : profile.getDesktopEndpoints().stream()
                        .filter(endpoint -> endpoint.protocol() == protocol).toList();
        refreshEndpointChoices(endpoints, selector, DesktopEndpoint::id);
    }

    /**
     * Refreshes the endpoints available on a selector while keeping a still-valid choice.
     *
     * @param <T> endpoint type used by the selector
     * @param endpoints endpoints belonging to the currently selected profile
     * @param selector control offering those endpoints
     * @param identity stable endpoint ID for preserving a selection after a profile edit
     */
    private <T> void refreshEndpointChoices(List<T> endpoints, ComboBox<T> selector,
                                             Function<T, String> identity) {
        if (!selector.getItems().equals(endpoints)) {
            T previous = selector.getValue();
            selector.getItems().setAll(endpoints);
            if (endpoints.isEmpty()) {
                selector.getSelectionModel().clearSelection();
                selector.setValue(null);
            } else {
                T selected = previous == null ? endpoints.getFirst()
                        : endpoints.stream().filter(endpoint -> identity.apply(endpoint).equals(identity.apply(previous)))
                                .findFirst().orElse(endpoints.getFirst());
                selector.getSelectionModel().select(selected);
            }
        }
        selector.setDisable(endpoints.isEmpty() || recovery || migration || closing);
    }

    /** Opens the Files browser on the selected SSH session. */
    private void openSelectedFiles() {
        var target = selectedCoordinator();
        var profile = selected();
        if (profile == null || !canOpenSshView(target)) return;
        var id = new DockableId("files-" + profile.sshTarget().getId());
        var result = openSessionView(id, () -> {
            var view = new FilesView(target);
            var dockable = new Dockable(id, view);
            dockable.setTitle(profile.getName() + " — Files");
            dockable.setOnDiscarded(view::close);
            dockable.setOnClosed(() -> {
                fileViews.remove(target);
                view.close();
            });
            return dockable;
        });
        if (result instanceof ActionResult.Applied)
            docking.findDockable(id).ifPresent(dockable ->
                    fileViews.put(target, new OpenFiles(id, (FilesView) dockable.getContent())));
        else if (result instanceof ActionResult.Rejected rejected)
            status.setText(docking.describeFailure(rejected.failure()));
    }

    /**
     * Releases a Files view when its owning connection is retired.
     *
     * @param target owning connection
     */
    private void closeFilesView(TargetCoordinator target) {
        OpenFiles open = fileViews.get(target);
        if (open != null) docking.requestTabClose(open.id());
    }

    /**
     * Opens the existing SSH controls without creating a second copy.
     *
     * @param controls the connection panel for the selected profile
     */
    private void showConnection(VBox controls) {
        ActionResult result = openSessionView(CONNECTION_VIEW, () -> {
            Dockable connection = new Dockable(CONNECTION_VIEW, controls);
            connection.setTitle("Connection");
            connection.setMainWindowOnly(true);
            return connection;
        });
        if (result instanceof ActionResult.Rejected rejected)
            status.setText(docking.describeFailure(rejected.failure()));
    }

    /**
     * Builds a button wired to the supplied action.
     *
     * @param text label displayed on the button
     * @param action operation to invoke when the action is confirmed
     * @return button configured with its text and action
     */
    private Button button(String text, Runnable action) {
        Button b = new Button(text);
        b.setOnAction(e -> action.run());
        return b;
    }

    /** Builds a profile list with shortcuts and a context menu for the selected row. */
    private VBox profileSidebar() {
        profiles.setId("profiles");
        var context = new ContextMenu(profileMenuItems());
        profiles.setContextMenu(context);
        profiles.setCellFactory(list -> {
            var cell = new ListCell<Profile>() {
                /** {@inheritDoc} */
                @Override protected void updateItem(Profile item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : item.getName());
                }
            };
            cell.addEventFilter(ContextMenuEvent.CONTEXT_MENU_REQUESTED, event -> {
                if (event.isKeyboardTrigger()) return;
                if (cell.isEmpty()) profiles.getSelectionModel().clearSelection();
                else profiles.getSelectionModel().clearAndSelect(cell.getIndex());
            });
            return cell;
        });
        var add = profileButton("New profile", "＋", this::addProfile);
        add.getStyleClass().add("profile-add");
        var edit = profileButton("Edit", "⚙", this::editSelected);
        var delete = profileButton("Delete / exclude", "−", this::deleteSelected);
        var noSelection = profiles.getSelectionModel().selectedItemProperty().isNull();
        edit.disableProperty().bind(noSelection);
        delete.disableProperty().bind(noSelection);
        var actions = new HBox(6, add, edit, delete);
        actions.getStyleClass().add("profile-actions");
        var sidebar = new VBox(profiles, actions);
        sidebar.getStylesheets().add(SSHAutoConnect.class
                .getResource("/de/kneitzel/ui/main-shell.css").toExternalForm());
        VBox.setVgrow(profiles, Priority.ALWAYS);
        return sidebar;
    }

    /** Creates independent menu items for the menu bar and the profile context menu. */
    private MenuItem[] profileMenuItems() {
        var add = menuItem("New profile", this::addProfile);
        var edit = menuItem("Edit", this::editSelected);
        var delete = menuItem("Delete / exclude", this::deleteSelected);
        var noSelection = profiles.getSelectionModel().selectedItemProperty().isNull();
        edit.disableProperty().bind(noSelection);
        delete.disableProperty().bind(noSelection);
        return new MenuItem[] {add, edit, delete};
    }

    /**
     * Builds an icon-only action with a visible tooltip and an accessible name.
     * @param text name of the action
     * @param symbol icon shown in the profile bar
     * @param action profile operation
     * @return configured button
     */
    private Button profileButton(String text, String symbol, Runnable action) {
        var button = button(text, action);
        button.setGraphic(new Label(symbol));
        button.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        button.setTooltip(new Tooltip(text));
        button.setAccessibleText(text);
        button.getStyleClass().add("profile-action");
        return button;
    }

    /**
     * Creates a menu entry that invokes an existing application action.
     * @param text label displayed in the menu
     * @param action operation to invoke
     * @return configured menu item
     */
    private static MenuItem menuItem(String text, Runnable action) {
        var item = new MenuItem(text);
        item.setOnAction(event -> action.run());
        return item;
    }

    /**
     * Reads the current selection from the profile list.
     *
     * @return selected profile or null if none is selected
     */
    private Profile selected() {
        return profiles.getSelectionModel().getSelectedItem();
    }

    /**
     * Looks up the coordinator for the currently selected target.
     *
     * @return selected target's coordinator or null if unavailable
     */
    private TargetCoordinator selectedCoordinator() {
        SshConfig target = selected() == null ? null : selected().sshTarget();
        return target == null ? null : coordinators.get(target.getId());
    }

    /** Starts sessions for configured targets that opt into startup connections. */
    private void autoConnect() {
        for (Profile p : config.getProfiles()) {
            SshConfig target = p.sshTarget();
            if (target != null && target.isAutoConnect()) connect(target, true);
        }
    }

    /**
     * Connects the currently selected profile when it has an available target.
     *
     * @param automatic whether startup initiated the connection
     */
    private void connectSelected(boolean automatic) {
        Profile p = selected();
        if (p != null && p.sshTarget() != null) connect(p.sshTarget(), automatic);
    }

    /**
     * Obtains credentials and begins setup for the requested target.
     *
     * @param target SSH target for the operation
     * @param automatic whether startup initiated the connection
     */
    private void connect(SshConfig target, boolean automatic) {
        if (disconnectingTargets.containsKey(target.getId())) return;
        if (recovery || migration || closing) {
            Fx.error("Resolve configuration recovery or accept migration first");
            return;
        }
        TargetCoordinator old = coordinators.get(target.getId());
        if (old != null && (old.connected() || old.busy())) return;
        if (old != null) {
            closeFilesView(old);
            old.close();
        }
        var owner = new AtomicReference<TargetCoordinator>();
        TargetCoordinator c =
                new TargetCoordinator(
                        target,
                        transport,
                        snapshot ->
                                Platform.runLater(
                                        () -> {
                                            if (coordinators.get(target.getId()) == owner.get()) {
                                                states.put(target.getId(), snapshot);
                                                refresh();
                                            }
                                        }),
                        x11Keyboard(target));
        owner.set(c);
        coordinators.put(target.getId(), c);
        obtainCredentials(
                target,
                automatic,
                value -> {
                    if (value != null) observe(c.connect(value));
                });
    }

    /**
     * Uses session or stored credentials and requests input when appropriate.
     *
     * @param target SSH target for the operation
     * @param automatic whether startup initiated the connection
     * @param ready continuation receiving the available credentials
     */
    private void obtainCredentials(
            SshConfig target, boolean automatic, Consumer<Credentials> ready) {
        Credentials cached = credentials.get(target.getId());
        if (cached != null) {
            ready.accept(cached);
            return;
        }
        if (target.getEncryptedCredentials() != null) {
            status.setText("Unlocking saved credentials…");
            CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    return protection.decrypt(
                                            target.getId(), target.getEncryptedCredentials());
                                } catch (Exception e) {
                                    throw new CompletionException(e);
                                }
                            },
                            background)
                    .whenComplete(
                            (value, error) ->
                                    Platform.runLater(
                                            () -> {
                                                if (error == null) {
                                                    credentials.put(target.getId(), value);
                                                    ready.accept(value);
                                                } else {
                                                    startupAttention = true;
                                                    stage.show();
                                                    status.setText(
                                                            "Authentication required; encrypted"
                                                                    + " data preserved");
                                                    if (automatic) {
                                                        ready.accept(null);
                                                    } else promptCredentials(target, ready);
                                                }
                                            }));
            return;
        }
        // An unencrypted key can authenticate unattended. Password/passphrase targets need user
        // entry.
        if (automatic) {
            if (target.getPrivateKeyPath() != null && !target.getPrivateKeyPath().isBlank()) {
                ready.accept(Credentials.EMPTY);
            } else {
                startupAttention = true;
                stage.show();
                status.setText(target.getName() + ": Authentication required");
                ready.accept(null);
            }
            return;
        }
        promptCredentials(target, ready);
    }

    /**
     * Opens the credentials dialog and continues when the operator confirms.
     *
     * @param target SSH target for the operation
     * @param ready continuation receiving the available credentials
     */
    private void promptCredentials(SshConfig target, Consumer<Credentials> ready) {
        stage.show();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Authenticate: " + target.getName());
        PasswordField password = new PasswordField(), passphrase = new PasswordField();
        dialog.getDialogPane()
                .setContent(
                        new VBox(
                                8,
                                new Label("Login password (leave blank for key authentication)"),
                                password,
                                new Label("Private-key passphrase"),
                                passphrase));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            Credentials value = new Credentials(password.getText(), passphrase.getText());
            credentials.put(target.getId(), value);
            ready.accept(value);
        } else ready.accept(null);
        password.clear();
        passphrase.clear();
    }

    /** Requests orderly cleanup of the selected target's session. */
    private void disconnectSelected() {
        TargetCoordinator c = selectedCoordinator();
        if (c != null
                && (!c.transferring()
                        || Fx.confirm("Disconnect?", "Cancel pending transfers and disconnect?")))
            observe(disconnectTarget(c));
    }

    /**
     * Releases the target's terminal and desktop sessions and disconnects its transport.
     *
     * @param target the SSH target to disconnect
     * @return completion of the target cleanup
     */
    private CompletableFuture<Void> disconnectTarget(TargetCoordinator target) {
        String targetId = target.targetId();
        var pending = disconnectingTargets.get(targetId);
        if (pending != null) return pending;
        var completion = new CompletableFuture<Void>();
        disconnectingTargets.put(targetId, completion);
        List<CompletableFuture<?>> cleanup = new ArrayList<>();
        var views = terminalOwners.entrySet().stream()
                .filter(entry -> entry.getValue() == target)
                .map(Map.Entry::getKey)
                .toList();
        for (DockableId id : views) cleanup.add(docking.requestTabClose(id).toCompletableFuture());
        OpenFiles open = fileViews.get(target);
        if (open != null) {
            open.view().disconnected();
            cleanup.add(docking.requestTabClose(open.id()).toCompletableFuture());
        }
        var routedDesktops = desktopViews.entrySet().stream()
                .filter(entry -> entry.getValue().usesSshTarget(targetId))
                .map(Map.Entry::getKey)
                .toList();
        for (DockableId id : routedDesktops) {
            cleanup.add(desktopViews.get(id).sshDisconnected(target));
            cleanup.add(docking.requestTabClose(id).toCompletableFuture());
        }
        cleanup.add(target.disconnect(config.getCleanupTimeoutSeconds()));
        refresh();
        CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new))
                .whenComplete((unused, failure) -> Platform.runLater(() -> {
                    disconnectingTargets.remove(targetId);
                    refresh();
                    if (failure == null) completion.complete(null);
                    else completion.completeExceptionally(failure);
                }));
        return completion;
    }

    /**
     * Releases a removed SSH target after the replacement profile has been saved.
     *
     * @param target original target removed by the profile edit
     */
    private void retireTarget(SshConfig target) {
        String id = target.getId();
        TargetCoordinator coordinator = coordinators.remove(id);
        states.remove(id);
        credentials.remove(id);
        if (coordinator != null) {
            observe(disconnectTarget(coordinator).whenComplete(
                    (unused, error) -> Platform.runLater(coordinator::close)));
        }
    }

    /**
     * Reports asynchronous operation errors on the application thread.
     *
     * @param future asynchronous operation to observe
     */
    private void observe(CompletableFuture<?> future) {
        future.exceptionally(
                error -> {
                    Platform.runLater(
                            () -> {
                                startupAttention = true;
                                stage.show();
                                Fx.error(Fx.message(error));
                            });
                    return null;
                });
    }

    /** Synchronizes displayed actions and details with the current selection and session. */
    private void refresh() {
        Profile p = selected();
        SshConfig configured = p == null ? null : p.sshTarget();
        TargetCoordinator c = selectedCoordinator();
        boolean connected = c != null && c.connected(), busy = c != null && c.busy();
        boolean disconnecting = configured != null && disconnectingTargets.containsKey(configured.getId());
        connect.setDisable(configured == null || connected || busy || disconnecting || recovery || migration || closing);
        embeddedTerminal.setDisable(!canOpenSshView(c));
        files.setDisable(embeddedTerminal.isDisabled());
        x11Terminal.setDisable(configured == null || recovery || migration || closing);
        refreshDesktopEndpoints(p, DesktopProtocol.RDP, rdpEndpoint);
        refreshDesktopEndpoints(p, DesktopProtocol.VNC, vncEndpoint);
        refreshEndpointChoices(p == null ? List.of() : p.getKvmEndpoints(), kvmEndpoint, KvmEndpoint::id);
        desktopViews.values().forEach(DesktopSessionView::checkRoute);
        fileViews.forEach((owner, open) -> {
            if (!owner.connected()) open.view().disconnected();
        });
        disconnect.setDisable(c == null || (!connected && !busy) || disconnecting || closing);
        retry.setDisable(!connected || busy || disconnecting || closing);
        run.setDisable(!connected || busy || disconnecting || closing);
        cancel.setDisable(!busy || closing);
        List<NamedCommand> commands =
                configured == null
                        ? List.of()
                        : c != null && connected
                                ? c.settings().getCommands()
                                : configured.getCommands();
        String chosen = command.getValue() == null ? null : command.getValue().getId();
        command.getItems().setAll(commands);
        if (chosen != null)
            commands.stream()
                    .filter(v -> v.getId().equals(chosen))
                    .findFirst()
                    .ifPresent(command::setValue);
        if (command.getValue() == null && !commands.isEmpty())
            command.getSelectionModel().selectFirst();
        if (p == null) {
            details.setText("Create a profile to configure SSH, remote desktops or KVM devices.");
            return;
        }
        StringBuilder text = new StringBuilder(p.getName()).append("\n");
        if (!p.getDesktopEndpoints().isEmpty()) {
            text.append("\nRemote desktops:\n");
            for (DesktopEndpoint endpoint : p.getDesktopEndpoints()) {
                text.append(endpoint).append(" — ").append(endpoint.host()).append(":")
                        .append(endpoint.port())
                        .append(endpoint.sshTargetId() == null ? " (direct)" : " (via SSH)").append("\n");
            }
            text.append("\n");
        }
        if (!p.getKvmEndpoints().isEmpty()) {
            text.append("\nKVM devices\n");
            for (KvmEndpoint endpoint : p.getKvmEndpoints()) {
                text.append(endpoint.name()).append(" — ").append(endpoint.url()).append("\n");
            }
        }
        if (configured == null) {
            details.setText(text.toString());
            return;
        }
        SshConfig t = c != null && c.connected() ? c.settings() : configured;
        TargetCoordinator.Snapshot s = states.get(t.getId());
        text.append(t.getUsername()).append("@").append(t.getHostname())
                .append(":").append(t.getPort()).append("\n");
        if (s != null) {
            text.append(s.state())
                    .append(s.busy() ? " — working" : "")
                    .append("\n")
                    .append(s.message())
                    .append("\n\nForwardings:\n");
            for (PortMapping m : t.getPortMappings())
                text.append(m)
                        .append(": ")
                        .append(s.mappings().getOrDefault(m.getId(), "Not started"))
                        .append("\n");
            text.append("\nCommand results:\n");
            s.commands()
                    .forEach(
                            (id, result) ->
                                    text.append(label(t, id))
                                            .append(": ")
                                            .append(result.outcome())
                                            .append(" (exit ")
                                            .append(result.exitCode())
                                            .append(")\n")
                                            .append(result.output())
                                            .append("\n\n"));
        } else text.append("Not connected");
        details.setText(text.toString());
    }

    /**
     * Resolves a command or mapping identifier for presentation.
     *
     * @param target SSH target for the operation
     * @param id command or lifecycle assignment identifier from the coordinator snapshot
     * @return display label for the requested command or mapping
     */
    private String label(SshConfig target, String id) {
        if (id.startsWith("manual:"))
            return target.getCommands().stream()
                    .filter(c -> ("manual:" + c.getId()).equals(id))
                    .map(NamedCommand::getName)
                    .findFirst()
                    .orElse(id);
        String assignmentId = id.startsWith("cleanup:") ? id.substring(8) : id;
        List<CommandAssignment> assignments = new ArrayList<>(target.getAssignments());
        target.getPortMappings().forEach(m -> assignments.addAll(m.getAssignments()));
        return assignments.stream()
                .filter(a -> a.getId().equals(assignmentId))
                .findFirst()
                .map(
                        a ->
                                a.getEvent()
                                        + " / "
                                        + target.getCommands().stream()
                                                .filter(c -> c.getId().equals(a.getCommandId()))
                                                .map(NamedCommand::getName)
                                                .findFirst()
                                                .orElse("Command"))
                .orElse(id);
    }

    /** Opens an editor for a new profile. */
    private void addProfile() {
        if (recovery || closing) return;
        Profile p = new Profile();
        p.getTargets().add(new SshConfig());
        edit(p, true);
    }

    /** Opens the selected profile for editing. */
    private void editSelected() {
        if (selected() != null && !recovery && !closing) edit(selected(), false);
    }

    /**
     * Prepares credentials and opens the draft for the specified profile.
     *
     * @param profile profile selected for editing
     * @param isNew whether the draft represents a new profile
     */
    private void edit(Profile profile, boolean isNew) {
        if (editor != null) {
            editor.toFront();
            return;
        }
        SshConfig target = profile.sshTarget();
        if (target == null) {
            openEditor(profile, isNew, Credentials.EMPTY);
            return;
        }
        // Editing must remain possible without unlocking saved credentials. Blank fields retain
        // ciphertext.
        Consumer<Credentials> open =
                value -> openEditor(profile, isNew, value == null ? Credentials.EMPTY : value);
        Credentials cached = credentials.get(target.getId());
        if (cached != null || target.getEncryptedCredentials() == null)
            open.accept(cached == null ? Credentials.EMPTY : cached);
        else
            CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    return protection.decrypt(
                                            target.getId(), target.getEncryptedCredentials());
                                } catch (Exception e) {
                                    return null;
                                }
                            },
                            background)
                    .thenAccept(value -> Platform.runLater(() -> open.accept(value)));
    }

    /**
     * Creates or reuses a form and wires save and discard to the editor window.
     *
     * @param profile profile selected for editing
     * @param isNew whether the draft represents a new profile
     * @param initial credentials used to initialize the transient editor fields
     */
    private void openEditor(Profile profile, boolean isNew, Credentials initial) {
        if (editor != null || closing || saving) return;
        SshConfig previousTarget = profile.sshTarget();
        SshConfig target = previousTarget == null ? new SshConfig() : previousTarget;
        SshConfigForm form =
                forms.computeIfAbsent(
                        profile.getId(),
                        id -> freeForms.isEmpty() ? SshConfigForm.create() : freeForms.pop());
        form.load(profile.getName(), target, initial);
        Stage window = new Stage();
        editor = window;
        window.initOwner(stage);
        window.initModality(Modality.WINDOW_MODAL);
        window.setTitle("Edit profile");
        CheckBox sshEnabled = new CheckBox("Enable SSH target");
        sshEnabled.setSelected(previousTarget != null);
        var endpoints = new DesktopEndpointsForm(
                profile.getDesktopEndpoints(), target, sshEnabled.selectedProperty(), config);
        var targetRules = KeyboardRulesPane.connectionPicker(config, target.getKeyboardRuleSetId());
        var x11Note = new Label("System X11 uses the local X server’s keyboard settings.");
        x11Note.setWrapText(true);
        var keyboardTab = new Tab("Keyboard", new VBox(8,
                new Label("Rule set for SSH and the integrated X11 display"), targetRules, x11Note));
        var tabs = form.getSettingsTabs();
        tabs.getTabs().add(keyboardTab);
        var sshTabs = List.copyOf(tabs.getTabs());
        var desktopTab = new Tab("Desktop endpoints", endpoints);
        var kvmDevices = new KvmEndpointsForm(profile.getKvmEndpoints());
        var kvmTab = new Tab("KVM endpoints", kvmDevices);
        tabs.getTabs().addAll(desktopTab, kvmTab);
        for (Tab tab : sshTabs) tab.disableProperty().bind(sshEnabled.selectedProperty().not());
        sshEnabled.selectedProperty().addListener((property, before, enabled) -> {
            if (!enabled && sshTabs.contains(tabs.getSelectionModel().getSelectedItem()))
                tabs.getSelectionModel().select(desktopTab);
        });
        if (sshEnabled.isSelected()) tabs.getSelectionModel().select(sshTabs.getFirst());
        else tabs.getSelectionModel().select(profile.getDesktopEndpoints().isEmpty()
                && !profile.getKvmEndpoints().isEmpty() ? kvmTab : desktopTab);
        editorDirty = () -> sshEnabled.isSelected() != (previousTarget != null)
                || form.dirty() || !endpoints.values().equals(profile.getDesktopEndpoints())
                || !kvmDevices.values().equals(profile.getKvmEndpoints())
                || !Objects.equals(targetRules.selectedId(), target.getKeyboardRuleSetId());
        Button save = new Button(migration ? "Apply to migration review" : "Save"),
                discard = new Button("Cancel");
        Label note =
                new Label(
                        "Changes apply after reconnecting. Blank locked credentials retain their"
                                + " encrypted values.");
        note.setWrapText(true);
        note.visibleProperty().bind(sshEnabled.selectedProperty());
        note.managedProperty().bind(note.visibleProperty());
        Runnable releaseEditor =
                () -> {
                    form.clearSecrets();
                    window.hide();
                    tabs.getTabs().removeAll(desktopTab, kvmTab, keyboardTab);
                    for (Tab tab : sshTabs) tab.disableProperty().unbind();
                    editor = null;
                    editorDirty = null;
                    editorSave = null;
                    editorDiscard = null;
                };
        editorDiscard =
                () -> {
                    releaseEditor.run();
                    quitAfterSave = false;
                    if (isNew) {
                        forms.remove(profile.getId());
                        freeForms.push(form);
                    }
                };
        editorSave =
                () -> {
                    try {
                        SshConfig value = sshEnabled.isSelected() ? form.value() : null;
                        if (value != null) value.setKeyboardRuleSetId(targetRules.selectedId());
                        Credentials entered = value == null ? Credentials.EMPTY : form.credentials();
                        AppConfig candidate = Configurations.copy(config, AppConfig.class);
                        Profile edited = Configurations.copy(profile, Profile.class);
                        edited.setName(form.profileName());
                        edited.getTargets().clear();
                        if (value != null) edited.getTargets().add(value);
                        edited.setDesktopEndpoints(endpoints.values());
                        edited.setKvmEndpoints(kvmDevices.values());
                        if (isNew) candidate.getProfiles().add(edited);
                        else candidate.getProfiles().set(index(candidate, profile.getId()), edited);
                        if (value != null && !value.isSaveCredentials()) value.setEncryptedCredentials(null);
                        if (migration) {
                            AppConfig entry = new AppConfig();
                            entry.setKeyboardRuleSets(candidate.getKeyboardRuleSets());
                            entry.setDefaultKeyboardRuleSetId(candidate.getDefaultKeyboardRuleSetId());
                            entry.getProfiles().add(edited);
                            Configurations.validate(entry);
                            KeyboardRulesPane.validateCompatibility(entry);
                        } else {
                            Configurations.validate(candidate);
                            KeyboardRulesPane.validateCompatibility(candidate);
                        }
                        Runnable done =
                                () -> {
                                    if (value != null && (!entered.equals(Credentials.EMPTY)
                                            || value.getEncryptedCredentials() == null))
                                        credentials.put(value.getId(), entered);
                                    config = candidate;
                                    profiles.setItems(
                                            FXCollections.observableArrayList(
                                                    config.getProfiles()));
                                    profiles.getSelectionModel().select(edited);
                                    releaseEditor.run();
                                    if (value == null && previousTarget != null) retireTarget(previousTarget);
                                    refresh();
                                    if (quitAfterSave) {
                                        quitAfterSave = false;
                                        shutdown();
                                        return;
                                    }
                                    TargetCoordinator c = value == null ? null : coordinators.get(value.getId());
                                    if (c != null
                                            && c.connected()
                                            && (!Configurations.same(previousTarget, value)
                                                || !entered.equals(initial))
                                            && Fx.confirm(
                                                    "Reconnect?",
                                                    "Saved changes apply after reconnecting."
                                                            + " Reconnect now?"))
                                        observe(
                                                disconnectTarget(c)
                                                        .thenRun(
                                                                () ->
                                                                        Platform.runLater(
                                                                                () ->
                                                                                        connect(
                                                                                                value,
                                                                                                false))));
                                };
                        if (migration) {
                            done.run();
                            return;
                        }
                        boolean changed = !entered.equals(initial);
                        save.setDisable(true);
                        window.getScene().getRoot().setDisable(true);
                        saving = true;
                        CompletableFuture.runAsync(
                                        () -> {
                                            try {
                                                if (value != null && value.isSaveCredentials()
                                                        && (changed
                                                                || value.getEncryptedCredentials()
                                                                        == null)) {
                                                    SecretEnvelope envelope =
                                                            value.getEncryptedCredentials();
                                                    try {
                                                        value.setEncryptedCredentials(
                                                                protection.encrypt(
                                                                        value.getId(),
                                                                        entered,
                                                                        envelope));
                                                    } catch (Exception e) {
                                                        if (envelope != null
                                                                && Fx.confirm(
                                                                        "Replace saved"
                                                                                + " credentials?",
                                                                        "The original encryption"
                                                                            + " key could not be"
                                                                            + " used. Replace these"
                                                                            + " saved credentials"
                                                                            + " with the values you"
                                                                            + " entered?"))
                                                            value.setEncryptedCredentials(
                                                                    protection.encrypt(
                                                                            value.getId(),
                                                                            entered,
                                                                            null));
                                                        else throw e;
                                                    }
                                                }
                                                repository.save(candidate);
                                            } catch (Exception e) {
                                                throw new CompletionException(e);
                                            }
                                        },
                                        background)
                                .whenComplete(
                                        (unused, error) ->
                                                Platform.runLater(
                                                        () -> {
                                                            saving = false;
                                                            save.setDisable(false);
                                                            window.getScene()
                                                                    .getRoot()
                                                                    .setDisable(false);
                                                            if (error != null)
                                                                Fx.error(Fx.message(error));
                                                            else done.run();
                                                        }));
                    } catch (Exception e) {
                        Fx.error(Fx.message(e));
                    }
                };
        save.setOnAction(e -> editorSave.run());
        discard.setOnAction(e -> editorDiscard.run());
        VBox body = new VBox(10, sshEnabled, form, note, new HBox(8, save, discard));
        body.setPadding(new Insets(12));
        VBox.setVgrow(form, Priority.ALWAYS);
        window.setScene(new Scene(body, 680, 630));
        window.setOnCloseRequest(
                e -> {
                    e.consume();
                    closeEditor(false);
                });
        window.show();
    }

    /**
     * Finds the position of a profile by its stable identifier.
     *
     * @param document configuration containing the profile
     * @param id stable profile identifier to locate
     * @return profile position or a negative value if absent
     */
    private int index(AppConfig document, String id) {
        for (int i = 0; i < document.getProfiles().size(); i++)
            if (document.getProfiles().get(i).getId().equals(id)) return i;
        throw new IllegalArgumentException("Profile no longer exists");
    }

    /**
     * Resolves unsaved changes before closing the editor.
     *
     * @param quit whether to continue shutdown after closing the editor
     */
    private void closeEditor(boolean quit) {
        if (saving) return;
        if (editor == null) {
            if (quit) shutdown();
            return;
        }
        if (!editorDirty.getAsBoolean()) {
            editorDiscard.run();
            if (quit) shutdown();
            return;
        }
        Alert dialog =
                new Alert(
                        Alert.AlertType.CONFIRMATION,
                        "Save changes before closing?",
                        ButtonType.YES,
                        ButtonType.NO,
                        ButtonType.CANCEL);
        dialog.setHeaderText("Unsaved profile");
        ButtonType answer = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (answer == ButtonType.NO) {
            editorDiscard.run();
            if (quit) shutdown();
        } else if (answer == ButtonType.YES) {
            quitAfterSave = quit;
            editorSave.run();
        }
    }

    /** Confirms and persists removal of the selected profile. */
    private void deleteSelected() {
        Profile p = selected();
        if (p == null
                || recovery
                || closing
                || !Fx.confirm(
                        migration ? "Exclude entry?" : "Delete profile?",
                        p.getName()
                                + ": "
                                + (migration
                                        ? "Explicitly exclude this legacy entry? The original file"
                                                + " is preserved."
                                        : "Delete this profile and disconnect its session?")))
            return;
        SshConfig target = p.sshTarget();
        TargetCoordinator c = target == null ? null : coordinators.get(target.getId());
        CompletableFuture<Void> stopped =
                c == null
                        ? CompletableFuture.completedFuture(null)
                        : disconnectTarget(c);
        stopped.whenComplete(
                (unused, error) ->
                        Platform.runLater(
                                () -> {
                                    if (error != null) {
                                        Fx.error(Fx.message(error));
                                        return;
                                    }
                                    AppConfig candidate =
                                            Configurations.copy(config, AppConfig.class);
                                    candidate
                                            .getProfiles()
                                            .removeIf(v -> v.getId().equals(p.getId()));
                                    Runnable done =
                                            () -> {
                                                config = candidate;
                                                if (c != null) c.close();
                                                if (target != null) {
                                                    credentials.remove(target.getId());
                                                    coordinators.remove(target.getId());
                                                    states.remove(target.getId());
                                                }
                                                SshConfigForm form = forms.remove(p.getId());
                                                if (form != null) {
                                                    form.clearSecrets();
                                                    freeForms.push(form);
                                                }
                                                profiles.setItems(
                                                        FXCollections.observableArrayList(
                                                                config.getProfiles()));
                                                refresh();
                                            };
                                    if (migration) done.run();
                                    else saveConfiguration(candidate, done);
                                }));
    }

    /** Opens the application-level startup, cleanup and keyboard settings. */
    private void applicationSettings() {
        if (recovery || closing) return;
        Dialog<AppConfig> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle("Application settings");
        CheckBox trayOnly = new CheckBox("Start in system tray only");
        trayOnly.setSelected(config.isStartInTray());
        TextField timeout = new TextField("" + config.getCleanupTimeoutSeconds());
        ComboBox<KeyboardSource> keyboardSource = new ComboBox<>();
        keyboardSource.getItems().setAll(KeyboardSource.values());
        keyboardSource.setValue(config.getKeyboardSource());
        keyboardSource.setAccessibleText("Local keyboard input source");
        var keyboardRules = new KeyboardRulesPane(config);
        CheckBox terminalMeta = new CheckBox("Use Option as Meta in SSH terminals (Escape prefix)");
        terminalMeta.setSelected(config.isTerminalOptionAsMeta());
        var error = new Label();
        error.setWrapText(true);
        dialog.getDialogPane()
                .setContent(
                        new VBox(
                                8,
                                trayOnly,
                                new Label("Overall cleanup timeout seconds"),
                                timeout,
                                new Label("Local keyboard input source"),
                                keyboardSource, terminalMeta, keyboardRules, error));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var result = new AtomicReference<AppConfig>();
        dialog.getDialogPane().lookupButton(ButtonType.OK)
                .addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                AppConfig candidate = Configurations.copy(config, AppConfig.class);
                candidate.setStartInTray(trayOnly.isSelected());
                try {
                    candidate.setCleanupTimeoutSeconds(Integer.parseInt(timeout.getText().strip()));
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException("Cleanup timeout must be 1–3600 seconds", ex);
                }
                candidate.setKeyboardSource(keyboardSource.getValue());
                candidate.setTerminalOptionAsMeta(terminalMeta.isSelected());
                keyboardRules.applyTo(candidate);
                Configurations.validate(candidate);
                KeyboardRulesPane.validateCompatibility(candidate);
                result.set(candidate);
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
                event.consume();
            }
        });
        dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
        dialog.showAndWait().ifPresent(candidate -> {
            int selectedIndex = profiles.getSelectionModel().getSelectedIndex();
            Runnable applied = () -> {
                config = candidate;
                profiles.getItems().setAll(candidate.getProfiles());
                profiles.getSelectionModel().select(selectedIndex);
            };
            if (migration) applied.run();
            else saveConfiguration(candidate, applied);
        });
    }

    /**
     * Persists the candidate document before applying it to the UI.
     *
     * @param candidate proposed configuration to validate and persist
     * @param done continuation invoked after persistence succeeds
     */
    private void saveConfiguration(AppConfig candidate, Runnable done) {
        if (saving || recovery) return;
        saving = true;
        stage.getScene().getRoot().setDisable(true);
        CompletableFuture.runAsync(
                        () -> {
                            try {
                                // Migration credentials are kept outside the document until the
                                // user opts into saving.
                                if (migration)
                                    for (Profile p : candidate.getProfiles())
                                        for (SshConfig t : p.getTargets())
                                            if (t.isSaveCredentials())
                                                t.setEncryptedCredentials(
                                                        protection.encrypt(
                                                                t.getId(),
                                                                credentials.getOrDefault(
                                                                        t.getId(),
                                                                        Credentials.EMPTY),
                                                                t.getEncryptedCredentials()));
                                repository.save(candidate);
                            } catch (Exception e) {
                                throw new CompletionException(e);
                            }
                        },
                        background)
                .whenComplete(
                        (unused, error) ->
                                Platform.runLater(
                                        () -> {
                                            saving = false;
                                            stage.getScene().getRoot().setDisable(false);
                                            if (error != null) Fx.error(Fx.message(error));
                                            else {
                                                done.run();
                                                refresh();
                                            }
                                        }));
    }

    /**
     * Starts a file transfer for the selected target after choosing paths.
     *
     * @param upload true to send the local file, false to download
     */
    private void transfer(boolean upload) {
        TargetCoordinator c = selectedCoordinator();
        if (!canOpenSshView(c)) {
            Fx.error("Connect this target first");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle(upload ? "Select file to upload" : "Save downloaded file");
        java.io.File file = upload ? chooser.showOpenDialog(stage) : chooser.showSaveDialog(stage);
        if (file == null) return;
        TextInputDialog remote =
                new TextInputDialog(
                        upload
                                ? c.settings().getUploadDirectory()
                                        + (c.settings().getUploadDirectory().endsWith("/")
                                                ? ""
                                                : "/")
                                        + file.getName()
                                : c.settings().getUploadDirectory());
        remote.setHeaderText("Remote file path");
        Optional<String> path = remote.showAndWait();
        if (path.isEmpty() || path.get().isBlank() || !canOpenSshView(c)) return;
        Stage progressWindow = new Stage();
        progressWindow.initOwner(stage);
        progressWindow.setTitle(upload ? "Uploading" : "Downloading");
        ProgressBar progress = new ProgressBar(0);
        progress.setPrefWidth(360);
        Label result = new Label("Queued");
        result.setWrapText(true);
        var prompt = new OverwritePrompt();
        Button cancelTransfer = new Button("Cancel transfer");
        VBox body = new VBox(12, progress, result, cancelTransfer);
        body.setPadding(new Insets(15));
        progressWindow.setScene(new Scene(body));
        progressWindow.show();
        var batch = c.transferFiles(List.of(new FileTransfer(upload, file.toPath(), path.get())),
                update -> Platform.runLater(() -> {
                    progress.setProgress(update.progress());
                    result.setText(switch (update.state()) {
                        case COPYING -> "Transferring…";
                        case COMPLETE -> "Transfer complete";
                        case SKIPPED, CANCELLED, UNCONFIRMED, FAILED -> update.detail();
                    });
                }),
                item -> Fx.call(() -> prompt.confirm(
                        upload ? item.remote() : item.local().toString(),
                        () -> canOpenSshView(c))));
        Runnable cancel = () -> {
            batch.cancel();
            prompt.dismiss();
            cancelTransfer.setDisable(true);
        };
        cancelTransfer.setOnAction(e -> cancel.run());
        progressWindow.setOnCloseRequest(e -> {
            e.consume();
            cancel.run();
        });
        batch.getCompletion().whenComplete((unused, error) -> Platform.runLater(() -> {
            if (error != null) result.setText(Fx.message(error));
            cancelTransfer.setText("Close");
            cancelTransfer.setDisable(false);
            cancelTransfer.setOnAction(e -> progressWindow.close());
            progressWindow.setOnCloseRequest(null);
        }));
    }

    /** Launches an interactive terminal for the selected target. */
    private void terminal() {
        Profile p = selected();
        if (p == null || p.sshTarget() == null) return;
        TargetCoordinator c = selectedCoordinator();
        SshConfig target = c != null && c.connected() ? c.settings() : p.sshTarget();
        observe(
                CompletableFuture.runAsync(
                        () -> {
                            try {
                                TerminalLauncher.launch(target);
                            } catch (Exception e) {
                                throw new CompletionException(e);
                            }
                        },
                        background));
    }

    /** Coordinates unsaved editor changes and confirmation of application shutdown. */
    private void requestQuit() {
        if (closing) return;
        if (migration) {
            if (!Fx.confirm(
                    "Discard migration review?",
                    "Quit without accepting this migration review? The original configuration file"
                            + " is unchanged.")) return;
            if (editor != null) editorDiscard.run();
            shutdown();
            return;
        }
        if (editor != null) {
            closeEditor(true);
            return;
        }
        if (saving) {
            status.setText("Waiting for configuration save before Quit");
            return;
        }
        shutdown();
    }

    /** Closes active sessions and releases application resources. */
    private void shutdown() {
        closing = true;
        stage.show();
        docking.requestManagerClose().whenComplete((result, error) -> Platform.runLater(() -> {
            if (error != null || !(result instanceof CloseResult.Closed closed)) {
                closing = false;
                status.setText(error == null ? "Workspace close cancelled" : Fx.message(error));
                return;
            }
            if (!closed.cleanupFailures().isEmpty())
                System.getLogger(SSHAutoConnect.class.getName())
                        .log(System.Logger.Level.WARNING, "One or more session views could not be fully closed");
            disconnectAndExit();
        }));
    }

    /** Finishes target cleanup after the docking manager closes all of its views. */
    private void disconnectAndExit() {
        stage.getScene().getRoot().setDisable(true);
        status.setText("Disconnecting and cleaning up…");
        if (tray != null) tray.close();
        List<CompletableFuture<Void>> tasks = new ArrayList<>(terminalCleanup);
        tasks.addAll(desktopCleanup);
        tasks.addAll(disconnectingTargets.values());
        for (TargetCoordinator target : coordinators.values()) {
            if (!disconnectingTargets.containsKey(target.targetId()))
                tasks.add(target.disconnect(config.getCleanupTimeoutSeconds()));
        }
        var otherSessions = CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new))
                .orTimeout(config.getCleanupTimeoutSeconds() + 2L, TimeUnit.SECONDS);
        var browserRuntime = CompletableFuture.allOf(kvmCleanup.toArray(CompletableFuture[]::new))
                .handle((unused, failure) -> null)
                .thenComposeAsync(unused -> KvmSessionView.shutdownBrowserRuntime(), Platform::runLater);
        CompletableFuture.allOf(otherSessions, browserRuntime)
                .whenComplete(
                        (unused, error) ->
                                Platform.runLater(
                                        () -> {
                                            if (error != null) {
                                                System.getLogger(SSHAutoConnect.class.getName()).log(
                                                        System.Logger.Level.WARNING, "Session cleanup incomplete", error);
                                            }
                                            coordinators.values().forEach(TargetCoordinator::close);
                                            Platform.exit();
                                        }));
    }

    @Override
    public void stop() {
        if (tray != null) tray.close();
        List.copyOf(openTerminals).forEach(this::releaseTerminal);
        List.copyOf(desktopViews.values()).forEach(DesktopSessionView::close);
        List.copyOf(kvmViews).forEach(KvmSessionView::close);
        KvmSessionView.shutdownBrowserRuntime();
        coordinators.values().forEach(TargetCoordinator::close);
        credentials.clear();
        forms.values().forEach(SshConfigForm::clearSecrets);
        poller.shutdownNow();
        background.shutdownNow();
    }
}
