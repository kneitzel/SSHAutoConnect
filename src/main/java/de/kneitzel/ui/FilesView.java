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
    /** Last successful listing, including local volume information. */
    private DirectoryListing shown;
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
     * @param queue application file scheduler
     * @param choices current locations
     * @param initial preferred connection or null locally
     * @param newWindow opens another independent view
     * @param title receives tab titles
     */
    public FilesView(FileQueue queue, List<Place> choices, TargetCoordinator initial,
                     Runnable newWindow, Consumer<String> title) {
        this.queue = queue;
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
        updating = true;
        locations.setValue(place);
        updating = false;
        directory = null;
        shown = null;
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
        if (closed || offline.isVisible()) return;
        if (pending != null) pending.cancel();
        message.setText("Loading…");
        var request = read(path);
        pending = request;
        request.completion().whenComplete((listing, error) -> Platform.runLater(() -> {
            if (!requests.remove(request) || pending != request) return;
            pending = null;
            if (error != null) {
                message.setText(Fx.message(error));
                return;
            }
            shown = request;
            directory = listing.path().isEmpty() ? null : new FileLocation(place.target(), listing.path());
            lastAddress = directory == null ? null : directory.path();
            address.setText(directory == null ? "Computer" : listing.path());
            title.accept(place.label() + (directory == null ? "" : " · " + shortName(directory)));
            entries.getSelectionModel().clearSelection();
            entries.getItems().setAll(listing.entries().stream().sorted(Comparator.comparing(FileEntry::directory)
                    .reversed().thenComparing(FileEntry::name, String.CASE_INSENSITIVE_ORDER)).toList());
            entries.scrollTo(0);
            changeView();
            updateTree(listing);
            message.setText(entries.getItems().size() + " items");
        }));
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
                if (!expanded || updating || loaded || loading != null) return;
                var request = read(path.path());
                loading = request;
                request.completion().whenComplete((listing, error) -> Platform.runLater(() -> {
                    if (!requests.remove(request) || loading != request) return;
                    loading = null;
                    if (error == null) fill(listing);
                    else {
                        setExpanded(false);
                        message.setText(Fx.message(error));
                    }
                }));
            });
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
            known.remove(path.path());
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
            HBox.setHgrow(name, Priority.ALWAYS);
            var size = new Label(item.regular() ? String.format("%,d B", item.size()) : "");
            var date = new Label(item.modified() == null ? "" : DATE.format(item.modified()));
            var row = new HBox(12, name, size, date);
            row.setAlignment(Pos.CENTER_LEFT);
            row.prefWidthProperty().bind(entries.widthProperty().subtract(45));
            setGraphic(row);
        }
    }

    /** Stops display requests on actual close, never on a docking move. */
    @Override public void close() {
        closed = true;
        invalidate();
        setRight(null);
    }
}
