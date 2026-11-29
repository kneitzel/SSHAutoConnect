package de.kneitzel.ui;

import javafx.application.Platform;
import javafx.scene.control.*;

import java.util.concurrent.*;
import java.util.function.Supplier;

/** FX-thread invocation and application dialog utilities. */
public final class Fx {
    /**
     * Executes a callable on the FX thread and waits for its result.
     *
     * @param <T> value type carried by the operation
     * @param task callable to execute on the application thread
     * @return result produced by the callable
     */
    public static <T> T call(Supplier<T> task) {
        if (Platform.isFxApplicationThread()) return task.get();
        CompletableFuture<T> result = new CompletableFuture<>();
        Platform.runLater(
                () -> {
                    try {
                        result.complete(task.get());
                    } catch (Throwable e) {
                        result.completeExceptionally(e);
                    }
                });
        try {
            return result.get(5, TimeUnit.MINUTES);
        } catch (Exception e) {
            throw new CompletionException(e);
        }
    }

    /**
     * Shows a confirmation dialog and reports the user's choice.
     *
     * @param title title displayed in the window
     * @param message diagnostic or progress text shown to the operator
     * @return whether the operator confirmed
     */
    public static boolean confirm(String title, String message) {
        return call(
                () -> {
                    Alert a =
                            new Alert(
                                    Alert.AlertType.CONFIRMATION,
                                    message,
                                    ButtonType.YES,
                                    ButtonType.NO);
                    a.setTitle(title);
                    a.setHeaderText(null);
                    return a.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
                });
    }

    /**
     * Shows an error message to the operator.
     *
     * @param message diagnostic or progress text shown to the operator
     */
    public static void error(String message) {
        Platform.runLater(
                () -> {
                    Alert a = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK);
                    a.setHeaderText("SSH Auto Connect");
                    a.show();
                });
    }

    /**
     * Extracts a diagnostic for display in a dialog.
     *
     * @param e exception to describe
     * @return message suitable for the error dialog
     */
    public static String message(Throwable e) {
        while (e.getCause() != null
                && (e instanceof CompletionException || e instanceof ExecutionException))
            e = e.getCause();
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /** Restricts construction of the FX utility. */
    private Fx() {}
}
