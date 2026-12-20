package de.kneitzel;

import com.sun.net.httpserver.HttpServer;
import com.techsenger.ceffx.core.CefApp;
import com.techsenger.ceffx.core.browser.CefBrowser;
import com.techsenger.ceffx.core.callback.CefNative;
import de.kneitzel.config.ConfigurationRepository;
import de.kneitzel.model.*;
import de.kneitzel.ui.*;
import de.neitzel.fx.docking.*;
import javafx.application.Application;
import javafx.scene.control.*;
import javafx.stage.Stage;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;

/** Test launcher for a private copy of the packaged macOS application. */
public final class PackagedKvmCheck {
    /** No instances. */
    private PackagedKvmCheck() {}

    /**
     * Starts the packaged application with two same-origin, loopback-only devices.
     * @param args no arguments required
     * @throws Exception on test startup failure
     */
    public static void main(String[] args) throws Exception {
        Path home = Path.of(System.getProperty("user.home"));
        var config = ConfigurationRepository.defaultPath();
        if (!Files.isRegularFile(home.resolve(".kvm-fixture")) || !config.startsWith(home) || Files.exists(config))
            throw new IllegalStateException("Requires an empty fixture home");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Probe.origin = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", request -> {
            try (request) {
                String path = request.getRequestURI().getPath();
                if (path.matches("/login/[AB]")) {
                    request.getResponseHeaders().set("Set-Cookie", "marker=" + path.charAt(7) + "; Path=/; HttpOnly");
                    request.getResponseHeaders().set("Location", "/" + path.charAt(7));
                    request.sendResponseHeaders(303, -1);
                    return;
                }
                if (!path.matches("/[AB]")) {
                    request.sendResponseHeaders(404, -1);
                    return;
                }
                String cookie = request.getRequestHeaders().getFirst("Cookie");
                String marker = "marker=A".equals(cookie) ? "A" : "marker=B".equals(cookie) ? "B" : "out";
                var page = ("<!doctype html><title>Fixture</title><p>" + marker + "</p>").getBytes(StandardCharsets.UTF_8);
                request.getResponseHeaders().set("Content-Type", "text/html");
                request.getResponseHeaders().set("Cache-Control", "no-store");
                request.sendResponseHeaders(200, page.length);
                request.getResponseBody().write(page);
                Probe.results.add(path.substring(1) + "=" + marker);
            }
        });
        var data = new AppConfig();
        var profile = new Profile();
        for (String id : new String[]{"A", "B"})
            profile.getKvmEndpoints().add(new KvmEndpoint(id, id, Probe.origin + "/" + id));
        data.getProfiles().add(profile);
        new ConfigurationRepository(config).save(data);
        server.start();
        try {
            Application.launch(Probe.class);
            if (!Probe.passed) throw new AssertionError("Session check incomplete");
            System.out.println("KVM PASS " + System.getProperty("jpackage.app-version"));
        } finally {
            server.stop(0);
        }
    }

    /** Drives the ordinary Open, dock close and Quit actions. */
    public static final class Probe extends SSHAutoConnect {
        /** Fixture origin with a random local port. */
        private static String origin;
        /** Receipts contain only endpoint and synthetic marker. */
        private static final BlockingQueue<String> results = new LinkedBlockingQueue<>();
        /** Set only after all three native close observations. */
        private static volatile boolean passed;

        /** Creates the isolated application. */
        public Probe() {}

        /** {@inheritDoc} */
        @Override public void start(Stage primary) {
            super.start(primary);
            Thread.startVirtualThread(() -> {
                try {
                    var field = SSHAutoConnect.class.getDeclaredField("docking");
                    field.setAccessible(true);
                    var manager = (DockingManager) field.get(this);
                    var first = open(primary, manager, "A");
                    var second = open(primary, manager, "B");
                    login(first, "A");
                    reload(second, "B=out");
                    login(second, "B");
                    reload(first, "A=A");
                    reload(second, "B=B");
                    close(manager, "A", first);
                    var fresh = open(primary, manager, "A");
                    reload(second, "B=B");
                    close(manager, "A", fresh);
                    close(manager, "B", second);
                    passed = true;
                } catch (Throwable error) {
                    error.printStackTrace();
                } finally {
                    Fx.call(() -> {
                        var menu = (MenuBar) primary.getScene().lookup("#mainMenu");
                        menu.getMenus().stream().flatMap(m -> m.getItems().stream())
                                .filter(i -> "Quit".equals(i.getText())).findFirst().orElseThrow().fire();
                        return null;
                    });
                }
            });
        }

        /**
         * Opens a configured endpoint and captures its private browser.
         * @param stage main window
         * @param manager application workspace
         * @param id device identifier
         * @return live browser
         * @throws Exception when creation or observation fails
         */
        private static CefBrowser open(Stage stage, DockingManager manager, String id) throws Exception {
            for (int i = 0; i < 100; i++) {
                if (Fx.call(() -> {
                    var button = (Button) stage.getScene().lookup("#open-device-" + id);
                    if (button == null || button.isDisabled()) return false;
                    button.fire();
                    return true;
                })) break;
                Thread.sleep(100);
            }
            expect(id + "=out");
            var view = Fx.call(() -> manager.findDockable(new DockableId("kvm-" + id)).orElseThrow().getContent());
            var field = KvmSessionView.class.getDeclaredField("nativeBrowser");
            field.setAccessible(true);
            return (CefBrowser) field.get(view);
        }

        /**
         * Checks the next server response in order.
         * @param label expected endpoint and marker
         * @throws Exception on timeout or interruption
         */
        private static void expect(String label) throws Exception {
            var observed = results.poll(15, TimeUnit.SECONDS);
            if (!label.equals(observed)) throw new AssertionError(label + " received " + observed);
            System.out.println(label);
            Thread.sleep(400);
        }

        /**
         * Sets the test session cookie and follows the redirect.
         * @param browser selected console
         * @param id marker to assign
         * @throws Exception when the marker is absent
         */
        private static void login(CefBrowser browser, String id) throws Exception {
            CefApp.runLater(() -> browser.loadURL(origin + "/login/" + id));
            expect(id + "=" + id);
        }

        /**
         * Requests the same page again.
         * @param browser selected console
         * @param label expected marker
         * @throws Exception when the marker differs
         */
        private static void reload(CefBrowser browser, String label) throws Exception {
            CefApp.runLater(browser::reloadIgnoreCache);
            expect(label);
        }

        /**
         * Waits for the native close callback and observes release of the original request context.
         * @param manager workspace
         * @param id tab identifier
         * @param browser original browser
         * @throws Exception on missing callback or retained native handle
         */
        private static void close(DockingManager manager, String id, CefBrowser browser) throws Exception {
            var key = new DockableId("kvm-" + id);
            var view = Fx.call(() -> manager.findDockable(key).orElseThrow().getContent());
            var field = KvmSessionView.class.getDeclaredField("stopped");
            field.setAccessible(true);
            var stopped = (CompletableFuture<?>) field.get(view);
            var context = (CefNative) browser.getRequestContext();
            if (context.getNativeRef("CefRequestContext") == 0) throw new AssertionError("Missing context");
            Fx.call(() -> manager.requestTabClose(key)).toCompletableFuture().get(8, TimeUnit.SECONDS);
            stopped.get(10, TimeUnit.SECONDS);
            if (context.getNativeRef("CefRequestContext") != 0) throw new AssertionError("Context retained");
            System.out.println(id + " closed and released");
        }
    }
}
