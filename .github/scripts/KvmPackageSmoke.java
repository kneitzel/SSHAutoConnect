import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import de.kneitzel.ui.KvmSessionView;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

/** Launches two consoles from the packaged app classes and runs a loopback WebRTC fixture. */
public final class KvmPackageSmoke extends Application {
    /** Reports fixture results to the CI process after JavaFX exits. */
    private static volatile boolean passed;
    /** Sessions with confirmed decoded video. Accessed on the JavaFX thread. */
    private final Set<String> verified = new HashSet<>();
    /** Browser cleanup operations recorded when views close. */
    private final List<CompletableFuture<Void>> cleanup = new ArrayList<>();
    /** Temporary HTTP server serving only synthetic test content. */
    private HttpServer server;
    /** Two isolated browser instances sharing the application's Chromium process. */
    private List<KvmSessionView> views = List.of();
    /** Whether all the browser shutdown operations have been requested. */
    private boolean closing;

    /** Creates the test application through the JavaFX launcher. */
    public KvmPackageSmoke() {}

    /**
     * Runs the browser checks as a separate process with the packaged application on its classpath.
     * @param args path to the synthetic test page and an optional IPv4 address for both local peers
     */
    public static void main(String[] args) {
        KvmSessionView.prepareBrowserRuntime();
        launch(args);
        if (!passed) System.exit(1);
    }

    /** {@inheritDoc} */
    @Override
    public void start(Stage stage) throws IOException {
        var arguments = getParameters().getRaw();
        byte[] page = Files.readAllBytes(Path.of(arguments.getFirst()));
        String query = "";
        if (arguments.size() > 1) {
            var address = InetAddress.ofLiteral(arguments.get(1));
            if (!(address instanceof Inet4Address)) throw new IllegalArgumentException("Expected a local IPv4 address");
            query = "?localAddress=" + address.getHostAddress();
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> serve(exchange, page));
        server.start();
        String origin = "http://127.0.0.1:" + server.getAddress().getPort();
        views = List.of(new KvmSessionView(URI.create(origin + "/first" + query), () -> {}, cleanup::add),
                new KvmSessionView(URI.create(origin + "/second" + query), () -> {}, cleanup::add));
        var root = new HBox();
        for (KvmSessionView view : views) {
            HBox.setHgrow(view, Priority.ALWAYS);
            root.getChildren().add(view);
        }
        stage.setScene(new Scene(root, 850, 360));
        stage.setTitle("Packaged KVM WebRTC test");
        stage.show();
        var timeout = new PauseTransition(Duration.seconds(45));
        timeout.setOnFinished(event -> finish(false));
        timeout.play();
    }

    /**
     * Serves the synthetic browser peer or records its decoded-frame result.
     * @param exchange loopback browser request
     * @param page test fixture content
     * @throws IOException if the browser disconnects during the response
     */
    private void serve(HttpExchange exchange, byte[] page) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/first") || path.equals("/second")) {
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                exchange.sendResponseHeaders(200, page.length);
                exchange.getResponseBody().write(page);
            } else if (path.equals("/first/verified") || path.equals("/second/verified")) {
                exchange.sendResponseHeaders(204, -1);
                System.out.println("Decoded WebRTC frames in " + path + " (" + exchange.getRequestURI().getRawQuery() + ")");
                Platform.runLater(() -> {
                    if (path.startsWith("/first/")) views.getFirst().close();
                    if (verified.add(path) && verified.size() == views.size()) finish(true);
                });
            } else if (path.endsWith("/failed")) {
                var message = new String(exchange.getRequestBody().readNBytes(500), StandardCharsets.UTF_8);
                System.err.println("Browser fixture failed: " + message);
                exchange.sendResponseHeaders(204, -1);
                Platform.runLater(() -> finish(false));
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        }
    }

    /**
     * Closes both views and waits until Chromium has disposed its helper processes.
     * @param success whether decoded frames were observed in both tabs
     */
    private void finish(boolean success) {
        if (closing) return;
        closing = true;
        var helpers = ProcessHandle.current().descendants().toList();
        views.forEach(KvmSessionView::close);
        var closedTabs = CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new));
        var browserRuntime = closedTabs.handle((unused, failure) -> null)
                .thenComposeAsync(unused -> KvmSessionView.shutdownBrowserRuntime(), Platform::runLater);
        var closedHelpers = browserRuntime.thenRunAsync(() -> awaitHelpers(helpers));
        CompletableFuture.allOf(closedTabs, closedHelpers).whenComplete((unused, failure) ->
                Platform.runLater(() -> {
                    if (failure != null) failure.printStackTrace(System.err);
                    if (!success) System.err.println("No frame confirmation from both consoles. Observed: " + verified);
                    passed = success && failure == null;
                    Platform.exit();
                }));
    }

    /**
     * Confirms that helper processes stopped, including on runners that retain exited PID entries.
     * @param helpers child processes captured before the browser views were closed
     */
    private static void awaitHelpers(List<ProcessHandle> helpers) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        try {
            while (true) {
                var active = helpers.stream().filter(KvmPackageSmoke::running).toList();
                if (active.isEmpty()) return;
                if (System.nanoTime() >= deadline) {
                    throw new IllegalStateException("Still running after browser shutdown: "
                            + active.stream().map(ProcessHandle::pid).toList());
                }
                Thread.sleep(100);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CompletionException(interrupted);
        }
    }

    /**
     * Distinguishes live processes from exited Linux children awaiting collection.
     * @param process a tracked child process
     * @return whether the child is still executing
     */
    private static boolean running(ProcessHandle process) {
        if (!process.isAlive()) return false;
        if (!System.getProperty("os.name").startsWith("Linux")) return true;
        try {
            String stat = Files.readString(Path.of("/proc", Long.toString(process.pid()), "stat"));
            int state = stat.lastIndexOf(')') + 2;
            return stat.charAt(state) != 'Z' && stat.charAt(state) != 'X';
        } catch (IOException gone) {
            return process.isAlive();
        }
    }

    /** {@inheritDoc} */
    @Override
    public void stop() {
        if (server != null) server.stop(0);
    }
}
