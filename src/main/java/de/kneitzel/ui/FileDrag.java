package de.kneitzel.ui;

import de.kneitzel.runtime.*;
import javafx.event.EventHandler;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.stage.*;

import java.nio.file.FileStore;
import java.util.*;

import static de.kneitzel.runtime.FileOperations.Action;

/** Internal screen-coordinate drag with live modifier and destination feedback. */
final class FileDrag {
    /** Platform shortcut family. */
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    /** Tab where the drag began. */
    private final FilesView owner;
    /** Shared application file actions. */
    private final FileActions actions;
    /** Floating, mouse-transparent action label. */
    private final Popup hint = new Popup();
    /** Current drag effect. */
    private final Label caption = new Label();
    /** Event filters remain attached to the original scene through tab changes. */
    private final EventHandler<MouseEvent> mouse = this::mouse;
    /** Modifier changes update the preview even while stationary. */
    private final EventHandler<KeyEvent> keys = this::keys;
    /** Captured selection until release. */
    private List<FileLocation> files;
    /** Scene owning mouse capture. */
    private Scene scene;
    /** Last pointer x. */
    private double x;
    /** Last pointer y. */
    private double y;
    /** Last proposed target. */
    private Drop drop;
    /** Operation advertised to the user. */
    private Action action;
    /** Preloaded source volume. */
    private FileStore volume;

    /**
     * Current receiver and destination folder.
     * @param view receiving browser
     * @param folder absolute destination
     */
    record Drop(FilesView view, FileLocation folder) {}

    /**
     * Attaches one controller per browser.
     * @param owner source browser
     * @param actions shared file actions
     */
    FileDrag(FilesView owner, FileActions actions) {
        this.owner = owner;
        this.actions = actions;
        caption.setStyle("-fx-background-color: #19486e; -fx-text-fill: white; -fx-padding: 7 11;"
                + "-fx-background-radius: 6; -fx-font-weight: bold;");
        caption.setMaxWidth(430);
        hint.getContent().add(caption);
        hint.setHideOnEscape(false);
    }

    /**
     * Captures the selection and installs cross-window tracking.
     * @param event initial drag
     */
    void start(MouseEvent event) {
        var selection = owner.selection();
        if (selection.isEmpty() || !event.isPrimaryButtonDown()) return;
        stop();
        files = selection;
        volume = owner.volume(files.getFirst().parent());
        scene = owner.getScene();
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, mouse);
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, mouse);
        scene.addEventFilter(KeyEvent.ANY, keys);
        mouse(event);
    }

    /**
     * Applies platform overrides before the same-location default.
     * @param same same connection or volume
     * @param mac macOS shortcut family
     * @param alt Option key
     * @param meta Command key
     * @param control Control key
     * @param shift Shift key
     * @return advertised operation
     */
    static Action effect(boolean same, boolean mac, boolean alt, boolean meta, boolean control, boolean shift) {
        if (mac ? alt : control) return Action.COPY;
        if (mac ? meta : shift) return Action.MOVE;
        return same ? Action.MOVE : Action.COPY;
    }

    /**
     * Updates the hint or cancels an active drag.
     * @param event keyboard change
     */
    private void keys(KeyEvent event) {
        if (event.getCode() == KeyCode.ESCAPE) stop();
        else preview(event.isAltDown(), event.isMetaDown(), event.isControlDown(), event.isShiftDown());
        event.consume();
    }

    /**
     * Commits exactly the proposal for the release location.
     * @param event drag or release
     */
    private void mouse(MouseEvent event) {
        x = event.getScreenX();
        y = event.getScreenY();
        preview(event.isAltDown(), event.isMetaDown(), event.isControlDown(), event.isShiftDown());
        if (event.getEventType() == MouseEvent.MOUSE_RELEASED) {
            var target = drop;
            var selected = files;
            stop();
            if (target != null) actions.submit(owner, action, selected, target.folder());
        }
        event.consume();
    }

    /**
     * Resolves the topmost visible receiver and updates the operation badge.
     * @param alt Option key
     * @param meta Command key
     * @param control Control key
     * @param shift Shift key
     */
    private void preview(boolean alt, boolean meta, boolean control, boolean shift) {
        drop = find();
        if (drop == null) {
            hint.hide();
            return;
        }
        var target = drop.folder();
        var source = files.getFirst();
        boolean same = source.target() != null ? source.target() == target.target()
                : target.target() == null && volume != null && volume.equals(drop.view().volume(target));
        action = effect(same, MAC, alt, meta, control, shift);
        caption.setText((action == Action.MOVE ? "Move" : "Copy") + " " + files.size() + " → " + drop.view().locationLabel() + " · " + target.path());
        if (!hint.isShowing()) hint.show(scene.getWindow(), x + 16, y + 18);
        hint.setX(x + 16);
        hint.setY(y + 18);
    }

    /**
     * Searches visible client areas, including a peer tab header.
     * @return receiving directory or null outside valid targets
     */
    private Drop find() {
        var windows = new ArrayList<>(Window.getWindows());
        Collections.reverse(windows);
        Map<Window, Long> activation = new HashMap<>();
        for (var view : actions.views())
            if (view.getScene() != null) activation.merge(view.getScene().getWindow(), view.getActivated(), Math::max);
        windows.sort(Comparator.comparing(Window::isFocused)
                .thenComparingLong(window -> activation.getOrDefault(window, Long.MIN_VALUE)).reversed());
        for (Window window : windows) {
            if (!(window instanceof Stage stage) || stage.isIconified() || !contains(stage.getScene().getRoot(), x, y))
                continue;
            for (var view : actions.views()) {
                if (view.getScene() != stage.getScene()) continue;
                var target = view.dropAt(x, y);
                if (target != null) return new Drop(view, target);
            }
            for (var pane : stage.getScene().getRoot().lookupAll(".tab-pane")) {
                if (!(pane instanceof TabPane tabs)) continue;
                for (var tab : tabs.getTabs()) {
                    if (!(tab.getContent() instanceof FilesView view) || tab.getId() == null) continue;
                    Node header = tabs.lookup("#" + tab.getId());
                    if (header != null && contains(header, x, y)) {
                        tabs.getSelectionModel().select(tab);
                        return null;
                    }
                }
            }
            return null;
        }
        return null;
    }

    /**
     * Rejects hidden tabs and nodes outside the given pointer.
     * @param node candidate node
     * @param x screen x
     * @param y screen y
     * @return whether the node covers the pointer
     */
    static boolean contains(Node node, double x, double y) {
        for (Node ancestor = node; ancestor != null; ancestor = ancestor.getParent())
            if (!ancestor.isVisible()) return false;
        var bounds = node.localToScreen(node.getLayoutBounds());
        return bounds != null && bounds.contains(x, y);
    }

    /** Removes transient handlers and the feedback popup on every exit path. */
    void stop() {
        hint.hide();
        if (scene != null) {
            scene.removeEventFilter(MouseEvent.MOUSE_DRAGGED, mouse);
            scene.removeEventFilter(MouseEvent.MOUSE_RELEASED, mouse);
            scene.removeEventFilter(KeyEvent.ANY, keys);
        }
        scene = null;
        files = null;
        drop = null;
    }
}
