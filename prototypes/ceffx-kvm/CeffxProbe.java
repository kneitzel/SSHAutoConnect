import com.techsenger.ceffx.core.CefApp;
import com.techsenger.ceffx.core.CefBrowserSettings;
import com.techsenger.ceffx.core.CefSettings;
import com.techsenger.ceffx.core.browser.CefBrowserFactory;
import com.techsenger.ceffx.core.handler.CefAppHandlerAdapter;
import com.techsenger.ceffx.core.callback.CefCommandLine;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import java.nio.file.Files;
import java.nio.file.Path;

// Throwaway probe. CDP is exposed on local loopback for this test only.
class CeffxProbe {
    public static void main(String[] args) throws Exception {
        var frameworks = Path.of(args[0]).resolve("Frameworks").toAbsolutePath();
        var framework = frameworks.resolve("Chromium Embedded Framework.framework");
        var scratch = Files.createTempDirectory("ceffx-probe-");
        Platform.startup(() -> {
            var view = new StackPane();
            var stage = new Stage();
            stage.setTitle("CEFFX WebRTC probe");
            stage.setScene(new Scene(view, 940, 620));
            stage.show();
            if (!CefApp.startup(new String[]{"--framework-dir-path=" + framework})) {
                throw new IllegalStateException("Could not load CEF");
            }
            CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
                @Override public void onBeforeCommandLineProcessing(String processType, CefCommandLine commandLine) {
                    commandLine.appendSwitchWithValue("framework-dir-path", framework.toString());
                    commandLine.appendSwitchWithValue("main-bundle-path", frameworks.resolve("ceffx Helper.app").toString());
                }
            });
            var settings = new CefSettings();
            settings.windowless_rendering_enabled = true;
            settings.external_message_pump = true;
            settings.remote_debugging_port = Integer.parseInt(args[1]);
            settings.root_cache_path = scratch.toAbsolutePath().toString();
            var app = CefApp.getInstance(settings);
            stage.setOnCloseRequest(event -> CefApp.runLater(app::dispose));
            CefApp.runLater(() -> {
                var client = app.createClient();
                var browser = CefBrowserFactory.create(client, "about:blank", true, false, null, new CefBrowserSettings());
                Platform.runLater(() -> view.getChildren().setAll(browser.getPane()));
            });
        });
    }
}
