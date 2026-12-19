package de.kneitzel.ui;

import de.kneitzel.runtime.FileExport;
import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.scene.input.*;

import java.io.File;
import java.util.List;

/** Prepares SFTP contents only when requested and exposes a copy-only native drag handle. */
final class ExportButton extends Button {
    /** Browser whose selection supplies the snapshot. */
    private final FilesView owner;
    /** Application lifetime for externally visible copies. */
    private final FileActions actions;
    /** Preparation for the current selection, if any. */
    private FileExport request;
    /** Published snapshots can still be in use after the drag ends. */
    private boolean offered;
    /** Completed local copies available to native receivers. */
    private List<File> ready;

    /**
     * Wires the action to the SFTP selection.
     * @param owner source browser
     * @param actions shared application file commands
     */
    ExportButton(FilesView owner, FileActions actions) {
        this.owner = owner;
        this.actions = actions;
        setId("exportFiles");
        setTooltip(new Tooltip("Download temporary copies, then drag this button to Finder, Explorer or another app."
                + " Copies are removed on Quit."));
        setOnAction(e -> prepare());
        setOnDragDetected(this::drag);
        managedProperty().bind(visibleProperty());
        reset();
    }

    /** Discards stale selection state. Published copies can still be in use by another app. */
    void reset() {
        if (request != null && !offered) actions.discard(request);
        offered = false;
        request = null;
        ready = null;
        setText("Prepare export");
        setVisible(owner.targetId() != null);
        setDisable(owner.selection().isEmpty());
    }

    /** Runs the recursive copy on the application's normal transfer queue. */
    private void prepare() {
        var files = owner.selection();
        if (files.isEmpty() || ready != null || request != null) return;
        setDisable(true);
        setText("Preparing…");
        owner.revealQueue();
        var pending = actions.prepare(files);
        request = pending;
        pending.files().whenComplete((result, error) -> Platform.runLater(() -> {
            if (request != pending) return;
            if (error != null) {
                reset();
                if (!(error.getCause() instanceof java.util.concurrent.CancellationException))
                    Fx.error(Fx.message(error));
                return;
            }
            ready = result;
            setText("Drag to other apps (" + ready.size() + ")");
            setDisable(false);
        }));
    }

    /**
     * Exposes only local snapshot paths and never transfers ownership of remote files.
     * @param event initial pointer gesture
     */
    private void drag(MouseEvent event) {
        if (ready == null || !event.isPrimaryButtonDown()) return;
        var board = startDragAndDrop(TransferMode.COPY);
        var content = new ClipboardContent();
        content.putFiles(ready);
        board.setDragView(FileDrag.image(owner.selectedEntry(), ready.size(), " · Copy"), -12, -14);
        if (board.setContent(content)) offered = true;
        event.consume();
    }
}
