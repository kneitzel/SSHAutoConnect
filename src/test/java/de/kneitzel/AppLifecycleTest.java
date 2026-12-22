package de.kneitzel;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.config.*;
import de.kneitzel.model.*;
import de.kneitzel.runtime.*;
import de.kneitzel.security.*;
import de.kneitzel.ui.*;
import de.neitzel.fx.docking.*;
import de.neitzel.fx.tray.TraySupport;

import javafx.application.Platform;
import javafx.event.ActionEvent;
import javafx.event.Event;
import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.scene.input.ContextMenuEvent;
import javafx.scene.input.PickResult;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.MouseButton;
import javafx.stage.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

/** Exercises profile editing, persistence and tray startup through the real application. */
class AppLifecycleTest {

    /** Creates the AppLifecycleTest fixture. */
    AppLifecycleTest() {}

    /** Temporary user configuration directory. */
    @TempDir Path temp;

    /**
     * Starts JavaFX for lifecycle tests.
     *
     * @throws Exception if the fixture cannot be initialized or the desktop operation fails
     */
    @BeforeAll
    static void toolkit() throws Exception {
        ComponentTest.toolkit();
    }

    /** Application instance owned by the current scenario. */
    private SSHAutoConnect app;
    /** Main application window created for the test. */
    private Stage stage;
    /** Marks the standalone qualification run that has already shut down the FX toolkit. */
    private boolean quitTest;

    /** Stops the application and releases its windows after each scenario. */
    @AfterEach
    void stop() {
        if (quitTest) return;
        Fx.call(
                () -> {
                    if (app != null) app.stop();
                    for (Window window : List.copyOf(Window.getWindows())) window.hide();
                    return null;
                });
    }

    /**
     * Starts an application with the selected tray preference.
     *
     * @param trayOnly whether the fixture requests tray-only startup
     * @return repository used by the running application
     * @throws Exception if the fixture cannot be initialized or the desktop operation fails
     */
    private ConfigurationRepository start(boolean trayOnly) throws Exception {
        return start(trayOnly, (target, credentials) -> new CoordinatorTest.Fake());
    }

    /**
     * Starts the application with an injectable transport fixture.
     *
     * @param trayOnly whether the fixture requests tray-only startup
     * @param factory opens the scenario's transport
     * @return repository used by the running application
     * @throws Exception if the fixture cannot be initialized
     */
    private ConfigurationRepository start(boolean trayOnly, SshTransport.Factory factory) throws Exception {
        AppConfig config = RepositoryTest.config();
        config.setStartInTray(trayOnly);
        return start(config, factory);
    }

    /**
     * Starts the production application with a custom saved profile.
     *
     * @param config profile and startup settings for the fixture
     * @param factory opens the scenario's SSH transport when requested
     * @return repository used by the running application
     * @throws Exception if the fixture cannot be initialized
     */
    private ConfigurationRepository start(AppConfig config, SshTransport.Factory factory) throws Exception {
        ConfigurationRepository repo = new ConfigurationRepository(temp.resolve("config.json"));
        repo.save(config);
        TraySupport.Backend backend =
                (image, label, open, quit) -> CompletableFuture.completedFuture(null);
        Fx.call(
                () -> {
                    app =
                            new SSHAutoConnect(
                                    repo,
                                    new CredentialProtection(new CredentialProtectionTest.Store()),
                                    temp.resolve("no-legacy"),
                                    factory,
                                    backend);
                    stage = new Stage();
                    app.start(stage);
                    return null;
                });
        waitUntil(() -> Fx.call(() -> !stage.getScene().getRoot().isDisable()));
        return repo;
    }

    /**
     * Waits within a deadline for the expected UI state.
     *
     * @param condition condition that must hold
     * @throws Exception if the fixture cannot be initialized or the desktop operation fails
     */
    private static void waitUntil(BooleanSupplier condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (!condition.getAsBoolean() && System.nanoTime() < end) Thread.sleep(25);
        assertTrue(condition.getAsBoolean());
    }

    /**
     * Finds a button by its displayed label in the supplied window.
     *
     * @param window window containing the control
     * @param name visible button label
     * @return button matching the requested label
     */
    private static Button button(Stage window, String name) {
        window.getScene().getRoot().applyCss();
        window.getScene().getRoot().layout();
        return window.getScene().getRoot().lookupAll(".button").stream()
                .filter(n -> n instanceof Button b && b.getText().equals(name))
                .map(n -> (Button) n)
                .findFirst()
                .orElseThrow();
    }

    /**
     * Finds an action in the main menu bar.
     * @param window window that owns the menu bar
     * @param name visible menu entry label
     * @return matching action
     */
    private static MenuItem menuItem(Stage window, String name) {
        var bar = (MenuBar) window.getScene().lookup("#mainMenu");
        return bar.getMenus().stream().flatMap(menu -> menu.getItems().stream())
                .filter(item -> name.equals(item.getText())).findFirst().orElseThrow();
    }

    /**
     * Finds the connection control even when a devices-only profile hides it.
     * @param window application window
     * @return the shared Connect and Disconnect action
     */
    private static Button connectionAction(Stage window) {
        return (Button) window.getScene().lookup("#connectionAction");
    }

    /**
     * Finds the action for a specific configured desktop or KVM device.
     * @param window application window
     * @param id saved endpoint identifier
     * @return the button embedded in that device's row
     */
    private static Button openDevice(Stage window, String id) {
        return (Button) window.getScene().lookup("#open-device-" + id);
    }

    /**
     * Exercises the help menu, single window and packaged texts without opening a browser.
     * @throws Exception if the application cannot start
     */
    @Test
    void aboutShowsLocalNoticesAndRuntime() throws Exception {
        start(false);
        Fx.call(() -> {
            var bar = (MenuBar) stage.getScene().lookup("#mainMenu");
            assertEquals(System.getProperty("os.name").startsWith("Mac"), bar.isUseSystemMenuBar());
            var action = menuItem(stage, "About SSH Auto Connect");
            assertEquals("Help", action.getParentMenu().getText());
            action.fire();
            action.fire();
            var windows = Window.getWindows().stream().filter(AboutWindow.class::isInstance).toList();
            assertEquals(1, windows.size());
            var window = windows.getFirst();
            assertSame(stage, ((Stage) window).getOwner());
            var tabs = ((TabPane) window.getScene().lookup(".tab-pane")).getTabs();
            assertEquals(4, tabs.size());
            assertTrue(((TextArea) tabs.get(1).getContent()).getText().contains("MIT License"));
            assertTrue(((TextArea) tabs.get(2).getContent()).getText().contains("JediTermFX"));
            var report = (Label) tabs.get(3).getContent().lookup(".label");
            assertTrue(report.getText().contains(System.getProperty("java.version")));
            assertFalse(report.getText().contains("${project.version}"));
            window.hide();
            return null;
        });
    }

    /** A failed SSH login stays in the selected profile's Connection view. */
    @Test
    void connectionFailureBelongsToTheFailingProfile() throws Exception {
        var config = RepositoryTest.config();
        var target = config.getProfiles().getFirst().sshTarget();
        target.setPrivateKeyPath(temp.toString());
        target.setAutoConnect(true);
        target.setX11Forwarding(X11ForwardingMode.UNTRUSTED);
        var second = new Profile();
        second.setName("Devices only");
        second.getKvmEndpoints().add(new KvmEndpoint("kvm-fixture", "Fixture", "http://127.0.0.1"));
        config.getProfiles().addFirst(second);
        start(config, (settings, credentials) -> {
            throw new java.io.IOException("Fixture SSH error");
        });
        waitUntil(() -> Fx.call(() -> ((Label) stage.getScene().lookup("#backgroundConnectionMessage"))
                .getText().contains("Fixture SSH error")));
        Fx.call(() -> {
            var scene = stage.getScene();
            var list = (ListView<?>) scene.lookup("#profiles");
            assertFalse(scene.lookup("#connectionMessage").isVisible());
            assertFalse(connectionAction(stage).isVisible());
            assertFalse(openDevice(stage, "kvm-fixture").isDisabled());
            list.getSelectionModel().selectLast();
            assertTrue(((Label) scene.lookup("#x11State")).getText().contains("-X"));
            assertEquals("Connect", connectionAction(stage).getText());
            assertEquals("Fixture SSH error", ((Label) scene.lookup("#connectionMessage")).getText());
            assertFalse(scene.lookup("#backgroundConnectionMessage").isVisible());
            return null;
        });
    }

    /** A context request targets the clicked profile, and the same actions are on the menu bar and sidebar. */
    @Test
    void profileContextMenuTargetsTheClickedProfile() throws Exception {
        var config = RepositoryTest.config();
        var second = new Profile();
        second.setName("Second profile");
        second.getKvmEndpoints().add(new KvmEndpoint("kvm-fixture", "Fixture", "http://127.0.0.1"));
        config.getProfiles().add(second);
        start(config, (settings, credentials) -> new CoordinatorTest.Fake());

        Fx.call(() -> {
            assertNotNull(menuItem(stage, "Application settings"));
            assertEquals("New profile", button(stage, "New profile").getAccessibleText());
            assertEquals(ContentDisplay.GRAPHIC_ONLY, button(stage, "Edit").getContentDisplay());
            var list = (ListView<?>) stage.getScene().lookup("#profiles");
            list.getSelectionModel().clearSelection();
            assertTrue(button(stage, "Edit").isDisabled());
            assertTrue(menuItem(stage, "Delete / exclude").isDisable());
            var cell = list.lookupAll(".list-cell").stream().filter(ListCell.class::isInstance)
                    .map(node -> (ListCell<?>) node)
                    .filter(row -> "Second profile".equals(row.getText())).findFirst().orElseThrow();
            Event.fireEvent(cell, new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED,
                    5, 5, 20, 20, false, new PickResult(cell, 5, 5)));
            assertEquals(1, list.getSelectionModel().getSelectedIndex());
            assertFalse(button(stage, "Edit").isDisabled());
            assertEquals(List.of("New profile", "Edit", "Delete / exclude"),
                    list.getContextMenu().getItems().stream().map(MenuItem::getText).toList());
            list.getContextMenu().hide();
            return null;
        });
    }

    /**
     * Locates the open profile editor window.
     *
     * @return open profile editor window
     */
    private static Stage editor() {
        return Window.getWindows().stream()
                .filter(w -> w instanceof Stage s && "Edit profile".equals(s.getTitle()))
                .map(w -> (Stage) w)
                .findFirst()
                .orElseThrow();
    }

    /** Opens the production X11 tabs against the disposable sshd used by verify-ui.sh. */
    @Test
    @Timeout(75)
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.tabs", matches = "true")
    void twoPrivateX11TabsStartOnDemandAndCloseIndependently() throws Exception {
        var config = RepositoryTest.config();
        var target = config.getProfiles().getFirst().sshTarget();
        target.setHostname("127.0.0.1");
        target.setPort(22);
        target.setUsername("alice");
        target.setPrivateKeyPath(System.getProperty("x11.tabs.key"));
        target.setX11Mode(X11Mode.PRIVATE);
        var before = helperPids();
        try (var monitor = new net.schmizz.sshj.SSHClient()) {
            monitor.setConnectTimeout(5000);
            monitor.setTimeout(5000);
            monitor.loadKnownHosts();
            monitor.connect(target.getHostname(), target.getPort());
            monitor.authPublickey(target.getUsername(), target.getPrivateKeyPath());
            start(config, (settings, secret) -> fail("X11 tab must own a separate SSH transport"));
            var tabs = Fx.call(() -> {
                button(stage, "X11 Terminal").fire();
                button(stage, "X11 Terminal").fire();
                return stage.getScene().getRoot().lookupAll(".tab-pane").stream()
                        .filter(TabPane.class::isInstance).map(TabPane.class::cast)
                        .flatMap(pane -> pane.getTabs().stream())
                        .filter(tab -> tab.getContent() instanceof SshTerminalView)
                        .sorted(Comparator.comparing(Tab::getText)).toList();
            });
            assertEquals(2, tabs.size());
            waitUntil(() -> Fx.call(() -> tabs.stream().allMatch(AppLifecycleTest::privateDisplayReady)));
            assertEquals(before, helperPids());
            for (int i = 0; i < tabs.size(); i++) {
                String group = i == 0 ? "a" : "b";
                enter(tabs.get(i), "for n in 1 2; do "
                        + "(while ! test -f ~/tabs-release; do sleep .05; done; echo) "
                        + "| display-probe \"$DISPLAY\" hold > ~/tab-" + group + "-$n & done; wait");
            }
            var displays = inspectFixture(monitor,
                    "for i in a-1 a-2 b-1 b-2; do while ! test -s ~/tab-$i; do sleep .05; done; done; cat ~/tab-a-1 ~/tab-a-2 ~/tab-b-1 ~/tab-b-2");
            assertEquals(4, displays.size());
            assertTrue(displays.stream().allMatch(vendor -> vendor.matches("VENDOR=WeirdX-[0-9a-f-]{36}")), displays::toString);
            assertEquals(displays.get(0), displays.get(1));
            assertEquals(displays.get(2), displays.get(3));
            assertNotEquals(displays.get(0), displays.get(2));
            var active = helperPids();
            assertEquals(before.size() + 2, active.size());

            closeTab(tabs.getFirst());
            waitUntil(() -> helperPids().size() == before.size() + 1);
            assertTrue(active.containsAll(helperPids()));
            inspectFixture(monitor, "touch ~/tabs-release");
            enter(tabs.getLast(), "display-probe \"$DISPLAY\" > ~/tab-survived");
            assertEquals(List.of(displays.get(2)), inspectFixture(monitor,
                    "while ! test -s ~/tab-survived; do sleep .05; done; cat ~/tab-survived"));
            // The one remaining tab can close its final X window and later obtain the same display.
            enter(tabs.getLast(), "xmessage -timeout 1 'Integrated tab fixture'; display-probe \"$DISPLAY\" > ~/tab-reused");
            assertEquals(List.of(displays.get(2)), inspectFixture(monitor,
                    "while ! test -s ~/tab-reused; do sleep .05; done; cat ~/tab-reused"));
            assertEquals(before.size() + 1, helperPids().size());
            quitForQualification();
            waitUntil(() -> helperPids().equals(before));
        }
    }

    /** Drives actual Quit while a probe, SSH login, or helper bootstrap is blocked. */
    @Test
    @Timeout(25)
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(
            named = "x11.quit.phase", matches = "probe|login|bootstrap")
    void quitCancelsPendingX11() throws Exception {
        String phase = System.getProperty("x11.quit.phase");
        var config = RepositoryTest.config();
        var target = config.getProfiles().getFirst().sshTarget();
        target.setHostname("127.0.0.1");
        target.setUsername("alice");
        target.setPrivateKeyPath(System.getProperty("x11.tabs.key"));
        target.setX11Mode(phase.equals("probe") ? X11Mode.AUTOMATIC : X11Mode.PRIVATE);
        try (var listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setSoTimeout(6_000);
            if (phase.equals("login")) target.setPort(listener.getLocalPort());
            start(config, (settings, credentials) -> fail("X11 tab must use its dedicated login"));
            var tab = Fx.call(() -> {
                button(stage, "X11 Terminal").fire();
                return stage.getScene().getRoot().lookupAll(".tab-pane").stream()
                        .filter(TabPane.class::isInstance).map(TabPane.class::cast)
                        .flatMap(pane -> pane.getTabs().stream())
                        .filter(candidate -> candidate.getContent() instanceof SshTerminalView)
                        .findFirst().orElseThrow();
            });
            if (phase.equals("login")) {
                try (var peer = listener.accept()) {
                    peer.setSoTimeout(4_000);
                    quitForQualification();
                    peer.getInputStream().readAllBytes();
                }
            } else {
                if (phase.equals("bootstrap")) {
                    waitUntil(() -> Fx.call(() -> privateDisplayReady(tab)));
                    enter(tab, "display-probe \"$DISPLAY\"");
                }
                Path marker = Path.of("/tmp/x11-quit-" + phase);
                waitUntil(() -> Files.isRegularFile(marker));
                long pid = Long.parseLong(Files.readString(marker).strip());
                assertTrue(ProcessHandle.of(pid).isPresent());
                quitForQualification();
                waitUntil(() -> ProcessHandle.of(pid).isEmpty());
            }
        }
    }

    /** Invokes the real Quit action in a standalone JavaFX test run. */
    void quitForQualification() {
        quitTest = true;
        Fx.call(() -> {
            menuItem(stage, "Quit").fire();
            return null;
        });
    }

    /** Reads remote verification output through an independent fixture login. */
    private static List<String> inspectFixture(net.schmizz.sshj.SSHClient monitor, String command) throws Exception {
        try (var session = monitor.startSession(); var cmd = session.exec("timeout 7 sh -c '" + command + "'")) {
            cmd.join(8, TimeUnit.SECONDS);
            assertEquals(0, cmd.getExitStatus());
            return new String(cmd.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        }
    }

    /** Lists the native helper children of the app, excluding unrelated processes. */
    private static Set<Long> helperPids() {
        try (var children = ProcessHandle.current().children()) {
            return children.filter(p -> p.info().command().orElse("").endsWith("/SSHAutoConnect-WeirdX"))
                    .map(ProcessHandle::pid).collect(java.util.stream.Collectors.toSet());
        }
    }

    /** Checks whether the real terminal widget has attached its dedicated SSH shell. */
    private static boolean privateDisplayReady(Tab tab) {
        return tab.getContent().lookupAll(".label").stream().anyMatch(node ->
                node instanceof Label label && label.getText().startsWith("WeirdX · private SSH display"));
    }

    /** Sends command keys through the terminal widget's ordinary JavaFX input path. */
    private static void enter(Tab tab, String command) {
        Fx.call(() -> {
            tab.getTabPane().getSelectionModel().select(tab);
            var canvas = ((SshTerminalView) tab.getContent()).focusTarget();
            // The widget resets its typed-event guard on a key press, as a native keyboard does.
            javafx.event.Event.fireEvent(canvas, new javafx.scene.input.KeyEvent(
                    javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.UNDEFINED,
                    false, false, false, false));
            for (char c : command.toCharArray()) {
                javafx.event.Event.fireEvent(canvas, new javafx.scene.input.KeyEvent(
                        javafx.scene.input.KeyEvent.KEY_TYPED, Character.toString(c), "",
                        javafx.scene.input.KeyCode.UNDEFINED, false, false, false, false));
            }
            javafx.event.Event.fireEvent(canvas, new javafx.scene.input.KeyEvent(
                    javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.ENTER,
                    false, false, false, false));
            return null;
        });
    }

    /** Closes the Dockable using the tab header's close action. */
    private static void closeTab(Tab tab) {
        Fx.call(() -> {
            tab.getContextMenu().getItems().stream().filter(item -> item.getText().equals("Close"))
                    .findFirst().orElseThrow().fire();
            return null;
        });
    }

    /**
     * Loads the production docking shell and opens a session view only once for a given ID.
     *
     * @throws Exception if the application fixture cannot start
     */
    @Test
    void applicationOpensLiveContentInTheWorkspace() throws Exception {
        start(false);
        Fx.call(() -> {
            assertInstanceOf(DockPane.class, stage.getScene().lookup("#sessionDock"));
            DockableId id = new DockableId("test-session");
            TextArea content = new TextArea("Session state");
            Dockable session = new Dockable(id, content);
            session.setTitle("Session");
            assertInstanceOf(ActionResult.Applied.class, app.openSessionView(id, () -> session));
            menuItem(stage, "Connection").fire();
            app.openSessionView(id, () -> fail("An open session should keep its original view"));
            assertSame(stage.getScene(), content.getScene());
            assertEquals("Session state", content.getText());
            return null;
        });
    }

    /**
     * Opens a desktop-only profile and cancels, retries, and closes its real direct TCP session.
     *
     * @throws Exception if the fixture cannot be initialized or the RDP connection misses a deadline
     */
    @Test
    @Timeout(20)
    void directRdpTabCancelsAndRetriesWithoutAnSshTarget() throws Exception {
        try (var windows = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            windows.setSoTimeout(5_000);
            var config = RepositoryTest.config();
            config.setKeyboardSource(KeyboardSource.GERMAN_APPLE);
            var profile = config.getProfiles().getFirst();
            profile.getTargets().clear();
            profile.getDesktopEndpoints().add(new DesktopEndpoint(UUID.randomUUID().toString(),
                    "Windows fixture", DesktopProtocol.RDP, "127.0.0.1", windows.getLocalPort(),
                    null, "win-fixture.example.test", "tester", "WIN-FIXTURE", RdpKeyboardLayout.US));
            start(config, (target, credentials) -> fail("Direct RDP must not open SSH"));
            Tab tab = Fx.call(() -> {
                assertFalse(connectionAction(stage).isVisible());
                var open = openDevice(stage, profile.getDesktopEndpoints().getFirst().id());
                assertFalse(open.isDisabled());
                open.fire();
                return stage.getScene().getRoot().lookupAll(".tab-pane").stream()
                        .filter(TabPane.class::isInstance).map(TabPane.class::cast)
                        .flatMap(pane -> pane.getTabs().stream())
                        .filter(candidate -> candidate.getContent() instanceof RdpSessionView)
                        .findFirst().orElseThrow();
            });
            Fx.call(() -> {
                var summary = (Label) tab.getContent().lookup("#keyboardSummary");
                assertEquals("Keyboard: Deutsch (Apple) → US (Windows)", summary.getText());
                @SuppressWarnings("unchecked")
                var layout = (ComboBox<RdpKeyboardLayout>) tab.getContent().lookup("#layout");
                layout.setValue(RdpKeyboardLayout.GERMAN);
                assertEquals("Keyboard: Deutsch (Apple) → Deutsch (Windows)", summary.getText());
                return null;
            });
            for (boolean closeTab : List.of(false, true)) {
                Fx.call(() -> {
                    var pass = (PasswordField) tab.getContent().lookup("#password");
                    pass.setText("test fixture only");
                    button(stage, "Connect to Windows").fire();
                    assertTrue(pass.getText().isEmpty());
                    return null;
                });
                try (var peer = windows.accept()) {
                    peer.setSoTimeout(3_000);
                    assertEquals(3, peer.getInputStream().read(), "RDP TPKT connection request");
                    Fx.call(() -> {
                        if (closeTab) tab.getContextMenu().getItems().get(2).fire();
                        else button(stage, "Cancel").fire();
                        return null;
                    });
                    assertTrue(peer.getInputStream().readAllBytes().length > 0);
                }
                if (!closeTab) {
                    waitUntil(() -> Fx.call(() -> ((Label) tab.getContent().lookup("#status"))
                            .getText().equals("Connection cancelled.")));
                    Fx.call(() -> {
                        assertEquals(RdpKeyboardLayout.US,
                                ((ComboBox<?>) tab.getContent().lookup("#layout")).getValue());
                        return null;
                    });
                }
            }
        }
    }

    /**
     * Editing and cancelling isolate the draft and saving commits through the repository.
     *
     * @throws Exception if the fixture cannot be initialized or the desktop operation fails
     */
    @Test
    void realApplicationOpensComponentEditorCancelsAndSavesThroughRepository() throws Exception {
        ConfigurationRepository repo = start(false);
        Fx.call(
                () -> {
                    assertTrue(stage.isShowing());
                    snapshot(stage, "main-window");
                    button(stage, "Edit").fire();
                    Stage edit = editor();
                    edit.getScene().getRoot().applyCss();
                    edit.getScene().getRoot().layout();
                    snapshot(edit, "target-editor");
                    ((TextField) edit.getScene().lookup("#hostname")).setText("cancelled-host");
                    button(edit, "Cancel").fire();
                    return null;
                });
        assertEquals(
                "example.test",
                repo.load().getProfiles().getFirst().getTargets().getFirst().getHostname());
        Fx.call(
                () -> {
                    button(stage, "Edit").fire();
                    Stage edit = editor();
                    edit.getScene().getRoot().applyCss();
                    edit.getScene().getRoot().layout();
                    ((TextField) edit.getScene().lookup("#hostname")).setText("saved-host");
                    button(edit, "Save").fire();
                    return null;
                });
        waitUntil(
                () ->
                        Fx.call(
                                () ->
                                        Window.getWindows().stream()
                                                .noneMatch(
                                                        w ->
                                                                w instanceof Stage s
                                                                        && "Edit profile"
                                                                                .equals(
                                                                                        s
                                                                                                .getTitle()))));
        assertEquals(
                "saved-host",
                repo.load().getProfiles().getFirst().getTargets().getFirst().getHostname());
    }

    /**
     * Checks each edge marker and centre, Escape, nested splits and actual content identity.
     * @throws Exception on fixture failure
     */
    @Test void splitWorkspaceAndPreview() throws Exception {
        start(false);
        Fx.call(() -> {
            var right = new TextArea("live session");
            var rightId = new DockableId("right");
            app.openSessionView(rightId, () -> new Dockable(rightId, right));
            var root = stage.getScene().getRoot();
            root.applyCss();
            root.layout();
            var tabs = (TabPane) root.lookup(".tab-pane");
            var header = tabs.lookup("#" + tabs.getSelectionModel().getSelectedItem().getId());
            var start = header.localToScreen(header.getLayoutBounds());
            var bounds = tabs.localToScreen(tabs.getLayoutBounds());
            var strip = tabs.lookup(".tab-header-area");
            double top = strip.localToScreen(strip.getLayoutBounds()).getMaxY();
            pointer(header, MouseEvent.MOUSE_PRESSED, start.getCenterX(), start.getCenterY(), false);
            record Preview(double x, double y, double width, double height) {}
            for (var point : List.of(
                    new Preview(bounds.getMinX() + 5, bounds.getCenterY(), .5, 1),
                    new Preview(bounds.getMaxX() - 5, bounds.getCenterY(), .5, 1),
                    new Preview(bounds.getCenterX(), top + 5, 1, .5),
                    new Preview(bounds.getCenterX(), bounds.getMaxY() - 5, 1, .5),
                    new Preview(bounds.getCenterX(), bounds.getCenterY(), 1, 1))) {
                pointer(header, MouseEvent.MOUSE_DRAGGED, point.x(), point.y(), false);
                var frame = (javafx.scene.shape.Rectangle) root.lookup(".dock-drop-indicator");
                assertTrue(frame.isVisible());
                assertTrue(frame.localToScreen(frame.getBoundsInLocal()).contains(point.x(), point.y()));
                assertEquals(point.width(), frame.getWidth() / bounds.getWidth(), .08);
                assertEquals(point.height(), frame.getHeight() / bounds.getHeight(), .08);
            }
            Event.fireEvent(header, new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED,
                    "", "", javafx.scene.input.KeyCode.ESCAPE, false, false, false, false));
            assertFalse(root.lookup(".dock-drop-indicator").isVisible());
            assertEquals(1, root.lookupAll(".tab-pane").size());
            menuItem(stage, "Split Right").fire();
            root.applyCss();
            root.layout();
            assertEquals(2, root.lookupAll(".tab-pane").size());
            var split = (SplitPane) root.lookup("#sessionDock").lookup(".split-pane");
            double before = right.getWidth();
            split.setDividerPositions(.35);
            root.layout();
            assertTrue(right.getWidth() > before + 20);
            var downId = new DockableId("down");
            var down = new TextArea("bottom");
            app.openSessionView(downId, () -> new Dockable(downId, down));
            menuItem(stage, "Split Down").fire();
            root.applyCss();
            root.layout();
            assertEquals(3, root.lookupAll(".tab-pane").size());
            assertEquals(2, root.lookupAll(".dock-divider").size());
            assertSame(stage.getScene(), right.getScene());
            assertEquals("live session", right.getText());
            assertTrue(down.localToScreen(down.getLayoutBounds()).getMinY() > bounds.getCenterY() - 10);
            return null;
        });
    }

    /**
     * Exercises two separate window hosts, a cross-window file move, joining, splitting and return.
     * @throws Exception on fixture, layout or transfer failure
     */
    @Test @Timeout(30)
    void floatingFilesJoinSplitAndReturn() throws Exception {
        var config = RepositoryTest.config();
        var inbox = Files.createDirectory(temp.resolve("Inbox")).toRealPath();
        var outbox = Files.createDirectory(temp.resolve("Archive"));
        config.setFileRoots(List.of(inbox.toString(), outbox.toString()));
        Files.writeString(inbox.resolve("Test.java"), "class Test {}");
        for (String name : List.of("Notes.md", "Settings.properties", "Report.pdf", "Project.docx", "data.json"))
            Files.writeString(inbox.resolve(name), "fixture");
        Files.createDirectory(inbox.resolve("Documents"));
        Files.createDirectory(inbox.resolve("Documents/sub"));
        Files.writeString(inbox.resolve("Documents/sub/nested.txt"), "nested");
        start(config, (settings, credentials) -> fail());
        Fx.call(() -> {
            menuItem(stage, "New file window").fire();
            menuItem(stage, "New file window").fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> browsers().size() == 2 && browsers().stream()
                .allMatch(view -> ((ListView<?>) view.lookup("#entries")).getItems().size() == 7)));
        var views = Fx.call(AppLifecycleTest::browsers);
        var left = views.getFirst();
        var right = views.getLast();
        var first = Fx.call(() -> (Stage) left.getScene().getWindow());
        var second = Fx.call(() -> (Stage) right.getScene().getWindow());
        Fx.call(() -> {
            assertNotSame(first, second);
            assertNotEquals(first.getX(), second.getX());
            snapshot(first, "file-list");
            ((ToggleButton) left.lookup("#icons")).fire();
            snapshot(first, "file-icons");
            ((ToggleButton) left.lookup("#icons")).fire();
            var screen = Screen.getPrimary().getVisualBounds();
            for (var host : List.of(first, second)) {
                host.setWidth(screen.getWidth() * .46);
                host.setX(screen.getMinX() + (host == first ? 0 : screen.getWidth() * .51));
                host.setY(screen.getMinY() + 10);
            }
            ((ComboBox<?>) right.lookup("#locations")).getSelectionModel().select(1);
            return null;
        });
        waitUntil(() -> Fx.call(() -> ((Label) right.lookup("#message")).getText().equals("0 items")));
        var observer = Fx.call(() -> NativeDrop.observe(left, inbox.resolve("Documents/sub")));
        waitUntil(() -> Fx.call(() -> ((Label) observer.lookup("#message")).getText().equals("1 items")));
        Fx.call(() -> {
            var list = (ListView<?>) left.lookup("#entries");
            var source = list.lookupAll(".list-cell").stream().filter(n -> n instanceof ListCell<?> c
                    && c.getItem() instanceof FileEntry entry && entry.name().equals("Test.java"))
                    .map(ListCell.class::cast).findFirst().orElseThrow();
            list.getSelectionModel().clearAndSelect(source.getIndex());
            list.getSelectionModel().select(0);
            NativeDrop.deliver(left, right.lookup("#entries"), true);
            return null;
        });
        waitUntil(() -> Files.exists(outbox.resolve("Test.java")) && !Files.exists(inbox.resolve("Test.java"))
                && Files.exists(outbox.resolve("Documents/sub/nested.txt")) && !Files.exists(inbox.resolve("Documents"))
                && Fx.call(() -> ((Label) right.lookup("#message")).getText().equals("2 items")));
        waitUntil(() -> Fx.call(() -> ((TextField) observer.lookup("#address")).getText().equals(inbox.toString())));
        NativeDrop.assertNoScan(left, inbox.resolve("Documents"));
        Fx.call(() -> {
            observer.close();
            return null;
        });
        Fx.call(() -> {
            var source = (TabPane) first.getScene().lookup(".tab-pane");
            var target = (TabPane) second.getScene().lookup(".tab-pane");
            var header = source.lookup("#" + source.getTabs().getFirst().getId());
            var start = header.localToScreen(header.getLayoutBounds());
            var end = target.localToScreen(target.getLayoutBounds());
            pointer(header, MouseEvent.MOUSE_PRESSED, start.getCenterX(), start.getCenterY(), false);
            pointer(header, MouseEvent.MOUSE_DRAGGED, end.getCenterX(), end.getCenterY(), false);
            assertTrue(second.getScene().lookup(".dock-drop-indicator").isVisible());
            pointer(header, MouseEvent.MOUSE_RELEASED, end.getCenterX(), end.getCenterY(), false);
            assertFalse(first.isShowing());
            assertSame(second, left.getScene().getWindow());
            var group = (TabPane) second.getScene().lookup(".tab-pane");
            assertEquals(2, group.getTabs().size());
            group.getSelectionModel().select(group.getTabs().stream().filter(t -> t.getContent() == right)
                    .findFirst().orElseThrow());
            var root = second.getScene().getRoot();
            root.applyCss();
            root.layout();
            var peer = group.getTabs().stream().filter(t -> t.getContent() == left).findFirst().orElseThrow();
            NativeDrop.hover(group.lookup("#" + peer.getId()));
            assertSame(peer, group.getSelectionModel().getSelectedItem());
            root.applyCss();
            root.layout();
            var selected = group.lookup("#" + group.getSelectionModel().getSelectedItem().getId());
            var grip = selected.localToScreen(selected.getLayoutBounds());
            var area = group.localToScreen(group.getLayoutBounds());
            pointer(selected, MouseEvent.MOUSE_PRESSED, grip.getCenterX(), grip.getCenterY(), false);
            pointer(selected, MouseEvent.MOUSE_DRAGGED, area.getMaxX() - 6, area.getCenterY(), false);
            var marker = second.getScene().lookup(".dock-drop-indicator");
            assertTrue(marker.isVisible());
            assertEquals(area.getWidth() / 2, marker.getLayoutBounds().getWidth(), 5);
            pointer(selected, MouseEvent.MOUSE_RELEASED, area.getMaxX() - 6, area.getCenterY(), false);
            root.applyCss();
            root.layout();
            assertEquals(2, root.lookupAll(".tab-pane").size());
            var moved = root.lookupAll(".tab-pane").stream().map(TabPane.class::cast)
                    .flatMap(pane -> pane.getTabs().stream()).filter(tab -> tab.getContent() == left)
                    .findFirst().orElseThrow();
            var menu = moved.getContextMenu();
            menu.getOnShowing().handle(null);
            menu.getItems().stream().filter(item -> item.getText().equals("Return to main"))
                    .findFirst().orElseThrow().fire();
            assertSame(stage, left.getScene().getWindow());
            assertSame(second, right.getScene().getWindow());
            assertEquals(1, root.lookupAll(".tab-pane").size());
            return null;
        });
    }

    /**
     * Directly drops a floating tab on a peer edge, then closes only that tab.
     * @throws Exception on fixture or layout failure
     */
    @Test void floatingEdgeAndIndependentClose() throws Exception {
        var config = RepositoryTest.config();
        config.setFileRoots(List.of(temp.toString()));
        start(config, (settings, credentials) -> fail());
        Fx.call(() -> {
            menuItem(stage, "New file window").fire();
            menuItem(stage, "New file window").fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> browsers().size() == 2 && browsers().stream()
                .allMatch(view -> ((TreeView<?>) view.lookup("#folders")).getRoot() != null)));
        var views = Fx.call(AppLifecycleTest::browsers);
        var source = views.getFirst();
        var peer = views.getLast();
        Fx.call(() -> {
            var host = (Stage) source.getScene().getWindow();
            var other = (Stage) peer.getScene().getWindow();
            var screen = Screen.getPrimary().getVisualBounds();
            host.setWidth(.45 * screen.getWidth());
            host.setX(screen.getMinX());
            other.setWidth(.45 * screen.getWidth());
            other.setX(screen.getMinX() + .5 * screen.getWidth());
            return null;
        });
        waitUntil(() -> Fx.call(() -> source.getScene().getWidth() < Screen.getPrimary().getVisualBounds().getWidth() / 2));
        Fx.call(() -> {
            var host = (Stage) source.getScene().getWindow();
            var tabs = (TabPane) host.getScene().lookup(".tab-pane");
            var header = tabs.lookup("#" + tabs.getTabs().getFirst().getId());
            var target = peer.getScene().lookup(".tab-pane");
            var start = header.localToScreen(header.getLayoutBounds());
            var area = target.localToScreen(target.getLayoutBounds());
            pointer(header, MouseEvent.MOUSE_PRESSED, start.getCenterX(), start.getCenterY(), false);
            pointer(header, MouseEvent.MOUSE_DRAGGED, area.getMaxX() - 6, area.getCenterY(), false);
            var frame = peer.getScene().lookup(".dock-drop-indicator");
            assertTrue(frame.isVisible());
            assertEquals(area.getWidth() / 2, frame.getLayoutBounds().getWidth(), 5);
            pointer(header, MouseEvent.MOUSE_RELEASED, area.getMaxX() - 6, area.getCenterY(), false);
            assertFalse(host.isShowing());
            assertSame(peer.getScene(), source.getScene());
            var root = peer.getScene().getRoot();
            root.applyCss();
            root.layout();
            assertEquals(2, root.lookupAll(".tab-pane").size());
            return null;
        });
        var tab = Fx.call(() -> peer.getScene().getRoot().lookupAll(".tab-pane").stream()
                .map(TabPane.class::cast).flatMap(pane -> pane.getTabs().stream())
                .filter(item -> item.getContent() == source).findFirst().orElseThrow());
        closeTab(tab);
        waitUntil(() -> Fx.call(() -> browsers().equals(List.of(peer))));
        Fx.call(() -> {
            peer.refresh();
            return null;
        });
        waitUntil(() -> Fx.call(() -> ((Label) peer.lookup("#message")).getText().endsWith("items")));
    }

    /**
     * Fires a real JavaFX mouse event with screen coordinates at a captured node.
     * @param node event recipient
     * @param type mouse event type
     * @param x screen x
     * @param y screen y
     * @param copy request the platform copy override
     */
    private static void pointer(javafx.scene.Node node, javafx.event.EventType<MouseEvent> type,
                                double x, double y, boolean copy) {
        Event.fireEvent(node, new MouseEvent(type, 1, 1, x, y, MouseButton.PRIMARY, 1,
                false, copy, copy, false, type != MouseEvent.MOUSE_RELEASED,
                false, false, false, false, false, new PickResult(node, 1, 1)));
    }

    /**
     * Drags a file onto a folder and verifies the conflict details and response on a second drop.
     * @throws Exception on fixture or transfer failure
     */
    @Test @Timeout(25)
    void fileDragAndConflict() throws Exception {
        var config = RepositoryTest.config();
        config.setFileRoots(List.of(temp.toString()));
        Files.createDirectory(temp.resolve("destination"));
        var file = Files.writeString(temp.resolve("fixture.txt"), "hello");
        var copy = temp.resolve("destination/fixture.txt");
        start(config, (settings, credentials) -> fail());
        Fx.call(() -> {
            menuItem(stage, "New file window").fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> browsers().size() == 1
                && ((ListView<?>) browsers().getFirst().lookup("#entries")).getItems().size() >= 3));
        var view = Fx.call(() -> browsers().getFirst());
        for (int attempt = 0; attempt < 2; attempt++) {
            Fx.call(() -> {
                view.applyCss();
                view.layout();
                var list = (ListView<?>) view.lookup("#entries");
                var cells = list.lookupAll(".list-cell").stream().filter(ListCell.class::isInstance)
                        .map(ListCell.class::cast).filter(c -> c.getItem() instanceof FileEntry).toList();
                var source = cells.stream().filter(c -> ((FileEntry) c.getItem()).name().equals("fixture.txt"))
                        .findFirst().orElseThrow();
                var target = cells.stream().filter(c -> ((FileEntry) c.getItem()).name().equals("destination"))
                        .findFirst().orElseThrow();
                list.getSelectionModel().clearAndSelect(source.getIndex());
                NativeDrop.deliver(view, target, false);
                return null;
            });
            if (attempt == 0) {
                waitUntil(() -> Files.exists(copy) && Fx.call(() -> view.lookup("#transfers") != null
                        && ((Label) view.lookup("#message")).getText().endsWith("items")));
                assertEquals("hello", Files.readString(file));
                Files.writeString(file, "changed");
            } else {
                waitUntil(() -> Fx.call(() -> Window.getWindows().stream().anyMatch(w -> w instanceof Stage s
                        && "File conflict".equals(s.getTitle()))));
                Fx.call(() -> {
                    var dialog = Window.getWindows().stream().filter(w -> w instanceof Stage s
                            && "File conflict".equals(s.getTitle())).findFirst().orElseThrow();
                    var pane = (DialogPane) dialog.getScene().getRoot();
                    assertTrue(pane.getContentText().contains("7 bytes"));
                    assertTrue(pane.getContentText().contains("5 bytes"));
                    assertTrue(pane.getContentText().contains("Modified"));
                    var overwrite = pane.getButtonTypes().stream().filter(b -> b.getText().equals("Overwrite"))
                            .findFirst().orElseThrow();
                    ((Button) pane.lookupButton(overwrite)).fire();
                    return null;
                });
                waitUntil(() -> copy.toFile().length() == 7);
                assertEquals("changed", Files.readString(copy));
            }
        }
    }

    /**
     * Opens a real docked Files tab with the application's own export queue.
     * @param directory isolated configuration home
     * @param target loopback SSH endpoint
     * @param factory local fixture transport
     * @return the connected tab
     * @throws Exception on configuration, login or layout failure
     */
    FilesView openExport(Path directory, SshConfig target, SshTransport.Factory factory) throws Exception {
        temp = directory;
        var config = RepositoryTest.config();
        var ssh = config.getProfiles().getFirst().sshTarget();
        ssh.setHostname(target.getHostname());
        ssh.setUsername(target.getUsername());
        ssh.setPort(target.getPort());
        ssh.setPrivateKeyPath(temp.toString());
        ssh.setAutoConnect(true);
        config.setFileRoots(List.of(temp.toString()));
        start(config, factory);
        waitUntil(() -> Fx.call(() -> !button(stage, "Files").isDisabled()));
        Fx.call(() -> {
            button(stage, "Files").fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> browsers().size() == 1));
        return Fx.call(() -> {
            var files = browsers().getFirst();
            assertNotNull(files.targetId());
            var host = (Stage) files.getScene().getWindow();
            host.setWidth(880);
            host.setHeight(600);
            host.setX(25);
            host.setY(50);
            host.toFront();
            return files;
        });
    }

    /**
     * Closes the actual docked tab before the external receiver may read.
     * @param files tab content
     * @throws Exception if closing fails
     */
    static void closeExport(FilesView files) throws Exception {
        var tab = Fx.call(() -> files.getScene().getRoot().lookupAll(".tab-pane").stream()
                .map(TabPane.class::cast).flatMap(pane -> pane.getTabs().stream())
                .filter(item -> item.getContent() == files).findFirst().orElseThrow());
        closeTab(tab);
        waitUntil(() -> Fx.call(() -> browsers().isEmpty()));
    }

    /**
     * Finds live file views across all hosts.
     * @return visible and background file tabs
     */
    private static List<FilesView> browsers() {
        return Window.getWindows().stream().filter(w -> w instanceof Stage)
                .flatMap(w -> w.getScene().getRoot().lookupAll(".tab-pane").stream())
                .map(TabPane.class::cast).flatMap(pane -> pane.getTabs().stream())
                .map(Tab::getContent).filter(FilesView.class::isInstance).map(FilesView.class::cast).toList();
    }

    /**
     * Checks local startup, multiple views, lazy branches, stale results and reconnect by target ID.
     * @throws Exception on fixture or navigation failure
     */
    @Test @Timeout(30)
    void independentBrowsersSurviveLossAndCloseOnDisconnect() throws Exception {
        var config = RepositoryTest.config();
        var ssh = config.getProfiles().getFirst().sshTarget();
        ssh.setPrivateKeyPath(temp.toString());
        ssh.setAutoConnect(true);
        config.setFileRoots(List.of(temp.toString(), "Home", "Computer"));
        var first = new CoordinatorTest.Fake();
        var connections = new java.util.concurrent.atomic.AtomicInteger();
        var reads = new CopyOnWriteArrayList<String>();
        var cancelled = new CountDownLatch(1);
        start(config, (settings, credentials) -> {
            int generation = connections.incrementAndGet();
            return new CoordinatorTest.Fake() {
                @Override public boolean connected() { return super.connected() && (generation > 1 || first.connected()); }
                @Override public RemoteDirectory listFiles(String path, AtomicBoolean token) {
                    reads.add(generation + ":" + path);
                    if (generation == 2 && "/nested".equals(path) && Collections.frequency(reads, "2:/nested") == 1)
                        throw new IllegalStateException("Retry listing");
                    if ("/slow".equals(path)) {
                        try {
                            cancelled.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    return new RemoteDirectory(path == null ? "/" : path, List.of(
                            new FileEntry("folder", true, false, 0), new FileEntry("file", false, true, 4)));
                }
                @Override public void cancelListing(AtomicBoolean token) { cancelled.countDown(); }
            };
        });
        waitUntil(() -> Fx.call(() -> !button(stage, "Files").isDisabled()));
        Fx.call(() -> {
            menuItem(stage, "New file window").fire();
            button(stage, "Files").fire();
            button(stage, "Files").fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> browsers().size() == 3 && browsers().stream()
                .allMatch(view -> ((TreeView<?>) view.lookup("#folders")).getRoot() != null)));
        var remote = Fx.call(() -> browsers().stream().filter(v -> v.targetId() != null).toList());
        assertEquals(2, remote.size());
        var view = remote.getFirst();
        Fx.call(() -> {
            assertNotSame(stage, view.getScene().getWindow());
            assertEquals(4, ((ComboBox<?>) view.lookup("#locations")).getItems().size());
            assertFalse(reads.contains("1:/folder"));
            ((TreeView<?>) view.lookup("#folders")).getRoot().getChildren().getFirst().setExpanded(true);
            ((ToggleButton) view.lookup("#icons")).fire();
            view.applyCss();
            view.layout();
            assertEquals(2, view.lookupAll(".file-tile").size());
            return null;
        });
        waitUntil(() -> reads.contains("1:/folder"));
        Fx.call(() -> {
            var address = (TextField) view.lookup("#address");
            address.setText("/nested");
            address.fireEvent(new ActionEvent());
            return null;
        });
        waitUntil(() -> Fx.call(() -> ((Label) view.lookup("#message")).getText().equals("2 items")
                && reads.contains("1:/nested")));
        Fx.call(() -> {
            var address = (TextField) view.lookup("#address");
            address.setText("/slow");
            address.fireEvent(new ActionEvent());
            return null;
        });
        waitUntil(() -> reads.contains("1:/slow"));
        first.close();
        waitUntil(() -> Fx.call(() -> remote.stream().allMatch(v -> v.lookup("#offline").isVisible()
                && v.lookup("#browser").isDisabled())));
        assertTrue(cancelled.await(2, TimeUnit.SECONDS));
        Fx.call(() -> {
            Platform.runLater(() -> {
                var dialog = Window.getWindows().stream().filter(w -> w instanceof Stage s
                        && s.getTitle() != null && s.getTitle().startsWith("Authenticate:"))
                        .findFirst().orElseThrow();
                var pane = (DialogPane) dialog.getScene().getRoot();
                ((Button) pane.lookupButton(ButtonType.OK)).fire();
            });
            connectionAction(stage).fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> remote.stream().noneMatch(v -> v.lookup("#offline").isVisible())
                && reads.contains("2:/") && ((Label) view.lookup("#message")).getText().equals("Retry listing")));
        Fx.call(() -> {
            view.refresh();
            return null;
        });
        waitUntil(() -> Collections.frequency(reads, "2:/nested") == 2);
        Fx.call(() -> {
            connectionAction(stage).fire();
            return null;
        });
        waitUntil(() -> Fx.call(() -> browsers().size() == 1 && browsers().getFirst().targetId() == null));
    }

    /**
     * Disconnects dependent views and prevents new ones from opening during cleanup.
     * @throws Exception if the application fixture or SSH transition misses its deadline
     */
    @Test
    @Timeout(20)
    void disconnectClosesOnlyViewsThatDependOnTheSshTarget() throws Exception {
        AppConfig config = RepositoryTest.config();
        Profile profile = config.getProfiles().getFirst();
        SshConfig target = profile.sshTarget();
        target.setPrivateKeyPath(temp.toString());
        target.setAutoConnect(true);
        var direct = new DesktopEndpoint("direct", "Direct", DesktopProtocol.RDP,
                "127.0.0.1", 3389, null, "direct.example.test", null, null);
        var forwarded = new DesktopEndpoint("forwarded-rdp", "Forwarded RDP", DesktopProtocol.RDP,
                "127.0.0.1", 3389, target.getId(), "forwarded.example.test", null, null);
        profile.getDesktopEndpoints().addAll(List.of(
                forwarded,
                new DesktopEndpoint("forwarded-vnc", "Forwarded VNC", DesktopProtocol.VNC,
                        "127.0.0.1", 5900, target.getId(), null, null, null),
                direct));
        start(config, (settings, credentials) -> new CoordinatorTest.Fake());
        waitUntil(() -> Fx.call(() -> !button(stage, "Files").isDisabled()));
        TabPane pane = Fx.call(() -> {
            button(stage, "Files").fire();
            menuItem(stage, "Connection").fire();
            button(stage, "New terminal").fire();
            menuItem(stage, "Connection").fire();
            openDevice(stage, forwarded.id()).fire();
            menuItem(stage, "Connection").fire();
            openDevice(stage, "forwarded-vnc").fire();
            menuItem(stage, "Connection").fire();
            openDevice(stage, direct.id()).fire();
            menuItem(stage, "Connection").fire();
            var tabs = (TabPane) stage.getScene().lookup(".tab-pane");
            assertEquals(5, tabs.getTabs().size());
            assertEquals(1, browsers().size());
            assertEquals("Disconnect", connectionAction(stage).getText());
            connectionAction(stage).fire();
            assertTrue(connectionAction(stage).isDisabled());
            assertEquals("Disconnecting…", connectionAction(stage).getText());
            assertFalse(openDevice(stage, direct.id()).isDisabled());
            for (Button open : List.of(button(stage, "Files"), button(stage, "New terminal"),
                    openDevice(stage, forwarded.id()), openDevice(stage, "forwarded-vnc"))) {
                assertTrue(open.isDisabled(), open.getAccessibleText());
                open.getOnAction().handle(new ActionEvent());
            }
            return tabs;
        });
        waitUntil(() -> Fx.call(() -> pane.getTabs().size() == 2));
        assertTrue(Fx.call(() -> pane.getTabs().stream().anyMatch(tab -> tab.getText().contains("Direct"))));
        waitUntil(() -> Fx.call(() -> !openDevice(stage, forwarded.id()).isDisabled()));
        Fx.call(() -> {
            openDevice(stage, forwarded.id()).fire();
            assertEquals(3, pane.getTabs().size());
            return null;
        });
    }

    /** Chooses a display backend in the bound profile editor. */
    @SuppressWarnings("unchecked")
    private static void chooseX11Mode(Stage editor, X11Mode mode) {
        ((ComboBox<X11Mode>) editor.getScene().lookup("#x11Mode")).setValue(mode);
    }

    /**
     * Uses bound settings forms to save desktop-only and mixed profiles, then cancels an edit.
     *
     * @throws Exception if the profile settings cannot be saved or read back
     */
    @Test
    @Timeout(25)
    void editsDesktopAndX11SettingsThroughTheProfileEditor() throws Exception {
        ConfigurationRepository repo = start(false);
        Fx.call(() -> {
            button(stage, "Edit").fire();
            var window = editor();
            showSettings(window, "X11");
            field(window, "x11Display").setText(":42");
            field(window, "xauthPath").setText("/opt/X11/bin/xauth");
            ((CheckBox) window.getScene().lookup("#trustedX11")).setSelected(true);
            chooseX11Mode(window, X11Mode.AUTOMATIC);
            ((CheckBox) window.getScene().lookup("#allowPrivateX11")).setSelected(true);
            ((CheckBox) window.getScene().lookup("#rootlessX11")).setSelected(true);
            showSettings(window, "Desktop endpoints");
            changeEndpoint(window, "Add VNC", "Add VNC endpoint", dialog -> {
                assertEquals("5900", field(dialog, "desktopPort").getText());
                assertTrue(((CheckBox) dialog.getScene().lookup("#desktopViaSsh")).isSelected());
                field(dialog, "desktopName").setText("Lab");
                field(dialog, "desktopHost").setText("localhost");
            }, ButtonType.OK);
            button(window, "Save").fire();
            return null;
        });
        waitUntil(AppLifecycleTest::profileEditorClosed);
        Profile mixed = repo.load().getProfiles().getFirst();
        assertEquals(mixed.sshTarget().getId(), mixed.getDesktopEndpoints().getFirst().sshTargetId());
        assertEquals(":42", mixed.sshTarget().getX11Display());
        assertEquals("/opt/X11/bin/xauth", mixed.sshTarget().getXauthPath());
        assertTrue(mixed.sshTarget().isTrustedX11());
        assertEquals(X11Mode.AUTOMATIC, mixed.sshTarget().getX11Mode());
        assertTrue(mixed.sshTarget().isAllowPrivateX11());
        assertTrue(mixed.sshTarget().isRootlessX11());
        Fx.call(() -> {
            button(stage, "Edit").fire();
            var window = editor();
            showSettings(window, "X11");
            assertEquals(X11Mode.AUTOMATIC, ((ComboBox<?>) window.getScene().lookup("#x11Mode")).getValue());
            assertTrue(((CheckBox) window.getScene().lookup("#rootlessX11")).isSelected());
            ((CheckBox) window.getScene().lookup("#rootlessX11")).setSelected(false);
            chooseX11Mode(window, X11Mode.PRIVATE);
            button(window, "Cancel").fire();
            return null;
        });
        waitUntil(AppLifecycleTest::profileEditorClosed);
        assertEquals(X11Mode.AUTOMATIC, repo.load().getProfiles().getFirst().sshTarget().getX11Mode());
        assertTrue(repo.load().getProfiles().getFirst().sshTarget().isRootlessX11());
        Fx.call(() -> {
            button(stage, "New profile").fire();
            var window = editor();
            field(window, "profileName").setText("Remote desktop");
            ((CheckBox) window.getScene().getRoot().lookupAll(".check-box").stream()
                    .filter(n -> n instanceof CheckBox c && c.getText().equals("Enable SSH target"))
                    .findFirst().orElseThrow()).setSelected(false);
            changeEndpoint(window, "Add RDP", "Add RDP endpoint", dialog -> {
                assertEquals("3389", field(dialog, "desktopPort").getText());
                field(dialog, "desktopName").setText("Windows");
                field(dialog, "desktopHost").setText("10.0.0.5");
                field(dialog, "windowsHost").setText("win.example.test");
                field(dialog, "desktopUsername").setText("alice");
                field(dialog, "desktopDomain").setText("WIN");
                field(dialog, "desktopPort").setText("99999");
                ((Button) ((DialogPane) dialog.getScene().getRoot()).lookupButton(ButtonType.OK)).fire();
                assertTrue(dialog.isShowing());
                assertEquals("Port must be 1–65535",
                        ((Label) dialog.getScene().lookup("#desktopValidation")).getText());
                field(dialog, "desktopPort").setText("3390");
            }, ButtonType.OK);
            button(window, "Save").fire();
            return null;
        });
        waitUntil(AppLifecycleTest::profileEditorClosed);
        Profile desktop = repo.load().getProfiles().getLast();
        assertNull(desktop.sshTarget());
        var saved = desktop.getDesktopEndpoints().getFirst();
        assertEquals(3390, saved.port());
        assertEquals("win.example.test", saved.windowsHost());
        assertEquals("alice", saved.username());
        waitUntil(() -> Fx.call(() -> !connectionAction(stage).isVisible()));

        Fx.call(() -> {
            button(stage, "Edit").fire();
            var window = editor();
            var list = (ListView<?>) window.getScene().lookup("#desktopEndpointList");
            list.getSelectionModel().selectFirst();
            changeEndpoint(window, "Edit endpoint", "Edit RDP endpoint", dialog -> {
                assertEquals("win.example.test", field(dialog, "windowsHost").getText());
                field(dialog, "windowsHost").setText("discarded.example.test");
            }, ButtonType.CANCEL);
            button(window, "Cancel").fire();
            return null;
        });
        assertEquals(saved, repo.load().getProfiles().getLast().getDesktopEndpoints().getFirst());
    }

    /**
     * Checks whether the editor finished applying the saved configuration.
     * @return whether the profile editor has closed after saving
     */
    private static boolean profileEditorClosed() {
        return Fx.call(() -> Window.getWindows().stream().noneMatch(
                w -> w instanceof Stage s && "Edit profile".equals(s.getTitle())));
    }

    /**
     * Selects a named settings tab so its controls are visible.
     *
     * @param window profile editor
     * @param title name of the tab to select
     */
    private static void showSettings(Stage window, String title) {
        var tabs = (TabPane) window.getScene().lookup("#settingsTabs");
        tabs.getSelectionModel().select(tabs.getTabs().stream()
                .filter(tab -> tab.getText().equals(title)).findFirst().orElseThrow());
        window.getScene().getRoot().applyCss();
        window.getScene().getRoot().layout();
    }

    /**
     * Drives a modal endpoint dialog through the actual bound fields.
     *
     * @param editor profile editor containing the action
     * @param action visible button that opens the endpoint dialog
     * @param title title of the expected dialog
     * @param input function that fills or inspects fields
     * @param finish dialog button used to close it
     */
    private static void changeEndpoint(Stage editor, String action, String title, Consumer<Stage> input,
                                       ButtonType finish) {
        var complete = new CompletableFuture<Void>();
        Platform.runLater(() -> {
            Stage dialog = null;
            try {
                dialog = Window.getWindows().stream()
                        .filter(w -> w instanceof Stage s && title.equals(s.getTitle()))
                        .map(Stage.class::cast).findFirst().orElseThrow();
                input.accept(dialog);
                var pane = (DialogPane) dialog.getScene().getRoot();
                ((Button) pane.lookupButton(finish)).fire();
                complete.complete(null);
            } catch (Throwable failure) {
                if (dialog != null) dialog.hide();
                complete.completeExceptionally(failure);
            }
        });
        button(editor, action).fire();
        assertTrue(complete.isDone(), "Endpoint dialog must load");
        complete.join();
    }

    /**
     * Saves and selects two KVM devices in the production editor without an SSH target.
     *
     * @throws Exception if the editor or repository cannot complete the fixture
     */
    @Test
    void kvmOnlyProfileEditsAndSelectsEachDevice() throws Exception {
        ConfigurationRepository repo = start(false, (target, credentials) -> fail("KVM must not open SSH"));
        Fx.call(() -> {
            button(stage, "New profile").fire();
            var window = editor();
            field(window, "profileName").setText("KVM lab");
            ((CheckBox) window.getScene().getRoot().lookupAll(".check-box").stream()
                    .filter(n -> n instanceof CheckBox c && c.getText().equals("Enable SSH target"))
                    .findFirst().orElseThrow()).setSelected(false);
            showSettings(window, "KVM endpoints");
            changeEndpoint(window, "Add KVM endpoint", "Add KVM endpoint", dialog -> {
                field(dialog, "kvmName").setText("JetKVM 1");
                field(dialog, "kvmUrl").setText("ssh://jetkvm1");
                ((Button) ((DialogPane) dialog.getScene().getRoot()).lookupButton(ButtonType.OK)).fire();
                assertTrue(dialog.isShowing());
                assertTrue(((Label) dialog.getScene().lookup("#kvmUrlValidation")).getText().contains("HTTP"));
                field(dialog, "kvmUrl").setText("http://jetkvm1/");
            }, ButtonType.OK);
            changeEndpoint(window, "Add KVM endpoint", "Add KVM endpoint", dialog -> {
                field(dialog, "kvmName").setText("JetKVM 2");
                field(dialog, "kvmUrl").setText("http://jetkvm2/");
            }, ButtonType.OK);
            button(window, "Save").fire();
            return null;
        });
        waitUntil(AppLifecycleTest::profileEditorClosed);
        var saved = repo.load().getProfiles().getLast();
        assertNull(saved.sshTarget());
        assertEquals(List.of("http://jetkvm1/", "http://jetkvm2/"),
                saved.getKvmEndpoints().stream().map(KvmEndpoint::url).toList());
        Fx.call(() -> {
            for (var endpoint : saved.getKvmEndpoints()) {
                var open = openDevice(stage, endpoint.id());
                assertFalse(open.isDisabled());
                assertEquals("Open " + endpoint.name(), open.getAccessibleText());
            }
            assertFalse(connectionAction(stage).isVisible());
            return null;
        });
    }

    /**
     * Looks up a bound text field in a settings window.
     *
     * @param window settings window to search
     * @param id field declared in FXML
     * @return text field
     */
    private static TextField field(Stage window, String id) {
        return (TextField) window.getScene().lookup("#" + id);
    }

    /**
     * Tray-only startup exposes a usable window when no tray backend is available.
     *
     * @throws Exception if the fixture cannot be initialized or the desktop operation fails
     */
    @Test
    void trayOnlyKeepsAccessibleWindowWhenBackendIsUnavailable() throws Exception {
        start(true);
        assertTrue(Fx.call(stage::isShowing));
    }

    /**
     * Captures a named image of the specified window when evidence is enabled.
     *
     * @param stage application window to capture
     * @param name basename for the optional screenshot
     */
    private static void snapshot(Stage stage, String name) {
        try {
            WritableImage image = stage.getScene().snapshot(null);
            int width = (int) image.getWidth(), height = (int) image.getHeight();
            java.awt.image.BufferedImage out =
                    new java.awt.image.BufferedImage(
                            width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
            PixelReader pixels = image.getPixelReader();
            for (int y = 0; y < height; y++)
                for (int x = 0; x < width; x++) out.setRGB(x, y, pixels.getArgb(x, y));
            Path file = Path.of("target/qa/" + name + ".png");
            Files.createDirectories(file.getParent());
            javax.imageio.ImageIO.write(out, "png", file.toFile());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Uses the platform clipboard on a reserved desktop, then rejects the next write at its peer.
     * @throws Exception if menu navigation or clipboard verification fails
     */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "ssh.disposableDisplay", matches = "true")
    @Tag("WORKSPACE-04")
    void aboutClipboardResult() throws Exception {
        start(false);
        Fx.call(() -> {
            stage.toFront();
            stage.requestFocus();
            return null;
        });
        waitUntil(() -> Fx.call(stage::isFocused));
        if (System.getProperty("os.name").startsWith("Mac")) {
            assertTrue(Fx.call(() -> ((MenuBar) stage.getScene().lookup("#mainMenu")).isUseSystemMenuBar()));
            var process = new ProcessBuilder("osascript", "-e", """
                    tell application "System Events"
                        set target to first application process whose unix id is %d
                        tell target
                            if not frontmost then error "SSH Auto Connect is not active"
                            tell menu bar 1
                                click menu bar item "Help"
                                click menu item "About SSH Auto Connect" of menu 1 of menu bar item "Help"
                            end tell
                        end tell
                    end tell
                    """.formatted(ProcessHandle.current().pid())).inheritIO().start();
            try {
                assertTrue(process.waitFor(12, TimeUnit.SECONDS), "Native Help timed out");
                assertEquals(0, process.exitValue(), "Native Help failed");
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        } else {
            var point = Fx.call(() -> {
                stage.toFront();
                var menu = stage.getScene().lookup("#mainMenu").lookupAll(".menu-button").stream()
                        .filter(n -> n instanceof MenuButton b && "Help".equals(b.getText())).findFirst().orElseThrow();
                return menu.localToScreen(menu.getBoundsInLocal());
            });
            var robot = new java.awt.Robot();
            robot.mouseMove((int) point.getCenterX(), (int) point.getCenterY());
            robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            waitUntil(() -> Fx.call(() -> menuItem(stage, "About SSH Auto Connect").getParentMenu().isShowing()));
            robot.keyPress(java.awt.event.KeyEvent.VK_DOWN);
            robot.keyRelease(java.awt.event.KeyEvent.VK_DOWN);
            robot.keyPress(java.awt.event.KeyEvent.VK_ENTER);
            robot.keyRelease(java.awt.event.KeyEvent.VK_ENTER);
        }
        waitUntil(() -> Fx.call(() -> Window.getWindows().stream().anyMatch(AboutWindow.class::isInstance)));
        var peer = javafx.scene.input.Clipboard.class.getDeclaredField("peer");
        peer.setAccessible(true);
        Fx.call(() -> {
            var window = Window.getWindows().stream().filter(AboutWindow.class::isInstance).findFirst().orElseThrow();
            var tabs = (TabPane) window.getScene().lookup(".tab-pane");
            var tab = tabs.getTabs().stream().filter(t -> "System".equals(t.getText())).findFirst().orElseThrow();
            tabs.getSelectionModel().select(tab);
            var contents = (javafx.scene.layout.VBox) tab.getContent();
            var copy = (Button) contents.getChildren().get(1);
            var status = (Label) contents.getChildren().get(2);
            assertEquals("Copy system information", copy.getText());
            String expected = String.join("\n",
                    "SSH Auto Connect " + ResourceBundle.getBundle("de.kneitzel.Build").getString("version"),
                    "Java " + System.getProperty("java.version"), "JavaFX " + System.getProperty("javafx.version"),
                    System.getProperty("os.name") + " " + System.getProperty("os.version")
                            + " (" + System.getProperty("os.arch") + ")");
            var clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
            copy.fire();
            assertEquals("System information copied.", status.getText());
            assertEquals(expected, clipboard.getString());
            var sentinel = new javafx.scene.input.ClipboardContent();
            sentinel.putString("isolated marker");
            assertTrue(clipboard.setContent(sentinel));
            var rejected = new java.util.concurrent.atomic.AtomicInteger();
            try {
                Object original = peer.get(clipboard);
                var stub = java.lang.reflect.Proxy.newProxyInstance(peer.getType().getClassLoader(),
                        new Class<?>[]{peer.getType()}, (proxy, method, args) -> {
                            if ("putContent".equals(method.getName())) {
                                rejected.incrementAndGet();
                                return false;
                            }
                            return method.invoke(original, args);
                        });
                try {
                    peer.set(clipboard, stub);
                    copy.fire();
                } finally {
                    peer.set(clipboard, original);
                }
            } catch (IllegalAccessException error) {
                throw new AssertionError(error);
            }
            assertEquals(1, rejected.get());
            assertEquals("Clipboard unavailable.", status.getText());
            assertEquals("isolated marker", clipboard.getString());
            window.hide();
            return null;
        });
    }
}
