package de.kneitzel;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ResourceBundle;
import java.util.function.Consumer;

/** Non-modal project information, local notices and a shareable runtime summary. */
final class AboutWindow extends Stage {
    /**
     * Builds the window without accessing profiles, sessions or the network.
     * @param owner main application window
     * @param browse opens the project page on explicit request
     * @throws IOException if a bundled notice cannot be read
     */
    AboutWindow(Stage owner, Consumer<String> browse) throws IOException {
        initOwner(owner);
        setTitle("About SSH Auto Connect");
        getIcons().addAll(owner.getIcons());
        var icon = new ImageView(getIcons().getFirst());
        icon.setPreserveRatio(true);
        icon.setFitWidth(88);
        var title = new Label("SSH Auto Connect");
        title.setStyle("-fx-font-size: 24px; -fx-font-weight: bold;");
        String version = ResourceBundle.getBundle("de.kneitzel.Build").getString("version");
        var project = new Hyperlink("github.com/kneitzel/SSHAutoConnect");
        project.setOnAction(event -> browse.accept("https://github.com/kneitzel/SSHAutoConnect"));
        var overview = new VBox(10, icon, title, new Label("Version " + version),
                new Label("SSH connections, port forwarding and file transfers"),
                new Label("© 2024–2026 Konrad Neitzel"), project);
        overview.setAlignment(Pos.CENTER);

        String report = "SSH Auto Connect " + version
                + "\nJava " + System.getProperty("java.version")
                + "\nJavaFX " + System.getProperty("javafx.version")
                + "\n" + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")";
        var copy = new Button("Copy system information");
        var status = new Label();
        copy.setOnAction(event -> {
            var content = new ClipboardContent();
            content.putString(report);
            boolean copied = Clipboard.getSystemClipboard().setContent(content);
            status.setText(copied ? "System information copied." : "Clipboard unavailable.");
        });
        var system = new VBox(16, new Label(report), copy, status);
        system.setPadding(new Insets(20));
        var tabs = new TabPane(new Tab("About", overview), new Tab("License", notice("LICENSE.md")),
                new Tab("Third-party notices", notice("THIRD-PARTY-LICENSES.md")), new Tab("System", system));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        var close = new Button("Close");
        close.setCancelButton(true);
        close.setOnAction(event -> close());
        BorderPane.setAlignment(close, Pos.CENTER_RIGHT);
        BorderPane.setMargin(close, new Insets(10));
        setMinWidth(480);
        setMinHeight(390);
        setScene(new Scene(new BorderPane(tabs, null, null, close, null), 680, 460));
    }

    /**
     * Loads the original notice from the application JAR for offline reading.
     * @param name bundled Markdown file
     * @return selectable read-only text
     * @throws IOException if the file is absent or unreadable
     */
    private static TextArea notice(String name) throws IOException {
        try (var input = AboutWindow.class.getResourceAsStream(name)) {
            if (input == null) throw new IOException("Missing " + name);
            var text = new TextArea(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            text.setEditable(false);
            text.setWrapText(true);
            return text;
        }
    }
}
