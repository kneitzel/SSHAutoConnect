package de.kneitzel.ui;

import com.sun.javafx.scene.input.DragboardHelper;
import com.sun.javafx.tk.TKClipboard;
import javafx.scene.Node;
import javafx.scene.input.*;

import java.lang.reflect.Proxy;
import java.util.*;

import static javafx.scene.input.TransferMode.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises JavaFX drop dispatch without driving the user's real pointer or pasteboard. */
public final class NativeDrop {
    /** Test utility. */
    private NativeDrop() {}

    /**
     * Simulates the native receiver's event sequence, including an expired token and an aborted hover.
     * @param view source browser
     * @param target visible receiving node
     * @param internal true for an internal move, false for a file manager copy
     */
    public static void deliver(FilesView view, Node target, boolean internal) {
        var files = view.selection();
        var actions = view.getCommands();
        var source = new FileDrag.Source(view, files, view.volume(files.getFirst().parent()),
                () -> new DragModifiers(false, false), UUID.randomUUID().toString());
        var content = source.content();
        assertEquals(files.getFirst().path(), content.getFiles().getFirst().getAbsolutePath());
        assertTrue(FileDrag.image(view.selectedEntry(), files.size(), "").getWidth() > 25);
        var board = board(content);
        assertFalse(send(target, board, DragEvent.DRAG_OVER, MOVE).isAccepted());
        if (internal) {
            actions.drag = new FileDrag.Source(view, files, source.volume(),
                    () -> new DragModifiers(true, false), source.id());
            assertEquals(COPY, send(target, board, DragEvent.DRAG_OVER, MOVE).getAcceptedTransferMode());
            assertFalse(send(target, board, DragEvent.DRAG_DROPPED, MOVE).isDropCompleted());
            actions.drag = new FileDrag.Source(view, files, null,
                    () -> new DragModifiers(false, true), source.id());
            assertEquals(MOVE, send(target, board, DragEvent.DRAG_OVER, COPY).getAcceptedTransferMode());
            actions.drag = source;
        } else content.keySet().retainAll(Set.of(DataFormat.FILES));
        var mode = internal ? MOVE : COPY;
        var hint = target.getScene().lookup(".file-drop-hint");
        var over = send(target, board, DragEvent.DRAG_OVER, internal ? COPY : MOVE);
        assertEquals(mode, over.getAcceptedTransferMode());
        assertTrue(hint.isVisible());
        assertTrue(hint.isMouseTransparent());
        var browser = target.getScene().lookup("#browser");
        send(browser, board, DragEvent.DRAG_EXITED, mode);
        assertFalse(hint.isVisible());
        assertFalse(send(target, board, DragEvent.DRAG_DROPPED, mode).isDropCompleted());
        assertEquals(mode, send(target, board, DragEvent.DRAG_OVER, mode).getAcceptedTransferMode());
        assertTrue(send(target, board, DragEvent.DRAG_DROPPED, mode).isDropCompleted());
        if (internal) send(view, board, DragEvent.DRAG_DONE, mode);
        assertNull(actions.drag);
    }

    /**
     * Hovers over the picked header without accepting a drop on the tab strip.
     * @param header inactive file tab
     */
    public static void hover(Node header) {
        var files = new ClipboardContent();
        files.putFiles(List.of(new java.io.File("test.txt")));
        assertFalse(send(header, board(files), DragEvent.DRAG_OVER, COPY).isAccepted());
    }

    /**
     * Opens a passive browser inside a folder that another view will move.
     * @param source browser sharing the queue
     * @param directory current path
     * @return independently registered browser
     */
    public static FilesView observe(FilesView source, java.nio.file.Path directory) {
        var observer = new FilesView(source.getCommands(), List.of(new FilesView.Place("Observer", directory.toString(), null)),
                null, () -> {}, title -> {});
        new javafx.scene.Scene(observer, 660, 430);
        observer.applyCss();
        observer.layout();
        return observer;
    }

    /**
     * Checks the queue for reads of a source branch after it was removed.
     * @param source browser that initiated the move
     * @param removed original directory
     */
    public static void assertNoScan(FilesView source, java.nio.file.Path removed) {
        var rows = source.getCommands().getQueue().rows();
        assertFalse(rows.stream().anyMatch(row -> row.name().startsWith("List " + removed) && row.state().startsWith("Failed")), rows::toString);
    }

    /**
     * Fires a picked-node event with a deliberately unrelated screen position.
     * @param target selected recipient
     * @param board simulated dragboard
     * @param type event phase
     * @param mode system proposal or accepted mode
     * @return shared event state
     */
    private static DragEvent send(Node target, Dragboard board, javafx.event.EventType<DragEvent> type,
                                  TransferMode mode) {
        var event = new DragEvent(type, board, 5, 5, -800, -800, mode, null, null, new PickResult(target, 5, 5));
        target.fireEvent(event);
        return event;
    }

    /**
     * Supplies native file data and source modes through the JavaFX test peer.
     * @param content application drag data
     * @return read-only system dragboard fixture
     */
    private static Dragboard board(ClipboardContent content) {
        var peer = (TKClipboard) Proxy.newProxyInstance(TKClipboard.class.getClassLoader(),
                new Class<?>[]{TKClipboard.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getTransferModes" -> Set.of(COPY, MOVE);
                    case "hasContent" -> content.containsKey(args[0]);
                    case "getContent" -> content.get(args[0]);
                    default -> throw new AssertionError(method);
                });
        return DragboardHelper.createDragboard(peer);
    }
}
