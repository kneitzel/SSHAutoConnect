package de.kneitzel.ui;

import de.kneitzel.runtime.FileEntry;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;

import java.util.Locale;

/** Original, scalable folder and document silhouettes with language-specific badges. */
final class FileIcons {
    /** Utility class. */
    private FileIcons() {}

    /**
     * Draws a folder, a home folder or a type-specific document.
     * @param entry displayed file
     * @param home whether to add a house
     * @param large whether this is an icon tile
     * @return independent graphic for a single cell
     */
    static Node create(FileEntry entry, boolean home, boolean large) {
        double scale = large ? 2 : 1;
        var graphic = new StackPane();
        graphic.setMinSize(26 * scale, 26 * scale);
        graphic.setPrefSize(26 * scale, 26 * scale);
        graphic.setMaxSize(26 * scale, 26 * scale);
        if (entry.directory()) {
            graphic.getChildren().add(shape("M1 4 Q1 2 3 2 H10 L13 5 H23 Q25 5 25 7 V20 Q25 22 23 22 H3 Q1 22 1 20 Z",
                    "#2879b7", scale));
            var face = shape("M1 8 H25 V20 Q25 22 23 22 H3 Q1 22 1 20 Z", "#54abe6", scale);
            face.setTranslateY(3 * scale);
            graphic.getChildren().add(face);
            if (home) {
                var house = shape("M6 14 L13 8 L20 14 H18 V20 H14 V16 H12 V20 H8 V14 Z", "white", scale);
                house.setTranslateY(2 * scale);
                graphic.getChildren().add(house);
            }
        } else {
            String name = entry.name().toLowerCase(Locale.ROOT);
            String suffix = name.substring(name.lastIndexOf('.') + 1);
            String badge = switch (suffix) {
                case "java" -> "JAVA";
                case "c", "h" -> "C";
                case "cc", "cpp", "cxx", "hpp" -> "C++";
                case "cs" -> "C#";
                case "md", "markdown" -> "MD";
                case "txt", "log" -> "TXT";
                case "json" -> "{ }";
                case "properties", "ini", "conf" -> "CFG";
                case "pdf" -> "PDF";
                case "doc", "docx", "odt" -> "W";
                case "xls", "xlsx", "csv", "ods" -> "X";
                case "ppt", "pptx" -> "P";
                case "png", "jpg", "jpeg", "gif", "webp", "svg" -> "IMG";
                case "zip", "jar", "7z", "tar", "gz" -> "ZIP";
                case "xml", "html", "fxml" -> "</>";
                case "py", "js", "ts", "sh", "sql", "css" -> suffix.toUpperCase(Locale.ROOT);
                default -> entry.regular() ? "—" : "↗";
            };
            String color = switch (badge) {
                case "PDF", "JAVA", "P" -> "#b84432";
                case "W", "C", "C++", "MD" -> "#2464b1";
                case "C#", "IMG" -> "#7445ae";
                case "X", "{ }", "CFG" -> "#14775d";
                case "ZIP", "JS", "PY" -> "#976003";
                default -> "#56677a";
            };
            graphic.getChildren().add(shape("M3 1 H16 L23 8 V23 Q23 25 21 25 H5 Q3 25 3 23 Z", color, scale));
            var fold = shape("M16 1 V8 H23 Z", "#ffffff99", scale);
            fold.setTranslateX(6 * scale);
            fold.setTranslateY(-8 * scale);
            Label label = new Label(badge);
            label.setFont(Font.font("System", FontWeight.BOLD, (badge.length() > 3 ? 6.5 : 8) * scale));
            label.setTextFill(Color.WHITE);
            label.setTranslateY(3 * scale);
            graphic.getChildren().addAll(fold, label);
        }
        graphic.setMouseTransparent(true);
        return graphic;
    }

    /**
     * Scales a vector around its centre.
     * @param path SVG path data
     * @param color CSS fill colour
     * @param scale requested scale
     * @return filled path
     */
    private static SVGPath shape(String path, String color, double scale) {
        var shape = new SVGPath();
        shape.setContent(path);
        shape.setFill(Color.web(color));
        shape.setScaleX(scale);
        shape.setScaleY(scale);
        return shape;
    }
}
