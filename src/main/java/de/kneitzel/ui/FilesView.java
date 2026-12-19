package de.kneitzel.ui;

import de.kneitzel.runtime.*;

import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.css.PseudoClass;
import javafx.fxml.*;
import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.function.*;

/** A single-location browser. Its lifetime follows the tab, independently of its host window. */
public final class FilesView extends BorderPane implements AutoCloseable {
    /** Date representation shared by the file list and conflict prompts. */
    static final DateTimeFormatter DATE = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());
    /** Commands shared across browser hosts. */
    @lombok.Getter(lombok.AccessLevel.PACKAGE) private final FileActions commands;
    /** Native drag controller for this tab. */
    private final FileDrag drag;
    /** Temporary remote snapshot for other applications. */
    private final ExportButton export;
    /** Shared scheduler. */
    private final FileQueue queue;
    /** Open another independent browser. */
    private final Runnable newWindow;
    /** Tab title observer. */
    private final Consumer<String> title;
    /** Requests owned by the current location. */
    private final Set<DirectoryListing> requests = new HashSet<>();
    /** Known directory nodes, scoped to the current endpoint. */
    private final Map<String, Folder> known = new HashMap<>();
    /** Visible directory request, superseded when navigating. */
    private DirectoryListing pending;
    /** Local volume identities for displayed and expanded folders. */
    private final Map<String, FileStore> volumes = new HashMap<>();
    /** Guards commands until the address matches the displayed folder. */
    private final javafx.beans.property.BooleanProperty ready = new javafx.beans.property.SimpleBooleanProperty();
    /** Reconcile an operation that completed while a navigation was in flight. */
    private final List<Runnable> afterRead = new ArrayList<>();
    /** Current canonical address or null for Computer or an initial request. */
    private FileLocation directory;
    /** Selected location, retained across a transient connection loss. */
    private Place place;
    /** Suppresses navigation during programmatic tree and picker updates. */
    private boolean updating;
    /** Terminal lifetime flag. */
    private boolean closed;
    /** Virtualized rows of icons with a shared list selection. */
    private final ListView<Integer> viewport = new ListView<>();
    /** Number of tiles fitting in each visible row. */
    private int columns = 1;
    /** Directory to retry after an interrupted navigation. Null also represents Computer. */
    private String lastAddress;
    /** Selected location. */
    @FXML private ComboBox<Place> locations;
    /** Lazy tree of known directories. */
    @FXML private TreeView<String> folders;
    /** Disabled as a unit when the connection drops. */
    @FXML private SplitPane browser;
    /** Persistent disconnect banner. */
    @FXML private Label offline;
    /** File view host. */
    @FXML private BorderPane content;
    /** Editable current path. */
    @FXML private TextField address;
    /** Shared selection model, also used in icon mode. */
    @FXML private ListView<FileEntry> entries;
    /** View mode toggle. */
    @FXML private ToggleButton icons;
    /** Shared queue toggle. */
    @FXML private ToggleButton showQueue;
    /** Responsive action bar. */
    @FXML private ToolBar actions;
    /** Status or error for this view. */
    @FXML private Label message;
    /** Export handle and current listing status. */
    @FXML private HBox status;

    /**
     * A local shortcut or live session.
     * @param label picker caption
     * @param path initial local path, null for Computer or SSH home
     * @param target captured session or null locally
     */
    public record Place(String label, String path, TargetCoordinator target) {
        @Override public String toString() { return label; }
    }

    /**
     * Resolves configured local shortcuts and attaches open SSH connections.
     * @param roots persisted shortcut definitions
     * @param connections open connections in profile order
     * @return ordered picker choices
     */
    public static List<Place> choices(List<String> roots, List<Place> connections) {
        Set<Place> places = new LinkedHashSet<>();
        for (String root : roots) {
            switch (root) {
                case "Home" -> places.add(new Place("Home", System.getProperty("user.home"), null));
                case "Computer" -> places.add(new Place("Computer", null, null));
                case "Drives" -> FileSystems.getDefault().getRootDirectories().forEach(path ->
                        places.add(new Place(path.toString(), path.toString(), null)));
                default -> places.add(new Place(root, root, null));
            }
        }
        places.addAll(connections);
        return List.copyOf(places);
    }

    /**
     * Opens a browser at the selected connection or the first local location.
     * @param commands application file commands
     * @param choices current locations
     * @param initial preferred connection or null locally
     * @param newWindow opens another independent view
     * @param title receives tab titles
     */
    public FilesView(FileActions commands, List<Place> choices, TargetCoordinator initial,
                     Runnable newWindow, Consumer<String> title) {
        this.commands = commands;
        this.queue = commands.getQueue();
        this.newWindow = newWindow;
        this.title = title;
        var loader = new FXMLLoader(FilesView.class.getResource("FilesView.fxml"));
        loader.setRoot(this);
        loader.setController(this);
        try {
            loader.load();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        drag = new FileDrag(this, browser);
        SplitPane.setResizableWithParent(browser.getItems().getFirst(), false);
        Platform.runLater(() -> {
            if (!closed) browser.setDividerPositions(.26);
        });
        offline.managedProperty().bind(offline.visibleProperty());
        viewport.setFixedCellSize(102);
        viewport.setAccessibleText("File icons");
        viewport.setPlaceholder(new Label("Empty folder"));
        viewport.setCellFactory(list -> new IconRow());
        viewport.widthProperty().addListener((o, old, size) -> {
            int fit = Math.max(1, (size.intValue() - 34) / 111);
            if (columns != fit) {
                columns = fit;
                rebuildRows();
            }
        });
        entries.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        entries.setPlaceholder(new Label("Empty folder"));
        entries.setCellFactory(list -> new EntryCell());
        entries.getSelectionModel().getSelectedIndices().addListener((InvalidationListener) change -> paintSelection());
        entries.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) open(entries.getSelectionModel().getSelectedItem());
        });
        folders.setCellFactory(tree -> new TreeCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : getTreeItem() instanceof Folder node ? shortName(node.path) : item);
                setGraphic(empty || getTreeItem() == null ? null : getTreeItem().getGraphic());
            }
        });
        folders.getSelectionModel().selectedItemProperty().addListener((o, old, selected) -> {
            if (!updating && selected != null) navigate(selected instanceof Folder ? selected.getValue() : null);
        });
        var another = new Button("New window");
        another.setOnAction(e -> this.newWindow.run());
        actions.getItems().add(another);
        export = new ExportButton(this, commands);
        status.getChildren().addFirst(export);
        entries.getSelectionModel().getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<FileEntry>) change -> export.reset());
        ready.addListener((o, old, value) -> export.reset());
        installActions();
        address.textProperty().addListener((o, old, text) ->
                ready.set(directory != null && pending == null && directory.path().equals(text)));
        commands.add(this);
        places(choices);
        locations.setOnAction(e -> {
            if (!updating && locations.getValue() != null) choose(locations.getValue());
        });
        choose(choices.stream().filter(p -> p.target() == initial).findFirst().orElse(choices.getFirst()));
    }

    /**
     * Identifies the selected target even when disconnected.
     * @return stable ID or null locally
     */
    public String targetId() {
        return place == null || place.target() == null ? null : place.target().targetId();
    }

    /**
     * Reconciles session replacement by durable ID and invalidates obsolete listings.
     * @param choices live picker choices
     */
    public void places(List<Place> choices) {
        if (closed) return;
        Place current = place;
        if (targetId() != null) {
            current = choices.stream().filter(p -> p.target() != null && targetId().equals(p.target().targetId()))
                    .findFirst().orElse(null);
            if (current == null && !offline.isVisible()) {
                invalidate();
                drag.stop();
                export.reset();
                commands.invalidateClipboard();
                offline.setVisible(true);
                browser.setDisable(true);
            }
        }
        if (!locations.getItems().equals(choices)) {
            updating = true;
            locations.getItems().setAll(choices);
            locations.setValue(current == null ? place : current);
            updating = false;
        }
        if (current != null && (offline.isVisible() || current.target() != place.target())) {
            String path = lastAddress;
            invalidate();
            place = current;
            browser.setDisable(false);
            offline.setVisible(false);
            clearTree();
            directory = null;
            entries.getItems().clear();
            viewport.getItems().clear();
            navigate(path);
        }
    }

    /**
     * Resets the browser for a different endpoint.
     * @param selected new shortcut
     */
    private void choose(Place selected) {
        invalidate();
        place = selected;
        export.reset();
        updating = true;
        locations.setValue(place);
        locations.setTooltip(new Tooltip(place.label()));
        updating = false;
        directory = null;
        volumes.clear();
        entries.getItems().clear();
        viewport.getItems().clear();
        clearTree();
        lastAddress = place.path();
        address.setText(Objects.toString(place.path(), ""));
        title.accept(place.label());
        navigate(place.path());
    }

    /** Forgets branches associated with the previous endpoint. */
    private void clearTree() {
        known.clear();
        folders.setRoot(null);
    }

    /** Cancels all address and branch reads without changing the last good display. */
    private void invalidate() {
        pending = null;
        afterRead.clear();
        for (var request : List.copyOf(requests)) request.cancel();
        requests.clear();
    }

    /** Opens the typed address. */
    @FXML private void go() {
        if (!address.getText().isBlank()) navigate(address.getText());
    }

    /** Opens the parent, including Computer above a Windows drive. */
    @FXML private void up() {
        if (directory == null) return;
        if (directory.parent().equals(directory) && directory.target() == null
                && System.getProperty("os.name").startsWith("Windows")) navigate(null);
        else navigate(directory.parent().path());
    }

    /** Reloads the last successfully opened address. */
    @FXML public void refresh() {
        if (!closed && !offline.isVisible())
            navigate(lastAddress);
    }

    /** Opens or hides the live queue at the right edge. */
    @FXML private void toggleQueue() {
        setRight(showQueue.isSelected() ? new QueuePane(queue, showQueue::fire) : null);
    }

    /**
     * Dispatches a navigation or tree read with the same priority.
     * @param path local path, remote path or default location
     * @return request belonging to this endpoint
     */
    private DirectoryListing read(String path) {
        var request = place.target() == null ? DirectoryListing.local(queue, path) : place.target().listFiles(path);
        requests.add(request);
        return request;
    }

    /**
     * Publishes only the most recent navigation, preserving the previous directory on failure.
     * @param path directory to open
     */
    private void navigate(String path) {
        navigate(path, new ArrayDeque<>());
    }

    /**
     * Reopens a potentially removed branch only as far as the surviving folders.
     * @param path known parent or directly requested directory
     * @param remaining former descendant path, one component at a time
     */
    private void navigate(String path, Deque<FileLocation> remaining) {
        if (closed || offline.isVisible()) return;
        if (pending != null) pending.cancel();
        message.setText("Loading…");
        var request = read(path);
        ready.set(false);
        pending = request;
        request.completion().whenComplete((listing, error) -> Platform.runLater(() -> {
            if (!requests.remove(request) || pending != request) return;
            pending = null;
            if (error != null) {
                message.setText(Fx.message(error));
                reconcile();
                return;
            }
            volumes.putAll(request.volumes());
            if (!remaining.isEmpty()) {
                var next = remaining.removeFirst();
                if (listing.entries().stream().anyMatch(entry -> entry.directory() && entry.name().equals(next.name()))) {
                    navigate(next.path(), remaining);
                    return;
                }
            }
            directory = listing.path().isEmpty() ? null : new FileLocation(place.target(), listing.path());
            lastAddress = directory == null ? null : directory.path();
            address.setText(directory == null ? "Computer" : listing.path());
            ready.set(directory != null);
            title.accept(directory == null ? "Computer" : (place.target() == null ? "" : place.label() + " · ")
                    + shortName(directory));
            address.setTooltip(new Tooltip(address.getText()));
            entries.getSelectionModel().clearSelection();
            entries.getItems().setAll(listing.entries().stream().sorted(Comparator.comparing(FileEntry::directory)
                    .reversed().thenComparing(FileEntry::name, String.CASE_INSENSITIVE_ORDER)).toList());
            entries.scrollTo(0);
            changeView();
            updateTree(listing);
            message.setText(entries.getItems().size() + " items");
            reconcile();
        }));
    }

    /** Re-evaluates changes against the actual directory reached by a pending navigation. */
    private void reconcile() {
        var waiting = List.copyOf(afterRead);
        afterRead.clear();
        waiting.forEach(Runnable::run);
    }

    /**
     * Gives roots and nested folders a readable label.
     * @param location directory address
     * @return compact label
     */
    private static String shortName(FileLocation location) {
        return location.parent().equals(location) ? location.path() : location.name();
    }

    /**
     * Opens a directory in either display mode.
     * @param entry double-clicked or selected item
     */
    private void open(FileEntry entry) {
        if (entry != null && entry.directory()) navigate(resolve(entry).path());
    }

    /**
     * Resolves a row, including a virtual drive entry.
     * @param entry listed item
     * @return captured file location
     */
    private FileLocation resolve(FileEntry entry) {
        return directory == null ? new FileLocation(null, entry.name()) : directory.child(entry.name());
    }

    /**
     * Checks the home directory independently of the selected shortcut.
     * @param file listed address
     * @return whether the local folder is Home
     */
    private static boolean home(FileLocation file) {
        return file.target() == null && file.path().equals(System.getProperty("user.home"));
    }

    /** Swaps the presentation while retaining the shared selection. */
    @FXML private void changeView() {
        viewport.getItems().clear();
        icons.setText(icons.isSelected() ? "List" : "Icons");
        content.setCenter(icons.isSelected() ? viewport : entries);
        if (!icons.isSelected()) return;
        rebuildRows();
        viewport.scrollTo(0);
    }

    /** Updates only the virtual row indices. */
    private void rebuildRows() {
        if (!icons.isSelected()) return;
        viewport.getItems().setAll(java.util.stream.IntStream.range(0,
                Math.ceilDiv(entries.getItems().size(), columns)).boxed().toList());
        viewport.refresh();
    }

    /** Builds icons only for rows in the viewport. */
    private final class IconRow extends ListCell<Integer> {
        /** Creates a virtual icon row. */
        private IconRow() {}

        @Override protected void updateItem(Integer row, boolean empty) {
            super.updateItem(row, empty);
            setGraphic(null);
            if (empty || row == null) return;
            var box = new HBox(6);
            for (int i = row * columns; i < Math.min((row + 1) * columns, entries.getItems().size()); i++)
                box.getChildren().add(tile(i));
            setGraphic(box);
        }

        /**
         * Creates an interactive tile at the given selection index.
         * @param index flat index in the listing
         * @return tile with current selection
         */
        private Label tile(int index) {
            var item = entries.getItems().get(index);
            var tile = new Label(item.name(), FileIcons.create(item, home(resolve(item)), true));
            tile.setContentDisplay(ContentDisplay.TOP);
            tile.setTooltip(new Tooltip(item.name()));
            tile.setPrefSize(105, 92);
            tile.getStyleClass().add("file-tile");
            tile.setUserData(item);
            tile.setOnDragDetected(drag::start);
            tile.setOnMousePressed(e -> {
                var selection = entries.getSelectionModel();
                if (e.isShortcutDown() && selection.isSelected(index)) selection.clearSelection(index);
                else if (e.isShortcutDown()) selection.select(index);
                else if (e.isShiftDown() && selection.getSelectedIndex() >= 0) {
                    int anchor = selection.getSelectedIndex();
                    selection.clearSelection();
                    selection.selectRange(Math.min(anchor, index), Math.max(anchor, index) + 1);
                } else if (!selection.isSelected(index)) selection.clearAndSelect(index);
            });
            tile.setOnMouseClicked(e -> {
                if (e.isStillSincePress() && !e.isShortcutDown() && !e.isShiftDown())
                    entries.getSelectionModel().clearAndSelect(index);
                if (e.getClickCount() == 2 && e.getButton() == MouseButton.PRIMARY) open(item);
            });
            tile.getProperties().put("fileIndex", index);
            tile.pseudoClassStateChanged(PseudoClass.getPseudoClass("selected"),
                    entries.getSelectionModel().isSelected(index));
            return tile;
        }
    }

    /** Reflects list selections in visible tiles. */
    private void paintSelection() {
        if (icons.isSelected()) for (var tile : viewport.lookupAll(".file-tile"))
            tile.pseudoClassStateChanged(PseudoClass.getPseudoClass("selected"),
                    entries.getSelectionModel().isSelected((int) tile.getProperties().get("fileIndex")));
    }

    /**
     * Reveals known ancestors without enumerating unrelated paths.
     * @param listing newly displayed directory
     */
    private void updateTree(RemoteDirectory listing) {
        updating = true;
        try {
            if (directory == null) {
                var root = new TreeItem<>("Computer");
                for (var entry : listing.entries()) root.getChildren().add(folder(resolve(entry)));
                folders.setRoot(root);
                root.setExpanded(true);
                return;
            }
            var chain = new ArrayDeque<FileLocation>();
            for (var path = directory; ; path = path.parent()) {
                chain.push(path);
                if (path.parent().equals(path)) break;
            }
            Folder node = folder(chain.pop());
            folders.setRoot(node);
            while (!chain.isEmpty()) {
                var next = folder(chain.pop());
                if (!node.getChildren().contains(next)) node.getChildren().add(next);
                node.reveal();
                node = next;
            }
            node.fill(listing);
            node.reveal();
            folders.getSelectionModel().select(node);
            folders.scrollTo(Math.max(0, folders.getRow(node) - 2));
        } finally {
            updating = false;
        }
    }

    /**
     * Reuses an existing branch and its expansion state.
     * @param location directory address
     * @return cached node
     */
    private Folder folder(FileLocation location) {
        return known.computeIfAbsent(location.path(), ignored -> new Folder(location));
    }

    /** Folder with a disclosure arrow until its first successful listing. */
    private final class Folder extends TreeItem<String> {
        /** Address used to resolve children. */
        private final FileLocation path;
        /** Whether the direct children are known. */
        private boolean loaded;
        /** Active expansion request. */
        private DirectoryListing loading;

        /**
         * Installs lazy expansion for an address.
         * @param path folder to display
         */
        private Folder(FileLocation path) {
            super(path.path(), FileIcons.create(new FileEntry(shortName(path), true, false, 0), home(path), false));
            this.path = path;
            expandedProperty().addListener((o, old, expanded) -> {
                if (expanded && !updating && !loaded && loading == null) load();
            });
        }

        /** Loads only this branch and ignores results replaced by a newer listing. */
        private void load() {
            if (loading != null) loading.cancel();
            var request = read(path.path());
            loading = request;
            request.completion().whenComplete((listing, error) -> Platform.runLater(() -> {
                if (!requests.remove(request) || loading != request) return;
                loading = null;
                if (error == null) {
                    volumes.putAll(request.volumes());
                    updating = true;
                    try {
                        fill(listing);
                    } finally {
                        updating = false;
                    }
                } else {
                    loaded = false;
                    setExpanded(false);
                    message.setText(Fx.message(error));
                }
            }));
        }

        /** Expands already known paths without extra reads. */
        private void reveal() { setExpanded(true); }

        /**
         * Reconciles direct children, retaining deeper branches.
         * @param listing fresh directory snapshot
         */
        private void fill(RemoteDirectory listing) {
            if (loading != null) loading.cancel();
            loading = null;
            loaded = true;
            var children = listing.entries().stream().filter(FileEntry::directory)
                    .sorted(Comparator.comparing(FileEntry::name, String.CASE_INSENSITIVE_ORDER))
                    .map(entry -> folder(path.child(entry.name()))).toList();
            var retained = new HashSet<>(children);
            for (var child : getChildren()) if (!retained.contains(child)) ((Folder) child).evict();
            getChildren().setAll(children);
        }

        /** Forgets removed descendants and their in-flight reads. */
        private void evict() {
            known.remove(path.path(), this);
            if (loading != null) {
                requests.remove(loading);
                loading.cancel();
            }
            getChildren().forEach(child -> ((Folder) child).evict());
        }

        @Override public boolean isLeaf() { return loaded && getChildren().isEmpty(); }
    }

    /** A virtualised list row with type, size and modification time. */
    private final class EntryCell extends ListCell<FileEntry> {
        /** Installs directory activation once per cell. */
        private EntryCell() {
            setOnDragDetected(e -> { if (!isEmpty()) drag.start(e); });
            setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && e.getButton() == MouseButton.PRIMARY && !isEmpty()) open(getItem());
            });
        }

        @Override protected void updateItem(FileEntry item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            setGraphic(null);
            if (empty || item == null) return;
            var name = new Label(item.name(), FileIcons.create(item, home(resolve(item)), false));
            name.setTooltip(new Tooltip(item.name()));
            name.setMaxWidth(Double.MAX_VALUE);
            name.setMinWidth(64);
            HBox.setHgrow(name, Priority.ALWAYS);
            var size = new Label(item.regular() ? String.format("%,d B", item.size()) : "");
            var date = new Label(item.modified() == null ? "" : DATE.format(item.modified()));
            for (var label : List.of(date, size)) {
                label.visibleProperty().bind(entries.widthProperty().greaterThan(label == date ? 420 : 225));
                label.managedProperty().bind(label.visibleProperty());
            }
            var row = new HBox(12, name, size, date);
            row.setAlignment(Pos.CENTER_LEFT);
            row.prefWidthProperty().bind(entries.widthProperty().subtract(45));
            setGraphic(row);
        }
    }

    /** Adds file commands and shortcuts. */
    private void installActions() {
        var copy = new Button("Copy");
        var cut = new Button("Cut");
        var paste = new Button("Paste");
        var delete = new Button("Delete");
        copy.setOnAction(e -> commands.capture(selection(), false));
        cut.setOnAction(e -> commands.capture(selection(), true));
        paste.setOnAction(e -> {
            if (ready.get() && !offline.isVisible()) commands.paste(this, directory);
        });
        delete.setOnAction(e -> commands.submit(this, FileOperations.Action.DELETE, selection(), null));
        for (var button : List.of(copy, cut, delete))
            button.disableProperty().bind(javafx.beans.binding.Bindings.isEmpty(entries.getSelectionModel()
                    .getSelectedItems()));
        paste.disableProperty().bind(commands.empty.or(ready.not()).or(offline.visibleProperty()));
        actions.getItems().addAll(new Separator(), copy, cut, paste, delete);
        for (var surface : List.of(entries, viewport)) {
            surface.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
                if (event.isShortcutDown()) {
                    switch (event.getCode()) {
                        case C -> copy.fire();
                        case X -> cut.fire();
                        case V -> paste.fire();
                        case A -> entries.getSelectionModel().selectAll();
                        default -> { return; }
                    }
                } else if (event.getCode() == KeyCode.DELETE) delete.fire();
                else return;
                event.consume();
            });
        }
    }

    /**
     * Captures the current immutable addresses, excluding virtual roots.
     * @return transferable entries
     */
    List<FileLocation> selection() {
        if (!ready.get() || closed || offline.isVisible()) return List.of();
        return entries.getSelectionModel().getSelectedItems().stream().map(this::resolve).toList();
    }

    /**
     * Returns a volume captured by the listing worker.
     * @param folder candidate address
     * @return known local file store or null
     */
    FileStore volume(FileLocation folder) {
        return folder.target() == null ? volumes.get(folder.path()) : null;
    }

    /**
     * Resolves the hovered directory without performing disk or network I/O.
     * @param picked JavaFX target within the OS-selected window
     * @return hovered folder, current folder or null outside a valid receiver
     */
    FileLocation dropAt(javafx.event.EventTarget picked) {
        if (closed || pending != null || directory != null && !ready.get() || offline.isVisible()
                || !(picked instanceof javafx.scene.Node node)) return null;
        for (; node != null && node != browser; node = node.getParent()) {
            if (node instanceof ScrollBar) return null;
            if (node instanceof TreeCell<?> cell && cell.getTreeItem() instanceof Folder folder) return folder.path;
            if (node == content.getCenter()) return directory;
            Object item = node instanceof EntryCell cell ? cell.getItem() : node.getUserData();
            if (item instanceof FileEntry entry && entry.directory()) return resolve(entry);
        }
        return null;
    }

    /**
     * Adds feedback without opening a native window over the real drop target.
     * @param hint unmanaged label
     */
    void installHint(Label hint) { getChildren().add(hint); }

    /**
     * Supplies a representative graphic for the drag image.
     * @return first selected entry
     */
    FileEntry selectedEntry() { return entries.getSelectionModel().getSelectedItems().getFirst(); }

    /** Opens the right-hand queue once when a batch is submitted. */
    void revealQueue() {
        if (!showQueue.isSelected()) showQueue.fire();
    }

    /**
     * Reloads affected directories without superseding a newer navigation.
     * @param sources captured original entries
     * @param destination selected destination, null for deletion
     * @param removal whether the operation may have removed the sources
     */
    void refreshAffected(List<FileLocation> sources, FileLocation destination, boolean removal) {
        if (closed || offline.isVisible()) return;
        if (pending != null) {
            if (destination != null && destination.target() == place.target()
                    || removal && sources.stream().anyMatch(file -> file.target() == place.target()))
                afterRead.add(() -> refreshAffected(sources, destination, removal));
            return;
        }
        var changed = new HashSet<FileLocation>();
        var trees = new HashSet<FileLocation>();
        if (destination != null) changed.add(destination);
        for (var file : sources) {
            if (removal) {
                changed.add(file.parent());
                trees.add(file);
                var branch = known.get(file.path());
                if (directory != null && affected(directory, Set.of(), Set.of(file))) {
                    var path = new ArrayDeque<FileLocation>();
                    for (var current = directory; !current.equals(file.parent()); current = current.parent())
                        path.push(current);
                    invalidate();
                    clearTree();
                    navigate(file.parent().path(), path);
                    return;
                }
                if (branch != null && branch.path.equals(file)) {
                    branch.setExpanded(false);
                    branch.evict();
                }
            }
            if (destination != null) {
                try {
                    trees.add(destination.child(file.name()));
                } catch (IllegalArgumentException invalid) {
                    // A rejected filename has no destination branch.
                }
            }
        }
        if (directory != null && affected(directory, changed, trees)) refresh();
        for (var node : List.copyOf(known.values())) {
            if (node.path.equals(directory) || !affected(node.path, changed, trees)) continue;
            node.loaded = false;
            if (node.isExpanded() || node.getChildren().isEmpty()) node.load();
        }
    }

    /**
     * Includes already expanded descendants of merged folders on the same connection.
     * @param folder visible or cached directory
     * @param changed direct parents
     * @param trees roots of changed subtrees
     * @return whether the cached directory is stale
     */
    private static boolean affected(FileLocation folder, Set<FileLocation> changed, Set<FileLocation> trees) {
        if (changed.contains(folder)) return true;
        for (var current = folder; ; current = current.parent()) {
            if (trees.contains(current)) return true;
            if (current.equals(current.parent())) return false;
        }
    }

    /**
     * Disambiguates identical paths in the drag preview.
     * @return current location label
     */
    String locationLabel() { return place.label(); }

    /** Cancels display requests and owned batches on actual close, never on a docking move. */
    @Override public void close() {
        closed = true;
        drag.stop();
        export.reset();
        commands.remove(this);
        invalidate();
        setRight(null);
    }
}
