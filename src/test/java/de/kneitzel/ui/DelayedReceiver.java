package de.kneitzel.ui;

import java.awt.Frame;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.*;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Separate native receiver. Never opens an offered file until the sender confirms closure. */
public final class DelayedReceiver {
    /** No instances. */
    private DelayedReceiver() {}

    /**
     * Accepts one file on a reserved test display. The sender authorizes the specific path over stdin.
     * @param args unused
     * @throws Exception if the drop or independent read fails
     */
    public static void main(String[] args) throws Exception {
        var path = new CompletableFuture<File>();
        var frame = new Frame("Delayed receiver");
        try {
            frame.setBounds(1020, 100, 330, 400);
            new DropTarget(frame, DnDConstants.ACTION_COPY, new DropTargetAdapter() {
                /** {@inheritDoc} */
                @Override public void drop(DropTargetDropEvent event) {
                    try {
                        event.acceptDrop(DnDConstants.ACTION_COPY);
                        var files = (List<?>) event.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                        var file = (File) files.getFirst();
                        event.dropComplete(true);
                        path.complete(file);
                    } catch (Exception failure) {
                        path.completeExceptionally(failure);
                    }
                }
            });
            frame.setAlwaysOnTop(true);
            frame.setVisible(true);
            System.out.println("ready");
            var file = path.get(20, TimeUnit.SECONDS);
            System.out.println(file);
            if (!file.toString().equals(new java.io.BufferedReader(new java.io.InputStreamReader(System.in)).readLine())) throw new IllegalStateException("Unexpected file");
            System.out.println(java.util.HexFormat.of().formatHex(Files.readAllBytes(file.toPath())));
        } finally {
            frame.dispose();
        }
    }
}
