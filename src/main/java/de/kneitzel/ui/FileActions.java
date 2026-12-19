package de.kneitzel.ui;

import de.kneitzel.runtime.*;
import javafx.animation.*;
import javafx.application.Platform;
import javafx.beans.property.*;
import javafx.scene.control.*;
import javafx.stage.Modality;
import javafx.util.Duration;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static de.kneitzel.runtime.FileOperations.*;

/** Application-local selection clipboard, conflict prompts and shared batch lifetime. */
public final class FileActions {
    /** Application file queue. */
    @lombok.Getter private final FileQueue queue;
    /** Live recipients in docking order. */
    private final Set<FilesView> views = new LinkedHashSet<>();
    /** Active batches, including local-only changes needing cleanup on exit. */
    private final Map<TransferBatch, FilesView> active = new HashMap<>();
    /** Completed exports must remain available until external consumers have read them. */
    private final List<FileExport> exports = new ArrayList<>();
    /** Current native gesture, shared by every stage on the JavaFX thread. */
    FileDrag.Source drag;
    /** Unused snapshots being removed after a selection change. */
    private final Set<CompletableFuture<Void>> discarded = new HashSet<>();
    /** Captured cut or copy, kept out of the system clipboard. */
    private List<FileLocation> clipboard = List.of();
    /** Whether paste would move the captured selection. */
    private boolean cut;
    /** Enables paste on all hosts. */
    final BooleanProperty empty = new SimpleBooleanProperty(true);

    /**
     * Shares one scheduler with SSH tools.
     * @param queue application admission controller
     */
    public FileActions(FileQueue queue) { this.queue = queue; }

    /**
     * Registers an independent file tab.
     * @param view new browser
     */
    void add(FilesView view) { views.add(view); }

    /**
     * Reconciles visible files after internal transfers or an external move.
     * @param action operation affecting the source
     * @param sources captured paths
     * @param destination internal target or null for removal
     */
    void refresh(Action action, List<FileLocation> sources, FileLocation destination) {
        for (var view : views) view.refreshAffected(sources, destination, action != Action.COPY);
    }

    /**
     * Cancels batches initiated by a closed tab.
     * @param view departing browser
     */
    void remove(FilesView view) {
        views.remove(view);
        active.forEach((batch, owner) -> {
            if (owner == view) batch.cancel();
        });
        invalidateClipboard();
    }

    /** Drops old connection references before a new login can receive a stale paste. */
    void invalidateClipboard() {
        if (clipboard.stream().anyMatch(file -> file.target() != null && !file.target().connected()))
            capture(List.of(), false);
    }

    /**
     * Captures a selection across folder and tab changes.
     * @param files selected items
     * @param move cut instead of copy
     */
    void capture(List<FileLocation> files, boolean move) {
        clipboard = List.copyOf(files);
        cut = move;
        empty.set(files.isEmpty());
    }

    /**
     * Pastes a captured selection into a directory.
     * @param owner destination browser
     * @param directory destination directory
     */
    void paste(FilesView owner, FileLocation directory) {
        if (clipboard.isEmpty() || directory == null) return;
        submit(owner, cut ? Action.MOVE : Action.COPY, clipboard, directory);
        if (cut) capture(List.of(), false);
    }

    /**
     * Starts a selection and reconciles affected views after all siblings settle.
     * @param owner browser owning cancellation
     * @param action operation requested
     * @param sources immutable selection
     * @param destination destination folder or null for delete
     */
    void submit(FilesView owner, Action action, List<FileLocation> sources, FileLocation destination) {
        if (sources.isEmpty()) return;
        if (action == Action.DELETE && !Fx.confirm("Permanently delete?",
                "Permanently delete " + sources.size() + " selected items and all their contents?\n"
                        + sources.getFirst().path() + (sources.size() > 1 ? "\n…" : ""))) return;
        var batch = FileOperations.start(queue, action, sources, destination, FileActions::resolve);
        active.put(batch, owner);
        owner.revealQueue();
        batch.getCompletion().whenComplete((ignored, failure) -> Platform.runLater(() -> {
            active.remove(batch);
            refresh(action, sources, destination);
            if (failure != null && !batch.isCancelled()) Fx.error(Fx.message(failure));
        }));
    }

    /**
     * Stages temporary local copies for a native file export.
     * @param files current remote selection
     * @return cancellable preparation
     */
    FileExport prepare(List<FileLocation> files) {
        var export = new FileExport(queue, files);
        exports.add(export);
        return export;
    }

    /**
     * Releases a snapshot that was never offered to another application.
     * @param export unused preparation
     */
    void discard(FileExport export) {
        if (!exports.remove(export)) return;
        var cleanup = export.dispose();
        discarded.add(cleanup);
        cleanup.whenComplete((ignored, failure) -> Platform.runLater(() -> discarded.remove(cleanup)));
    }

    /**
     * Waits for active local staging cleanup during coordinated application shutdown.
     * @return completion of all outstanding batches, including cancellations
     */
    public CompletableFuture<Void> shutdown() {
        active.keySet().forEach(TransferBatch::cancel);
        List<CompletableFuture<Void>> cleanup = new ArrayList<>(discarded);
        active.keySet().forEach(batch -> cleanup.add(batch.getCompletion()));
        exports.forEach(export -> cleanup.add(export.dispose()));
        exports.clear();
        return CompletableFuture.allOf(cleanup.toArray(CompletableFuture[]::new)).handle((ignored, error) -> null);
    }

    /**
     * Requests one decision without binding the prompt to a transient floating stage.
     * @param source original address
     * @param from source snapshot
     * @param destination conflicting address
     * @param to destination snapshot
     * @param cancelled signal to dismiss the dialog
     * @return selected action, cancelling on window close
     */
    private static Decision resolve(FileLocation source, Info from, FileLocation destination,
                                    Info to, AtomicBoolean cancelled) {
        return Fx.call(() -> {
            if (cancelled.get()) return Decision.CANCEL;
            var overwrite = new ButtonType("Overwrite", ButtonBar.ButtonData.YES);
            var skip = new ButtonType("Skip", ButtonBar.ButtonData.NO);
            var abort = new ButtonType("Cancel batch", ButtonBar.ButtonData.CANCEL_CLOSE);
            var dialog = new Alert(Alert.AlertType.CONFIRMATION,
                    describe("Source", source, from) + "\n\n" + describe("Destination", destination, to),
                    overwrite, skip, abort);
            dialog.initModality(Modality.NONE);
            dialog.setTitle("File conflict");
            dialog.setHeaderText("Replace “" + destination.name() + "”?");
            dialog.getDialogPane().setPrefWidth(530);
            ((Button) dialog.getDialogPane().lookupButton(overwrite)).setDefaultButton(false);
            ((Button) dialog.getDialogPane().lookupButton(skip)).setDefaultButton(true);
            var watch = new Timeline(new KeyFrame(Duration.millis(150), e -> {
                if (cancelled.get()) dialog.close();
            }));
            watch.setCycleCount(Animation.INDEFINITE);
            watch.play();
            try {
                ButtonType result = dialog.showAndWait().orElse(abort);
                return result == overwrite ? Decision.OVERWRITE : result == skip ? Decision.SKIP : Decision.CANCEL;
            } finally {
                watch.stop();
            }
        });
    }

    /**
     * Includes host and timestamp to disambiguate equal paths on separate systems.
     * @param label side of the conflict
     * @param file absolute address
     * @param info file attributes
     * @return human-readable conflict detail
     */
    private static String describe(String label, FileLocation file, Info info) {
        String host = file.target() == null ? "Local" : file.target().settings().getHostname();
        return "%s · %s\n%s\n%,d bytes · Modified %s".formatted(label, host, file.path(),
                info.size(), FilesView.DATE.format(info.modified()));
    }
}
