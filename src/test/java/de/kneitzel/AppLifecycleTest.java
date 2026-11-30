package de.kneitzel;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.config.*;
import de.kneitzel.model.*;
import de.kneitzel.security.*;
import de.kneitzel.ui.*;
import de.neitzel.fx.tray.TraySupport;

import javafx.scene.control.*;
import javafx.scene.image.*;
import javafx.stage.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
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

    /** Stops the application and releases its windows after each scenario. */
    @AfterEach
    void stop() {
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
        ConfigurationRepository repo = new ConfigurationRepository(temp.resolve("config.json"));
        AppConfig config = RepositoryTest.config();
        config.setStartInTray(trayOnly);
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
                                    (t, c) -> new CoordinatorTest.Fake(),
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
     * Locates the open profile editor window.
     *
     * @return open profile editor window
     */
    private static Stage editor() {
        return Window.getWindows().stream()
                .filter(w -> w instanceof Stage s && "Edit SSH profile".equals(s.getTitle()))
                .map(w -> (Stage) w)
                .findFirst()
                .orElseThrow();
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
                                                                        && "Edit SSH profile"
                                                                                .equals(
                                                                                        s
                                                                                                .getTitle()))));
        assertEquals(
                "saved-host",
                repo.load().getProfiles().getFirst().getTargets().getFirst().getHostname());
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
}
