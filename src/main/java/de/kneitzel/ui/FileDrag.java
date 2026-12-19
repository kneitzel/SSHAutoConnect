package de.kneitzel.ui;

import de.kneitzel.runtime.*;
import javafx.event.EventHandler;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.*;
import javafx.scene.paint.Color;

import java.io.File;
import java.nio.file.FileStore;
import java.util.*;
import java.util.function.Supplier;

import static de.kneitzel.runtime.FileOperations.Action;

/** Native file drag source and receiver. Only an OS-delivered drop can change files. */
final class FileDrag {
    /** The private format holds only an opaque identifier. Local drags also expose native files. */
    private static final DataFormat SELECTION = new DataFormat("application/x-sshautoconnect-selection");
    /** Receiving or originating browser. */
    private final FilesView owner;
    /** Shared application file actions. */
    private final FileActions actions;
    /** In-scene operation badge, always transparent to picking. */
    private final Label hint = new Label();
    /** A header can be outside the receiving browser's subtree. */
    private final EventHandler<DragEvent> hover = this::hover;
    /** Destination advertised by the last accepted drag-over. */
    private Offer advertised;

    /**
     * The precise action and destination shown to the user.
     * @param folder accepted location
     * @param mode accepted operation
     */
    private record Offer(FileLocation folder, TransferMode mode) {}

    /**
     * A live internal gesture. No endpoint or credentials are serialized.
     * @param owner source browser
     * @param files original addresses
     * @param volume cached local file store
     * @param modifiers current keyboard state with drag-start fallback
     * @param id token for matching the cross-window dragboard
     */
    record Source(FilesView owner, List<FileLocation> files, FileStore volume, Supplier<DragModifiers> modifiers, String id) {
        /**
         * Advertises native file paths only for local selections.
         * @return transferable data for the system dragboard
         */
        ClipboardContent content() {
            var content = new ClipboardContent();
            content.put(SELECTION, id);
            if (files.getFirst().target() == null)
                content.putFiles(files.stream().map(file -> new File(file.path())).toList());
            return content;
        }

        /**
         * Applies the current overrides to the volume or SSH connection default.
         * @param view current receiver
         * @param folder proposed destination
         * @return selected transfer mode
         */
        TransferMode mode(FilesView view, FileLocation folder) {
            var source = files.getFirst();
            boolean same = source.target() != null ? source.target() == folder.target()
                    : volume != null && volume.equals(view.volume(folder));
            return modifiers.get().effect(same) == Action.MOVE ? TransferMode.MOVE : TransferMode.COPY;
        }
    }

    /**
     * Installs one receiver on the browser and follows it through docking changes.
     * @param owner associated file browser
     * @param browser file surfaces
     */
    FileDrag(FilesView owner, SplitPane browser) {
        this.owner = owner;
        this.actions = owner.getCommands();
        hint.setTextOverrun(OverrunStyle.CENTER_ELLIPSIS);
        hint.setMouseTransparent(true);
        hint.setManaged(false);
        hint.setVisible(false);
        hint.getStyleClass().add("file-drop-hint");
        owner.installHint(hint);
        owner.setOnDragDone(this::done);
        browser.setOnDragOver(this::over);
        browser.setOnDragExited(e -> clear());
        browser.setOnDragDropped(this::drop);
        owner.sceneProperty().addListener((o, old, scene) -> {
            if (old != null) old.removeEventFilter(DragEvent.DRAG_OVER, hover);
            if (scene != null) scene.addEventFilter(DragEvent.DRAG_OVER, hover);
        });
    }

    /**
     * Starts one native gesture from the selected rows or tiles.
     * @param event initial pointer drag
     */
    void start(MouseEvent event) {
        var files = owner.selection();
        if (files.isEmpty() || !event.isPrimaryButtonDown()) return;
        var source = new Source(owner, files, owner.volume(files.getFirst().parent()),
                DragModifiers.initial(event)::current, UUID.randomUUID().toString());
        var board = owner.startDragAndDrop(TransferMode.COPY_OR_MOVE);
        String suffix = files.getFirst().target() == null ? "" : " · SSHAutoConnect";
        board.setDragView(image(owner.selectedEntry(), files.size(), suffix), -12, -14);
        if (board.setContent(source.content())) actions.drag = source;
        event.consume();
    }

    /**
     * Creates a compact drag image. The system cursor indicates the receiving app's action.
     * @param entry representative item
     * @param count selection count
     * @param suffix optional scope or snapshot hint
     * @return transparent drag image
     */
    static Image image(FileEntry entry, int count, String suffix) {
        String title = count == 1 ? entry.name() : count + " items";
        var label = new Label(title.replaceAll("\\p{Cntrl}", " ") + suffix, FileIcons.create(entry, false, false));
        label.setMaxWidth(320);
        label.setStyle("-fx-background-color: #edf4fa; -fx-text-fill: #16344b; -fx-padding: 4 9;"
                + "-fx-background-radius: 6; -fx-font-weight: bold; -fx-graphic-text-gap: 7;");
        var root = new Group(label);
        new Scene(root, Color.TRANSPARENT);
        root.applyCss();
        root.layout();
        var params = new SnapshotParameters();
        params.setFill(Color.TRANSPARENT);
        return root.snapshot(params, null);
    }

    /**
     * Selects just the tab whose header the operating system actually picked.
     * @param event native drag over the scene
     */
    private void hover(DragEvent event) {
        if (!(event.getTarget() instanceof Node node)) return;
        String id = null;
        for (; node != null; node = node.getParent()) {
            if (node.getStyleClass().contains("tab")) id = node.getId();
            if (node instanceof TabPane tabs) {
                if (id != null && (actions.drag != null || event.getDragboard().hasFiles()))
                    for (var tab : tabs.getTabs())
                        if (tab.getContent() == owner && id.equals(tab.getId())) tabs.getSelectionModel().select(tab);
                return;
            }
        }
    }

    /**
     * Prevents expired private selections from being reinterpreted as imports.
     * @param board operating-system dragboard
     * @return whether the selection is live or an external file list
     */
    private boolean supported(Dragboard board) {
        var source = actions.drag;
        return source == null ? !board.hasContent(SELECTION) && board.hasFiles()
                : source.id().equals(board.getContent(SELECTION));
    }

    /**
     * Negotiates exactly one mode, so JavaFX can show the corresponding native cursor.
     * @param event drag over a file surface
     */
    private void over(DragEvent event) {
        clear();
        var folder = owner.dropAt(event.getTarget());
        if (folder == null || !supported(event.getDragboard())) return;
        var source = actions.drag;
        if (source != null && (source.files().contains(folder) || source.files().getFirst().parent().equals(folder)))
            return;
        var mode = source == null ? TransferMode.COPY : source.mode(owner, folder);
        event.acceptTransferModes(mode);
        if (event.isAccepted()) {
            advertised = new Offer(folder, mode);
            hint.setText((mode == TransferMode.MOVE ? "→  Move to " : "+  Copy to ")
                    + owner.locationLabel() + " · " + folder.path());
            hint.setMaxWidth(Math.max(100, owner.getWidth() - 12));
            hint.setVisible(true);
            hint.applyCss();
            hint.autosize();
            var point = owner.sceneToLocal(event.getSceneX(), event.getSceneY());
            double y = point.getY() - hint.getHeight() - 10;
            hint.relocate(Math.max(4, Math.min(point.getX() + 10, owner.getWidth() - hint.getWidth() - 4)),
                    y < 0 ? point.getY() + 52 : y);
        }
        event.consume();
    }

    /**
     * Uses the mode negotiated on drag-over, never the state of a later mouse release.
     * @param event native drop at the chosen target
     */
    private void drop(DragEvent event) {
        var folder = owner.dropAt(event.getTarget());
        var source = actions.drag;
        var mode = event.getTransferMode();
        boolean accepted = folder != null && new Offer(folder, mode).equals(advertised) && supported(event.getDragboard())
                && (mode == TransferMode.COPY || source != null && mode == TransferMode.MOVE);
        clear();
        if (accepted) {
            var files = source != null ? source.files() : event.getDragboard().getFiles().stream()
                    .map(file -> new FileLocation(null, file.getAbsolutePath())).toList();
            accepted = !files.isEmpty();
            if (accepted) {
                actions.drag = null;
                actions.submit(source == null ? owner : source.owner(),
                        mode == TransferMode.MOVE ? Action.MOVE : Action.COPY, files, folder);
            }
        }
        event.setDropCompleted(accepted);
        event.consume();
    }

    /**
     * External recipients own their file handling. Refresh local paths without deleting sources.
     * @param event end of the native drag
     */
    private void done(DragEvent event) {
        var source = actions.drag;
        if (source != null && source.owner() == owner && event.getTransferMode() == TransferMode.MOVE
                && source.files().getFirst().target() == null) actions.refresh(Action.MOVE, source.files(), null);
        stop();
    }

    /** Clears feedback on exit, drop or cancellation. */
    private void clear() {
        advertised = null;
        hint.setVisible(false);
    }

    /** Invalidates this browser's gesture on disconnect and close. */
    void stop() {
        clear();
        if (actions.drag != null && actions.drag.owner() == owner) actions.drag = null;
    }
}
