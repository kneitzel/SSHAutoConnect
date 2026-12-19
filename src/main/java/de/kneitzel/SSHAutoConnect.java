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
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.image.Image;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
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
    /** Single non-modal information window owned by the main stage. */
    private AboutWindow about;
    /** Main docking destination shared by connection and session views. */
    private static final DockTarget SESSION_AREA = DockTarget.area("sessions");
    /** Identifies the reusable connection controls in the workspace. */
    private static final DockableId CONNECTION_VIEW = new DockableId("connection");
    /** Application-wide limit shared between connections and local operations. */
    private final FileQueue fileQueue = new FileQueue(3);
    /** File commands, shared selection and active batch lifetime. */
    private final FileActions fileActions = new FileActions(fileQueue);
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
    /** Views indexed by tab identity, irrespective of the selected connection. */
    private final Map<DockableId, FilesView> fileViews = new LinkedHashMap<>();
    /** Distinguishes independent browsers showing the same directory. */
    private long fileNumber;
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
    /** Displays SSH failures that cannot be seen in the active Connection tab. */
    private final Label backgroundConnectionMessage = new Label();
    /** Profile heading and current SSH information in the Connection view. */
    private final Label connectionProfile = new Label("Select a profile");
    /** Connectivity summary kept separate from the backend diagnostic. */
    private final Label sshState = new Label();
    /** Short status of the display forwarding requested for this login. */
    private final Label x11State = new Label();
    /** Inline diagnostic for the selected SSH session. */
    private final Label connectionMessage = new Label();
    /** Optional SSH controls for profiles with a configured target. */
    private final VBox sshTools = new VBox(10);
    /** List of configured remote devices and their open actions. */
    private final VBox deviceRows = new VBox(6);
    /** Separate list source so polling cannot replace focused device actions or their diagnostics. */
    private List<DesktopEndpoint> listedDesktops = List.of();
    /** Separate list source for the browser-based devices. */
    private List<KvmEndpoint> listedKvm = List.of();
    /** Terminal and file-transfer alternatives offered by the SSH tools. */
    private final MenuButton moreSsh = new MenuButton("More");
    /** Whether the profile offers a saved command to run. */
    private final FlowPane commandTools = new FlowPane(8, 8);
    /** Expandable session and forwarding log. */
    private final TitledPane connectionDetails = new TitledPane();
    /** Last exceptional SSH operation per target, removed when an operation is retried. */
    private final Map<String, String> connectionFailures = new HashMap<>();
    /** Identifies the newest observed operation per target, even while a connect is cancelled. */
    private final Map<String, CompletableFuture<?>> connectionOperations = new HashMap<>();
    /** Targets waiting for the stored credential provider. */
    private final Set<String> unlockingCredentials = new HashSet<>();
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
        connect.setId("connectionAction");
        connect.setOnAction(event -> {
            var target = selectedCoordinator();
            if (target != null && (target.connected() || target.busy())) disconnectSelected();
            else connectSelected(false);
        });
        embeddedTerminal.setOnAction(e -> openSelectedTerminal());
        x11Terminal.setOnAction(e -> openSelectedX11Terminal());
        files.setOnAction(e -> openSelectedFiles());
        retry.setOnAction(
                e -> {
                    TargetCoordinator c = selectedCoordinator();
                    if (c != null
                            && Fx.confirm(
                                    "Retry incomplete setup",
                                    "Only failed/incomplete setup will run. Interrupted commands"
                                            + " may already have had remote effects. Continue?"))
                        observeConnection(c, c.retry());
                });
        run.setOnAction(
                e -> {
                    TargetCoordinator c = selectedCoordinator();
                    NamedCommand cmd = command.getValue();
                    if (c != null && cmd != null) observeConnection(c, c.run(cmd.getId()));
                });
        cancel.setOnAction(
                e -> {
                    TargetCoordinator c = selectedCoordinator();
                    if (c != null) c.cancelCommand();
                });
        var right = connectionView();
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
        var queue = new CheckMenuItem("File queue");
        queue.selectedProperty().addListener((o, old, show) ->
                root.setRight(show ? new QueuePane(fileQueue, () -> queue.setSelected(false)) : null));
        view.getItems().addAll(menuItem("New file window", () -> openFiles(null)), queue);
        var rightSplit = menuItem("Split Right", () -> splitActive(Side.RIGHT));
        var downSplit = menuItem("Split Down", () -> splitActive(Side.BOTTOM));
        view.getItems().addAll(new SeparatorMenuItem(), rightSplit, downSplit);
        view.setOnShowing(e -> {
            rightSplit.setDisable(splitTarget(Side.RIGHT).isEmpty());
            downSplit.setDisable(splitTarget(Side.BOTTOM).isEmpty());
        });
        var help = new Menu("Help", null, menuItem("About SSH Auto Connect", this::showAbout));
        var menuBar = new MenuBar(application, profile, view, help);
        menuBar.setUseSystemMenuBar(System.getProperty("os.name").startsWith("Mac"));
        menuBar.setId("mainMenu");
        root.setTop(menuBar);
        backgroundConnectionMessage.setId("backgroundConnectionMessage");
        backgroundConnectionMessage.setWrapText(true);
        backgroundConnectionMessage.visibleProperty().bind(backgroundConnectionMessage.textProperty().isNotEmpty());
        backgroundConnectionMessage.managedProperty().bind(backgroundConnectionMessage.visibleProperty());
        var footer = new VBox(4, backgroundConnectionMessage, status);
        root.setBottom(footer);
        BorderPane.setMargin(footer, new Insets(8));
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
        docking.activeDockableProperty().addListener((property, previous, active) -> refreshConnectionFooter());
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
                                                fileQueue.setLimit(config.getMaxTransfers());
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
                                                status.setText("Tray unavailable. Use Application → Quit.");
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

    /** Opens the local notices or brings the existing information window to the front. */
    private void showAbout() {
        if (about == null) {
            try {
                about = new AboutWindow(stage, getHostServices()::showDocument);
                about.setOnHidden(event -> about = null);
            } catch (IOException failure) {
                var alert = new Alert(Alert.AlertType.ERROR, "Could not read the application notices.");
                alert.initOwner(stage);
                alert.show();
                return;
            }
        }
        about.setIconified(false);
        about.show();
        about.toFront();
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

    /**
     * Resolves the selected group at invocation time, including nested groups.
     * @param side requested edge
     * @return checked destination when splitting would change the layout
     */
    private Optional<DockTarget> splitTarget(Side side) {
        var active = docking.activeDockable();
        if (active == null) return Optional.empty();
        return docking.layout().windows().stream().flatMap(window -> window.areas().stream())
                .flatMap(area -> area.groups().stream())
                .filter(group -> group.dockableIds().contains(active.getId()))
                .map(group -> DockTarget.split(group.id(), side))
                .filter(target -> docking.checkMove(active.getId(), target) instanceof MoveCheck.Allowed)
                .findFirst();
    }

    /**
     * Moves the active tab without creating a second session.
     * @param side receiving edge
     */
    private void splitActive(Side side) {
        splitTarget(side).ifPresent(target -> {
            if (docking.move(docking.activeDockable().getId(), target) instanceof ActionResult.Rejected rejection)
                status.setText(docking.describeFailure(rejection.failure()));
        });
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
     * Opens a desktop session for an endpoint belonging to the selected profile.
     *
     * @param endpoint endpoint selected in the connection view
     * @param diagnose receives a failure for the device row
     */
    private void openSelectedDesktop(DesktopEndpoint endpoint, Consumer<String> diagnose) {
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
            diagnose.accept(docking.describeFailure(rejected.failure()));
    }

    /**
     * Opens a device in an independent browser owned by its dockable.
     * @param endpoint device to display
     * @param diagnose receives a failure for the device row
     */
    private void openSelectedKvm(KvmEndpoint endpoint, Consumer<String> diagnose) {
        Profile profile = selected();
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
            diagnose.accept(docking.describeFailure(rejected.failure()));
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
     * Includes only established, usable SSH transports in profile order.
     * @return all local shortcuts and live SSH endpoints
     */
    private List<FilesView.Place> filePlaces() {
        var remote = new ArrayList<FilesView.Place>();
        for (Profile profile : config.getProfiles()) {
            var settings = profile.sshTarget();
            if (settings == null) continue;
            var target = coordinators.get(settings.getId());
            if (canOpenSshView(target))
                remote.add(new FilesView.Place("SSH · " + profile.getName(), null, target));
        }
        return FilesView.choices(config.getFileRoots(), remote);
    }

    /** Opens another browser on the selected SSH session. */
    private void openSelectedFiles() {
        var target = selectedCoordinator();
        if (canOpenSshView(target)) openFiles(target);
    }

    /**
     * Opens a new floating tab within the shared workspace.
     * @param target initial connection, null for local browsing
     */
    private void openFiles(TargetCoordinator target) {
        if (closing) return;
        long number = ++fileNumber;
        var id = new DockableId("files-" + number);
        var result = docking.open(id, () -> {
            var view = new FilesView(fileActions, filePlaces(), target, () -> openFiles(null),
                    name -> docking.findDockable(id).ifPresent(tab -> tab.setTitle(name + " — Files " + number)));
            var dockable = new Dockable(id, view);
            dockable.setTitle("Files " + number);
            dockable.setOnDiscarded(view::close);
            dockable.setOnClosed(() -> {
                fileViews.remove(id);
                view.close();
            });
            return dockable;
        }, DockTarget.floating(fileWindowBounds(number)));
        if (result instanceof ActionResult.Applied)
            docking.findDockable(id).ifPresent(dockable -> fileViews.put(id, (FilesView) dockable.getContent()));
        else if (result instanceof ActionResult.Rejected rejected)
            status.setText(docking.describeFailure(rejected.failure()));
    }

    /**
     * Cascades new browsers on the main window's display, leaving other tab headers exposed.
     * @param number session sequence
     * @return preferred outer bounds, further constrained by the docking manager
     */
    private javafx.geometry.Rectangle2D fileWindowBounds(long number) {
        var screen = Screen.getScreensForRectangle(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight())
                .stream().findFirst().orElse(Screen.getPrimary()).getVisualBounds();
        double width = Math.min(960, screen.getWidth() * .84);
        double height = Math.min(630, screen.getHeight() * .78);
        double step = (number - 1) % 5;
        return new javafx.geometry.Rectangle2D(
                screen.getMinX() + (screen.getWidth() - width) * (.22 + step * .14),
                screen.getMinY() + (screen.getHeight() - height) * (.15 + step * .16), width, height);
    }

    /**
     * Builds the responsive Connection tab and wires actions to their existing handlers.
     * @return scrollable controls for the selected profile
     */
    private ScrollPane connectionView() {
        connectionProfile.getStyleClass().add("connection-title");
        connectionProfile.setWrapText(true);
        sshState.setId("sshState");
        x11State.setId("x11State");
        connectionMessage.setId("connectionMessage");
        connectionMessage.getStyleClass().add("connection-message");
        for (Label label : List.of(sshState, x11State, connectionMessage)) {
            label.setWrapText(true);
            label.managedProperty().bind(label.visibleProperty());
        }
        var summary = new VBox(4, connectionProfile, sshState, x11State, connectionMessage);
        HBox.setHgrow(summary, Priority.ALWAYS);
        connect.getStyleClass().add("connection-primary");
        connect.managedProperty().bind(connect.visibleProperty());
        var header = new HBox(12, summary, connect);
        header.getStyleClass().add("connection-section");

        moreSsh.getItems().addAll(menuItem("Upload", () -> transfer(true)),
                menuItem("Download", () -> transfer(false)), new SeparatorMenuItem(),
                menuItem("External terminal", this::terminal));
        moreSsh.setTooltip(new Tooltip("External terminals authenticate independently and remain open after disconnect."));
        var actions = new FlowPane(8, 8, embeddedTerminal, files, x11Terminal, moreSsh, retry);
        retry.managedProperty().bind(retry.visibleProperty());
        commandTools.getChildren().addAll(command, run, cancel);
        commandTools.managedProperty().bind(commandTools.visibleProperty());
        sshTools.getChildren().addAll(connectionHeading("SSH tools"), actions, commandTools);
        sshTools.getStyleClass().add("connection-section");
        sshTools.managedProperty().bind(sshTools.visibleProperty());

        deviceRows.setId("connectionDevices");
        var devices = new VBox(8, connectionHeading("Devices"), deviceRows);
        devices.getStyleClass().add("connection-section");
        devices.visibleProperty().bind(Bindings.isNotEmpty(deviceRows.getChildren()));
        devices.managedProperty().bind(devices.visibleProperty());

        details.setPrefRowCount(6);
        var copy = button("Copy details", () -> {
            var content = new ClipboardContent();
            content.putString(details.getText());
            Clipboard.getSystemClipboard().setContent(content);
        });
        connectionDetails.setText("Connection details");
        connectionDetails.setContent(new VBox(8, copy, details));
        connectionDetails.setExpanded(false);
        connectionDetails.managedProperty().bind(connectionDetails.visibleProperty());
        var content = new VBox(12, header, sshTools, devices, connectionDetails);
        content.getStyleClass().add("connection-content");
        content.getStylesheets().add(SSHAutoConnect.class
                .getResource("/de/kneitzel/ui/main-shell.css").toExternalForm());
        var scroll = new ScrollPane(content);
        scroll.setId("connectionView");
        scroll.setFitToWidth(true);
        return scroll;
    }

    /**
     * Creates a heading for a group of Connection controls.
     * @param text name of the group
     * @return heading label
     */
    private static Label connectionHeading(String text) {
        var label = new Label(text);
        label.getStyleClass().add("connection-heading");
        return label;
    }

    /**
     * Builds one device entry with an action and space for its opening diagnostic.
     * @param id stable endpoint identifier
     * @param name displayed endpoint name
     * @param address displayed route and connection address
     * @param open opens the device and reports a docking or startup failure
     * @return the device row and its diagnostic label
     */
    private VBox deviceRow(String id, String name, String address, Consumer<Consumer<String>> open) {
        var title = connectionHeading(name);
        title.setWrapText(true);
        var route = new Label(address);
        route.setWrapText(true);
        var caption = new VBox(2, title, route);
        HBox.setHgrow(caption, Priority.ALWAYS);
        var diagnostic = new Label();
        diagnostic.getStyleClass().add("connection-message");
        diagnostic.setWrapText(true);
        diagnostic.visibleProperty().bind(diagnostic.textProperty().isNotEmpty());
        diagnostic.managedProperty().bind(diagnostic.visibleProperty());
        var action = button("Open", () -> {
            diagnostic.setText("");
            try {
                open.accept(diagnostic::setText);
            } catch (RuntimeException | LinkageError failure) {
                System.getLogger(SSHAutoConnect.class.getName()).log(System.Logger.Level.WARNING,
                        "Could not open the selected device", failure);
                diagnostic.setText(Fx.message(failure));
            }
        });
        action.setId("open-device-" + id);
        action.setAccessibleText("Open " + name);
        var row = new VBox(4, new HBox(12, caption, action), diagnostic);
        row.getStyleClass().add("connection-device");
        return row;
    }

    /**
     * Shows the current profile's devices. Refreshes during SSH operations preserve the rows.
     * @param profile current profile, or null when the list has no selection
     */
    private void refreshDevices(Profile profile) {
        deviceRows.setDisable(closing || recovery || migration);
        var desktops = profile == null ? List.<DesktopEndpoint>of() : profile.getDesktopEndpoints();
        var kvm = profile == null ? List.<KvmEndpoint>of() : profile.getKvmEndpoints();
        if (listedDesktops.equals(desktops) && listedKvm.equals(kvm)) return;
        listedDesktops = List.copyOf(desktops);
        listedKvm = List.copyOf(kvm);
        deviceRows.getChildren().clear();
        for (DesktopEndpoint endpoint : desktops) {
            var route = endpoint.protocol() + " · " + endpoint.host() + ":" + endpoint.port()
                    + (endpoint.sshTargetId() == null ? " · Direct" : " · Via SSH");
            var row = deviceRow(endpoint.id(), endpoint.name(), route,
                    diagnose -> openSelectedDesktop(endpoint, diagnose));
            row.disableProperty().bind(Bindings.createBooleanBinding(
                    () -> isDesktopRouteClosing(endpoint), disconnectingTargets));
            deviceRows.getChildren().add(row);
        }
        for (KvmEndpoint endpoint : kvm) {
            deviceRows.getChildren().add(deviceRow(endpoint.id(), endpoint.name(), "KVM · " + endpoint.url(),
                    diagnose -> openSelectedKvm(endpoint, diagnose)));
        }
    }

    /**
     * Opens the existing SSH controls without creating a second copy.
     *
     * @param controls the connection panel for the selected profile
     */
    private void showConnection(Node controls) {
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

    /**
     * Builds a profile list with shortcuts and a context menu for the selected row.
     * @return sidebar with profile commands and the shared selection list
     */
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

    /**
     * Creates independent menu items for the menu bar and the profile context menu.
     * @return new profile actions with selection-dependent availability
     */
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
        if (disconnectingTargets.containsKey(target.getId()) || unlockingCredentials.contains(target.getId())) return;
        if (recovery || migration || closing) {
            Fx.error("Resolve configuration recovery or accept migration first");
            return;
        }
        TargetCoordinator old = coordinators.get(target.getId());
        if (old != null && (old.connected() || old.busy())) return;
        if (old != null) {
            old.close();
        }
        connectionFailures.remove(target.getId());
        connectionOperations.remove(target.getId());
        states.remove(target.getId());
        var owner = new AtomicReference<TargetCoordinator>();
        TargetCoordinator c =
                new TargetCoordinator(
                        target,
                        transport,
                        snapshot ->
                                Platform.runLater(
                                        () -> {
                                            if (coordinators.get(target.getId()) == owner.get()) {
                                                var previous = states.put(target.getId(), snapshot);
                                                if (previous != null && !previous.message().equals(snapshot.message()))
                                                    connectionFailures.remove(target.getId());
                                                refresh();
                                            }
                                        }),
                        x11Keyboard(target), fileQueue);
        owner.set(c);
        coordinators.put(target.getId(), c);
        refresh();
        obtainCredentials(
                c,
                automatic,
                value -> {
                    if (value != null && !closing && coordinators.get(target.getId()) == c)
                        observeConnection(c, c.connect(value));
                });
    }

    /**
     * Uses session or stored credentials and requests input when appropriate.
     *
     * @param owner active target requesting credentials
     * @param automatic whether startup initiated the connection
     * @param ready continuation receiving the available credentials
     */
    private void obtainCredentials(
            TargetCoordinator owner, boolean automatic, Consumer<Credentials> ready) {
        SshConfig target = owner.settings();
        Credentials cached = credentials.get(target.getId());
        if (cached != null) {
            ready.accept(cached);
            return;
        }
        if (target.getEncryptedCredentials() != null) {
            unlockingCredentials.add(target.getId());
            refresh();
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
                                                if (closing || coordinators.get(target.getId()) != owner) return;
                                                unlockingCredentials.remove(target.getId());
                                                refresh();
                                                if (error == null) {
                                                    credentials.put(target.getId(), value);
                                                    ready.accept(value);
                                                } else {
                                                    reportConnectionFailure(owner,
                                                            "Could not unlock saved credentials. Authentication is required.");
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
                reportConnectionFailure(owner, "Authentication is required.");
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
            observeConnection(c, disconnectTarget(c));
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
        var dependent = fileViews.entrySet().stream().filter(entry -> targetId.equals(entry.getValue().targetId()))
                .map(Map.Entry::getKey).toList();
        for (var id : dependent) cleanup.add(docking.requestTabClose(id).toCompletableFuture());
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
        connectionFailures.remove(id);
        connectionOperations.remove(id);
        unlockingCredentials.remove(id);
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

    /**
     * Reports SSH operation failures against the target that raised them.
     * @param owner active target coordinator
     * @param future completion of the requested operation
     */
    private void observeConnection(TargetCoordinator owner, CompletableFuture<?> future) {
        String id = owner.targetId();
        connectionOperations.put(id, future);
        connectionFailures.remove(id);
        refresh();
        future.whenComplete((unused, failure) -> Platform.runLater(() -> {
            if (!connectionOperations.remove(id, future) || failure == null) return;
            reportConnectionFailure(owner, Fx.message(failure));
        }));
    }

    /**
     * Displays a failure on the target and names the profile in the footer when it is off-screen.
     * @param owner active target that reported the failure
     * @param message diagnostic to display and include in the copyable details
     */
    private void reportConnectionFailure(TargetCoordinator owner, String message) {
        String id = owner.targetId();
        if (closing || coordinators.get(id) != owner) return;
        connectionFailures.put(id, message);
        startupAttention = true;
        stage.show();
        refresh();
    }

    /** Keeps off-screen SSH errors visible without overwriting unrelated application status. */
    private void refreshConnectionFooter() {
        var active = docking == null ? null : docking.activeDockable();
        var inlineProfile = active != null && CONNECTION_VIEW.equals(active.getId()) ? selected() : null;
        var messages = new StringJoiner("\n");
        for (Profile profile : config.getProfiles()) {
            var target = profile.sshTarget();
            if (profile == inlineProfile || target == null) continue;
            var message = connectionFailures.get(target.getId());
            if (message != null) messages.add(profile.getName() + " · " + message);
        }
        backgroundConnectionMessage.setText(messages.toString());
    }

    /** Synchronizes displayed actions and details with the current selection and session. */
    private void refresh() {
        Profile profile = selected();
        SshConfig configured = profile == null ? null : profile.sshTarget();
        TargetCoordinator owner = selectedCoordinator();
        boolean connected = owner != null && owner.connected();
        boolean busy = owner != null && owner.busy();
        boolean disconnecting = configured != null && disconnectingTargets.containsKey(configured.getId());
        boolean unlocking = configured != null && unlockingCredentials.contains(configured.getId());
        boolean blocked = recovery || migration || closing;
        boolean active = connected || busy;
        connect.setText(disconnecting ? "Disconnecting…" : active ? "Disconnect" : "Connect");
        connect.setVisible(configured != null);
        connect.setDisable(configured == null || disconnecting || unlocking || closing || (!active && blocked));
        embeddedTerminal.setDisable(!canOpenSshView(owner));
        files.setDisable(embeddedTerminal.isDisabled());
        x11Terminal.setDisable(configured == null || blocked);
        moreSsh.setDisable(configured == null || blocked);
        sshTools.setVisible(configured != null);
        retry.setVisible(owner != null && owner.state() == TargetCoordinator.State.PARTLY_CONNECTED);
        retry.setDisable(!connected || busy || disconnecting || closing);
        run.setDisable(!connected || busy || disconnecting || closing);
        cancel.setDisable(!busy || closing);
        refreshDevices(profile);
        desktopViews.values().forEach(DesktopSessionView::checkRoute);
        if (!fileViews.isEmpty()) {
            var places = filePlaces();
            fileViews.values().forEach(view -> view.places(places));
        }
        SshConfig effective = connected ? owner.settings() : configured;
        refreshCommands(effective);
        refreshConnectionSummary(profile, effective, disconnecting);
        refreshConnectionFooter();
    }

    /**
     * Preserves the selected command while presenting those available to the active SSH settings.
     * @param settings active or configured SSH target, or null for a devices-only profile
     */
    private void refreshCommands(SshConfig settings) {
        List<NamedCommand> commands = settings == null ? List.of() : settings.getCommands();
        if (!command.getItems().equals(commands)) {
            String chosen = command.getValue() == null ? null : command.getValue().getId();
            command.getItems().setAll(commands);
            if (!commands.isEmpty()) {
                command.setValue(commands.stream().filter(value -> value.getId().equals(chosen))
                        .findFirst().orElse(commands.getFirst()));
            } else {
                command.setValue(null);
            }
        }
        commandTools.setVisible(!commands.isEmpty());
    }

    /**
     * Shows the connection states, target diagnostic and copyable detail text.
     * @param profile current selection, or null without a profile
     * @param target active or configured SSH settings, or null without an SSH target
     * @param disconnecting whether a managed disconnect is pending
     */
    private void refreshConnectionSummary(Profile profile, SshConfig target, boolean disconnecting) {
        connectionProfile.setText(profile == null ? "Select a profile" : profile.getName());
        sshState.setVisible(profile != null);
        connectionDetails.setVisible(target != null);
        var snapshot = target == null ? null : states.get(target.getId());
        String message = target == null ? "" : connectionFailures.getOrDefault(target.getId(),
                snapshot == null ? "" : snapshot.message());
        connectionMessage.setText(message);
        connectionMessage.setVisible(!message.isBlank());
        x11State.setVisible(target != null);
        if (target == null) {
            sshState.setText("SSH · Not configured");
            x11State.setText("");
            details.clear();
            return;
        }

        String address = target.getUsername() + "@" + target.getHostname() + ":" + target.getPort();
        var state = snapshot == null ? TargetCoordinator.State.NOT_CONNECTED : snapshot.state();
        var stateText = disconnecting ? "Disconnecting…" : switch (state) {
            case NOT_CONNECTED -> unlockingCredentials.contains(target.getId())
                    ? "Unlocking saved credentials…" : "Not connected";
            case CONNECTING -> "Connecting…";
            case PARTLY_CONNECTED -> "Connected · Setup incomplete";
            case CONNECTED -> "Connected";
            case DISCONNECTING -> "Disconnecting…";
        };
        sshState.setText("SSH · " + stateText + " · " + address);
        String x11 = snapshot == null ? "" : snapshot.x11Status();
        if (x11.isBlank()) {
            x11 = switch (target.getX11Forwarding()) {
                case DISABLED -> "Off";
                case UNTRUSTED -> "Untrusted (-X) requested";
                case TRUSTED -> "Trusted (-Y) requested";
            };
        }
        x11State.setText(x11.startsWith("X11 ") ? x11 : "X11 · " + x11);

        var text = new StringBuilder(sshState.getText()).append("\n").append(x11State.getText());
        if (!message.isBlank()) text.append("\n").append(message);
        if (snapshot != null && !target.getPortMappings().isEmpty()) {
            text.append("\n\nForwardings\n");
            for (PortMapping mapping : target.getPortMappings())
                text.append(mapping).append(": ")
                        .append(snapshot.mappings().getOrDefault(mapping.getId(), "Not started")).append("\n");
        }
        if (snapshot != null && !snapshot.commands().isEmpty()) {
            text.append("\n\nCommand results\n");
            snapshot.commands().forEach((id, result) -> text.append(label(target, id)).append(": ")
                    .append(result.outcome()).append(" (exit ").append(result.exitCode()).append(")\n")
                    .append(result.output()).append("\n\n"));
        }
        String report = text.toString();
        if (!report.equals(details.getText())) details.setText(report);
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
                                                    connectionFailures.remove(target.getId());
                                                    connectionOperations.remove(target.getId());
                                                    unlockingCredentials.remove(target.getId());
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
        var maximum = new Spinner<Integer>(1, AppConfig.MAX_TRANSFERS, config.getMaxTransfers());
        var roots = new TextArea(String.join("\n", config.getFileRoots()));
        roots.setPrefRowCount(3);
        roots.setAccessibleText("Local file locations");
        var locations = new TitledPane("Local file locations", new VBox(4,
                new Label("One per line · Home, Drives, Computer or an absolute path"), roots));
        locations.setExpanded(false);
        maximum.setAccessibleText("Maximum parallel transfers");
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
                                timeout, new HBox(8, new Label("Maximum parallel transfers"), maximum), locations,
                                new Label("Local keyboard input source"),
                                keyboardSource, terminalMeta, keyboardRules, error));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var result = new AtomicReference<AppConfig>();
        dialog.getDialogPane().lookupButton(ButtonType.OK)
                .addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                AppConfig candidate = Configurations.copy(config, AppConfig.class);
                candidate.setFileRoots(new ArrayList<>(roots.getText().lines().map(String::strip)
                        .filter(line -> !line.isBlank()).distinct().toList()));
                candidate.setMaxTransfers(maximum.getValue());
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
                fileQueue.setLimit(config.getMaxTransfers());
                profiles.getItems().setAll(candidate.getProfiles());
                profiles.getSelectionModel().select(selectedIndex);
                refresh();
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
        tasks.add(fileActions.shutdown());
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
        List.copyOf(fileViews.values()).forEach(FilesView::close);
        fileActions.shutdown();
        List.copyOf(kvmViews).forEach(KvmSessionView::close);
        KvmSessionView.shutdownBrowserRuntime();
        coordinators.values().forEach(TargetCoordinator::close);
        credentials.clear();
        forms.values().forEach(SshConfigForm::clearSecrets);
        poller.shutdownNow();
        background.shutdownNow();
    }
}
