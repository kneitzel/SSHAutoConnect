package de.kneitzel.ui;

import de.kneitzel.runtime.*;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.BorderPane;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** Browses the local filesystem and one SSH session, and sends file actions to its queue. */
public final class FilesView extends BorderPane implements AutoCloseable {
    /** Internal selection marker, qualified by the originating list on drop. */
    private static final DataFormat FILE_SELECTION =
            new DataFormat("application/x-sshautoconnect-files");

    /** Authenticated target used for remote browsing and transfers. */
    private final TargetCoordinator target;

    /** Batches submitted by the view that still have pending work. */
    private final List<PendingBatch> batches = new ArrayList<>();

    /** Presentation properties read by FXML command bindings. */
    private final ControlsState controls = new ControlsState();

    /** Most recently listed local directory. */
    private Path localDirectory;

    /** Most recently listed canonical SFTP directory. */
    private String remoteDirectory;
    /** Latest listing owned by this view. */
    private DirectoryListing remoteListing;

    /** Local sources captured when an internal drag starts. */
    private List<Path> localDrag = List.of();

    /** Remote sources captured when an internal drag starts. */
    private List<RemoteSelection> remoteDrag = List.of();

    /** Generation used to discard superseded local listings. */
    private int localRequest;

    /** Generation used to discard superseded remote listings. */
    private int remoteRequest;

    /** Whether the latest local listing is pending. */
    private boolean localLoading;

    /** Whether the latest remote listing is pending. */
    private boolean remoteLoading;

    /** Whether the SSH session has ended. */
    private boolean offline;

    /** Whether docking has released the view. */
    private boolean closed;

    /** Contains both browsers and their navigation controls. */
    @FXML private SplitPane browsers;

    /** Entries from the local directory. */
    @FXML private ListView<FileEntry> localFiles;

    /** Entries from the SFTP directory. */
    @FXML private ListView<FileEntry> remoteFiles;

    /** Progress and outcomes in submission order. */
    @FXML private ListView<String> transfers;

    /** Editable local directory address. */
    @FXML private TextField localAddress;

    /** Editable SFTP directory address. */
    @FXML private TextField remoteAddress;

    /** Opens the parent local directory. */
    @FXML private Button localUp;

    /** Opens the parent SFTP directory. */
    @FXML private Button remoteUp;

    /** Loading or error text for the local directory. */
    @FXML private Label localStatus;

    /** Loading, offline or error text for the remote directory. */
    @FXML private Label remoteStatus;

    /**
     * Loads the dockable browser and starts both directory listings.
     *
     * @param target authenticated session that owns this view
     */
    public FilesView(TargetCoordinator target) {
        this.target = target;
        FXMLLoader fxml = new FXMLLoader(FilesView.class.getResource("FilesView.fxml"));
        fxml.setRoot(this);
        fxml.setController(this);
        fxml.getNamespace().put("filesState", controls);
        try {
            fxml.load();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not load Files view", e);
        }
    }

    /** Configures the injected controls and opens the initial directories. */
    @FXML
    private void initialize() {
        configure(localFiles, entry -> listLocal(localDirectory.resolve(entry.name())));
        configure(
                remoteFiles,
                entry -> listRemote(RemoteDirectory.child(remoteDirectory, entry.name())));
        transfers
                .getSelectionModel()
                .selectedIndexProperty()
                .addListener(observable -> updateControls());
        localUp.setDisable(true);
        remoteUp.setDisable(true);
        installDragAndDrop();
        listLocal(Path.of(System.getProperty("user.home")));
        listRemote(null);
    }

    /**
     * Enables multi-selection and directory navigation by keyboard or mouse.
     *
     * @param list browser to configure
     * @param open opens the selected directory entry
     */
    private void configure(ListView<FileEntry> list, Consumer<FileEntry> open) {
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        list.getSelectionModel()
                .getSelectedIndices()
                .addListener((InvalidationListener) observable -> updateControls());
        list.setCellFactory(
                view -> {
                    ListCell<FileEntry> cell =
                            new ListCell<>() {
                                @Override
                                protected void updateItem(FileEntry entry, boolean empty) {
                                    super.updateItem(entry, empty);
                                    setText(
                                            empty || entry == null
                                                    ? null
                                                    : entry.name()
                                                            + (entry.directory()
                                                                    ? "/"
                                                                    : entry.regular()
                                                                            ? ""
                                                                            : " (special file)"));
                                }
                            };
                    cell.setOnMouseClicked(
                            event -> {
                                if (event.getButton() == MouseButton.PRIMARY
                                        && event.getClickCount() == 2
                                        && cell.getItem() != null
                                        && cell.getItem().directory()) open.accept(cell.getItem());
                            });
                    return cell;
                });
        list.setOnKeyPressed(
                event -> {
                    FileEntry entry = list.getSelectionModel().getSelectedItem();
                    if (event.getCode() == KeyCode.ENTER && entry != null && entry.directory()) {
                        open.accept(entry);
                        event.consume();
                    }
                });
    }

    /** Navigates to the parent of the visible local directory. */
    @FXML
    private void upLocal() {
        if (localDirectory != null && localDirectory.getParent() != null)
            listLocal(localDirectory.getParent());
    }

    /** Opens the local path from the address field. */
    @FXML
    private void openLocal() {
        try {
            listLocal(Path.of(localAddress.getText()));
        } catch (InvalidPathException e) {
            localStatus.setText(Fx.message(e));
        }
    }

    /** Reloads the visible local directory. */
    @FXML
    private void refreshLocal() {
        if (localDirectory != null) listLocal(localDirectory);
        else openLocal();
    }

    /**
     * Lists a local directory off the FX thread and applies only the latest result.
     *
     * @param path directory to list
     */
    private void listLocal(Path path) {
        int request = ++localRequest;
        localLoading = true;
        if (localDirectory == null) localAddress.setText(path.toString());
        localStatus.setText("Loading…");
        CompletableFuture.supplyAsync(
                        () -> {
                            Path directory = path.toAbsolutePath().normalize();
                            List<FileEntry> entries = new ArrayList<>();
                            try (DirectoryStream<Path> paths =
                                    Files.newDirectoryStream(directory)) {
                                for (Path child : paths) {
                                    try {
                                        BasicFileAttributes attrs =
                                                Files.readAttributes(
                                                        child,
                                                        BasicFileAttributes.class,
                                                        LinkOption.NOFOLLOW_LINKS);
                                        entries.add(
                                                new FileEntry(
                                                        child.getFileName().toString(),
                                                        attrs.isDirectory(),
                                                        attrs.isRegularFile(),
                                                        attrs.size()));
                                    } catch (NoSuchFileException ignored) {
                                        // The entry was removed between enumeration and stat.
                                    }
                                }
                            } catch (IOException e) {
                                throw new CompletionException(e);
                            }
                            return new LocalListing(directory, sorted(entries));
                        },
                        Thread::startVirtualThread)
                .whenComplete(
                        (listing, error) ->
                                Platform.runLater(
                                        () -> {
                                            if (closed || offline || request != localRequest)
                                                return;
                                            localLoading = false;
                                            if (error == null) {
                                                localDirectory = listing.path();
                                                localAddress.setText(localDirectory.toString());
                                                localFiles.getItems().setAll(listing.entries());
                                                localUp.setDisable(
                                                        localDirectory.getParent() == null);
                                            }
                                            localStatus.setText(
                                                    error == null ? "" : Fx.message(error));
                                            updateControls();
                                        }));
    }

    /** Navigates to the parent of the visible remote directory. */
    @FXML
    private void upRemote() {
        if (remoteDirectory != null) listRemote(RemoteDirectory.parent(remoteDirectory));
    }

    /** Opens the SFTP path from the address field. */
    @FXML
    private void openRemote() {
        String address = remoteAddress.getText();
        if (address != null && !address.isEmpty())
            listRemote(
                    address.startsWith("/") || remoteDirectory == null
                            ? address
                            : remoteDirectory
                                    + (remoteDirectory.endsWith("/") ? "" : "/")
                                    + address);
    }

    /** Reloads the visible remote directory or the login directory. */
    @FXML
    private void refreshRemote() {
        listRemote(remoteDirectory);
    }

    /**
     * Loads the requested remote directory and applies only the latest result.
     *
     * @param path requested directory or null for the login directory
     */
    private void listRemote(String path) {
        if (closed || offline) return;
        int request = ++remoteRequest;
        if (remoteListing != null) remoteListing.cancel();
        remoteLoading = true;
        remoteStatus.setText("Loading…");
        remoteListing = target.listFiles(path);
        remoteListing.completion()
                .whenComplete(
                        (directory, error) ->
                                Platform.runLater(
                                        () -> {
                                            if (closed || offline || request != remoteRequest)
                                                return;
                                            remoteListing = null;
                                            remoteLoading = false;
                                            if (error == null) {
                                                remoteDirectory = directory.path();
                                                remoteAddress.setText(remoteDirectory);
                                                remoteFiles
                                                        .getItems()
                                                        .setAll(sorted(directory.entries()));
                                                remoteUp.setDisable(remoteDirectory.equals("/"));
                                            }
                                            remoteStatus.setText(
                                                    error == null ? "" : Fx.message(error));
                                            updateControls();
                                        }));
    }

    /**
     * Sorts directories before files, then by name.
     *
     * @param entries directory contents
     * @return entries in browser display order
     */
    private static List<FileEntry> sorted(List<FileEntry> entries) {
        return entries.stream()
                .sorted(
                        Comparator.comparing(FileEntry::directory)
                                .reversed()
                                .thenComparing(FileEntry::name, String.CASE_INSENSITIVE_ORDER)
                                .thenComparing(FileEntry::name))
                .toList();
    }

    /** Routes external file drops and internal drag gestures to the transfer queue. */
    private void installDragAndDrop() {
        localFiles.setOnDragDetected(
                event -> {
                    if (!controls.isUploadAvailable()
                            || entryAt(event.getPickResult().getIntersectedNode(), localFiles)
                                    == null) return;
                    localDrag = selectedLocal();
                    beginDrag(localFiles, event);
                });
        localFiles.setOnDragDone(event -> localDrag = List.of());
        remoteFiles.setOnDragDetected(
                event -> {
                    if (!controls.isDownloadAvailable()
                            || entryAt(event.getPickResult().getIntersectedNode(), remoteFiles)
                                    == null) return;
                    remoteDrag = selectedRemote();
                    if (!remoteDrag.isEmpty()) beginDrag(remoteFiles, event);
                });
        remoteFiles.setOnDragDone(event -> remoteDrag = List.of());
        remoteFiles.setOnDragOver(
                event -> {
                    if (canDropUpload(event)) event.acceptTransferModes(TransferMode.COPY);
                    event.consume();
                });
        localFiles.setOnDragOver(
                event -> {
                    if (canDropDownload(event)) event.acceptTransferModes(TransferMode.COPY);
                    event.consume();
                });
        remoteFiles.setOnDragDropped(
                event -> {
                    boolean accepted = false;
                    if (canDropUpload(event)) {
                        FileEntry folder = dropFolder(event, remoteFiles);
                        String destination =
                                folder == null
                                        ? remoteDirectory
                                        : RemoteDirectory.child(remoteDirectory, folder.name());
                        List<Path> sources =
                                event.getGestureSource() == localFiles
                                        ? localDrag
                                        : event.getDragboard().getFiles().stream()
                                                .map(java.io.File::toPath)
                                                .toList();
                        accepted = upload(sources, destination);
                    }
                    event.setDropCompleted(accepted);
                    event.consume();
                });
        localFiles.setOnDragDropped(
                event -> {
                    boolean accepted = false;
                    if (canDropDownload(event)) {
                        FileEntry folder = dropFolder(event, localFiles);
                        Path destination =
                                folder == null
                                        ? localDirectory
                                        : localDirectory.resolve(folder.name());
                        accepted = download(remoteDrag, destination);
                    }
                    event.setDropCompleted(accepted);
                    event.consume();
                });
    }

    /**
     * Starts an in-app copy gesture for the captured selection.
     *
     * @param source the browser initiating the gesture
     * @param event the drag detection event
     */
    private static void beginDrag(ListView<FileEntry> source, MouseEvent event) {
        ClipboardContent content = new ClipboardContent();
        content.put(FILE_SELECTION, Boolean.TRUE);
        source.startDragAndDrop(TransferMode.COPY).setContent(content);
        event.consume();
    }

    /**
     * Checks that an incoming drag supplies valid local sources and has a remote destination.
     *
     * @param event current drag event
     * @return whether the remote pane can accept the drop
     */
    private boolean canDropUpload(DragEvent event) {
        return !closed
                && !offline
                && remoteDirectory != null
                && target.connected()
                && (event.getDragboard().hasFiles()
                        || event.getGestureSource() == localFiles
                                && event.getDragboard().hasContent(FILE_SELECTION)
                                && !localDrag.isEmpty());
    }

    /**
     * Checks that a remote drag originated in this view and has a local destination.
     *
     * @param event current drag event
     * @return whether the local pane can accept the drop
     */
    private boolean canDropDownload(DragEvent event) {
        return !closed
                && !offline
                && localDirectory != null
                && target.connected()
                && event.getGestureSource() == remoteFiles
                && event.getDragboard().hasContent(FILE_SELECTION)
                && !remoteDrag.isEmpty();
    }

    /**
     * Resolves a drop over a directory row.
     *
     * @param event the drop event
     * @param list browser receiving the drop
     * @return the directory under the pointer, or null for the current directory
     */
    private static FileEntry dropFolder(DragEvent event, ListView<FileEntry> list) {
        FileEntry entry = entryAt(event.getPickResult().getIntersectedNode(), list);
        return entry != null && entry.directory() ? entry : null;
    }

    /**
     * Finds the browser entry represented by a picked scene node.
     *
     * @param picked scene node under the pointer
     * @param list browser expected to own the entry
     * @return the entry under the pointer, or null outside file rows
     */
    private static FileEntry entryAt(Node picked, ListView<FileEntry> list) {
        for (Node node = picked; node != null && node != list; node = node.getParent())
            if (node instanceof ListCell<?> cell
                    && cell.getListView() == list
                    && cell.getItem() instanceof FileEntry entry) return entry;
        return null;
    }

    /**
     * Captures paths for the selected local entries.
     *
     * @return local sources ready for a transfer
     */
    private List<Path> selectedLocal() {
        if (localDirectory == null) return List.of();
        return localFiles.getSelectionModel().getSelectedItems().stream()
                .map(entry -> localDirectory.resolve(entry.name()))
                .toList();
    }

    /**
     * Captures remote paths whose names can be used as local filenames.
     *
     * @return valid remote source and local filename pairs
     */
    private List<RemoteSelection> selectedRemote() {
        if (remoteDirectory == null) return List.of();
        List<RemoteSelection> files = new ArrayList<>();
        for (FileEntry entry : remoteFiles.getSelectionModel().getSelectedItems()) {
            try {
                Path name = Path.of(entry.name());
                if (name.isAbsolute()
                        || name.getNameCount() != 1
                        || !entry.name().equals(name.getFileName().toString()))
                    throw new IllegalArgumentException("Invalid local filename");
                files.add(
                        new RemoteSelection(
                                name, RemoteDirectory.child(remoteDirectory, entry.name())));
            } catch (IllegalArgumentException e) {
                transfers.getItems().add(entry.name() + " — Failed · Invalid local filename");
            }
        }
        return List.copyOf(files);
    }

    /** Uploads the local selection into the current remote directory. */
    @FXML
    private void uploadSelected() {
        if (remoteDirectory != null) upload(selectedLocal(), remoteDirectory);
    }

    /** Downloads the remote selection into the current local directory. */
    @FXML
    private void downloadSelected() {
        if (localDirectory != null) download(selectedRemote(), localDirectory);
    }

    /**
     * Captures the addresses of files dropped or selected for upload.
     *
     * @param files local sources
     * @param destination remote directory
     * @return whether a batch was submitted
     */
    private boolean upload(List<Path> files, String destination) {
        List<FileTransfer> captured = new ArrayList<>();
        for (Path file : files) {
            Path source = file.toAbsolutePath();
            if (source.getFileName() == null) {
                transfers
                        .getItems()
                        .add(source + " — Failed · Only regular files can be transferred");
                continue;
            }
            captured.add(
                    new FileTransfer(
                            true,
                            source,
                            RemoteDirectory.child(destination, source.getFileName().toString())));
        }
        return submit(captured);
    }

    /**
     * Captures the addresses of files dropped or selected for download.
     *
     * @param files remote sources and local filenames
     * @param destination local directory
     * @return whether a batch was submitted
     */
    private boolean download(List<RemoteSelection> files, Path destination) {
        return submit(
                files.stream()
                        .map(
                                file ->
                                        new FileTransfer(
                                                false,
                                                destination.resolve(file.name()),
                                                file.source()))
                        .toList());
    }

    /**
     * Queues immutable paths and keeps their progress and prompts in this view.
     *
     * @param files files in transfer order
     * @return whether a batch was submitted
     */
    private boolean submit(List<FileTransfer> files) {
        if (closed || offline || files.isEmpty() || !target.connected()) return false;
        int start = transfers.getItems().size();
        int submittedLocalRequest = localRequest;
        int submittedRemoteRequest = remoteRequest;
        List<String> names =
                files.stream()
                        .map(
                                file ->
                                        (file.upload() ? "Upload " : "Download ")
                                                + file.local().getFileName())
                        .toList();
        names.forEach(name -> transfers.getItems().add(name + " — Queued"));
        var prompt = new OverwritePrompt();
        TransferBatch batch =
                target.transferFiles(
                        files,
                        update ->
                                Platform.runLater(
                                        () -> {
                                            if (!closed)
                                                transfers
                                                        .getItems()
                                                        .set(
                                                                start + update.index(),
                                                                names.get(update.index())
                                                                        + " — "
                                                                        + describe(update));
                                        }),
                        file ->
                                Fx.call(
                                        () ->
                                                !closed
                                                        && !offline
                                                        && prompt.confirm(
                                                                file.upload()
                                                                        ? file.remote()
                                                                        : file.local().toString(),
                                                                target::connected)));
        PendingBatch pending = new PendingBatch(batch, prompt, start, names.size());
        batches.add(pending);
        transfers.getSelectionModel().select(start);
        transfers.scrollTo(start);
        updateControls();
        batch.getCompletion()
                .whenComplete(
                        (unused, error) ->
                                Platform.runLater(
                                        () -> {
                                            if (closed) return;
                                            batches.remove(pending);
                                            if (error != null)
                                                for (int i = 0; i < names.size(); i++)
                                                    transfers
                                                            .getItems()
                                                            .set(
                                                                    start + i,
                                                                    names.get(i)
                                                                            + " — Failed · "
                                                                            + Fx.message(error));
                                            updateControls();
                                            if (!offline
                                                    && !remoteLoading
                                                    && remoteRequest == submittedRemoteRequest
                                                    && files.getFirst().upload()
                                                    && remoteDirectory != null
                                                    && files.stream()
                                                            .anyMatch(
                                                                    file ->
                                                                            RemoteDirectory.parent(
                                                                                            file
                                                                                                    .remote())
                                                                                    .equals(
                                                                                            remoteDirectory)))
                                                listRemote(remoteDirectory);
                                            if (!offline
                                                    && !localLoading
                                                    && localRequest == submittedLocalRequest
                                                    && !files.getFirst().upload()
                                                    && localDirectory != null
                                                    && files.stream()
                                                            .anyMatch(
                                                                    file ->
                                                                            file.local()
                                                                                    .getParent()
                                                                                    .equals(
                                                                                            localDirectory)))
                                                listLocal(localDirectory);
                                        }));
        return true;
    }

    /**
     * Formats transfer progress and results for the transfer list.
     *
     * @param update transfer event
     * @return user-facing progress or result
     */
    private static String describe(TransferUpdate update) {
        return switch (update.state()) {
            case COPYING -> Math.round(update.progress() * 100) + "%";
            case COMPLETE -> "Complete";
            case SKIPPED -> "Skipped · " + update.detail();
            case CANCELLED -> "Cancelled · " + update.detail();
            case UNCONFIRMED -> "Unconfirmed · " + update.detail();
            case FAILED -> "Failed · " + update.detail();
        };
    }

    /** Cancels the batch identified by the selected transfer row. */
    @FXML
    private void cancelBatch() {
        PendingBatch pending = selectedBatch();
        if (pending != null) {
            pending.cancel();
            updateControls();
        }
    }

    /**
     * Finds the pending batch identified by the current transfer selection.
     *
     * @return a cancellable batch, or null if the selection has no pending work
     */
    private PendingBatch selectedBatch() {
        int selected = transfers.getSelectionModel().getSelectedIndex();
        return batches.stream()
                .filter(
                        batch ->
                                selected >= batch.start()
                                        && selected < batch.start() + batch.count()
                                        && !batch.handle().isCancelled()
                                        && !batch.handle().isDone())
                .findFirst()
                .orElse(null);
    }

    /** Updates FXML-bound command availability from session and selection state. */
    private void updateControls() {
        boolean ready = !closed && !offline && target.connected();
        controls.uploadAvailable.set(
                ready && remoteDirectory != null && !localFiles.getSelectionModel().isEmpty());
        controls.downloadAvailable.set(
                ready && localDirectory != null && !remoteFiles.getSelectionModel().isEmpty());
        controls.cancelAvailable.set(selectedBatch() != null);
    }

    /** Disables browsing and preserves the transfer outcomes after this SSH session ends. */
    public void disconnected() {
        if (closed || offline) return;
        offline = true;
        if (remoteListing != null) remoteListing.cancel();
        browsers.setDisable(true);
        remoteStatus.setText("SSH disconnected");
        batches.forEach(PendingBatch::cancel);
        updateControls();
    }

    @Override
    public void close() {
        closed = true;
        if (remoteListing != null) remoteListing.cancel();
        batches.forEach(PendingBatch::cancel);
        batches.clear();
        localDrag = List.of();
        remoteDrag = List.of();
    }

    /**
     * Remote source captured with a filename valid on the local filesystem.
     *
     * @param name validated destination filename
     * @param source remote path captured at drag start or action
     */
    private record RemoteSelection(Path name, String source) {}

    /**
     * Local directory and its contents from a completed listing.
     *
     * @param path listed directory
     * @param entries directory entries in display order
     */
    private record LocalListing(Path path, List<FileEntry> entries) {}

    /**
     * Associates a batch and its dialog with a group of rows.
     *
     * @param handle queue handle
     * @param prompt overwrite dialog owner
     * @param start index of the first row in the transfer list
     * @param count number of rows in this batch
     */
    private record PendingBatch(
            TransferBatch handle, OverwritePrompt prompt, int start, int count) {
        /** Signals cancellation and dismisses any outstanding decision. */
        void cancel() {
            handle.cancel();
            prompt.dismiss();
        }
    }

    /** Read-only command availability exposed to the FXML bindings. */
    public static final class ControlsState {
        /** Creates the presentation state bound by the Files layout. */
        public ControlsState() {}

        /** Whether the selected local entries can be uploaded. */
        private final ReadOnlyBooleanWrapper uploadAvailable = new ReadOnlyBooleanWrapper();

        /** Whether the selected remote entries can be downloaded. */
        private final ReadOnlyBooleanWrapper downloadAvailable = new ReadOnlyBooleanWrapper();

        /** Whether the selected row has queued or active work. */
        private final ReadOnlyBooleanWrapper cancelAvailable = new ReadOnlyBooleanWrapper();

        /**
         * Reads upload availability for the current selection.
         * @return whether the selected local files can be uploaded
         */
        public boolean isUploadAvailable() {
            return uploadAvailable.get();
        }

        /**
         * Reads download availability for the current selection.
         * @return whether the selected remote files can be downloaded
         */
        public boolean isDownloadAvailable() {
            return downloadAvailable.get();
        }

        /**
         * Reads whether the selected transfer can still be cancelled.
         * @return whether the selected transfer belongs to a pending batch
         */
        public boolean isCancelAvailable() {
            return cancelAvailable.get();
        }

        public ReadOnlyBooleanProperty uploadAvailableProperty() {
            return uploadAvailable.getReadOnlyProperty();
        }

        public ReadOnlyBooleanProperty downloadAvailableProperty() {
            return downloadAvailable.getReadOnlyProperty();
        }

        public ReadOnlyBooleanProperty cancelAvailableProperty() {
            return cancelAvailable.getReadOnlyProperty();
        }
    }
}
