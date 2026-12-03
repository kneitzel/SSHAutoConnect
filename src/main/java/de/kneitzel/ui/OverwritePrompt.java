package de.kneitzel.ui;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.stage.Modality;
import javafx.util.Duration;

import java.util.function.BooleanSupplier;

/** One overwrite dialog owned by the view that submitted a batch. */
public final class OverwritePrompt {
    /** Current confirmation dialog, if one is visible. */
    private Alert alert;

    /** Whether cancellation has withdrawn this batch's future prompts. */
    private boolean dismissed;

    /** Creates the confirmation state for a single transfer batch. */
    public OverwritePrompt() {}

    /**
     * Asks for approval independently of the view's current docking window.
     *
     * @param destination file that would be replaced
     * @param available whether the submitting connection can still transfer the file
     * @return whether the operator approved replacement
     */
    public boolean confirm(String destination, BooleanSupplier available) {
        if (dismissed || !available.getAsBoolean()) return false;
        alert = new Alert(Alert.AlertType.CONFIRMATION, destination, ButtonType.YES, ButtonType.NO);
        alert.initModality(Modality.NONE);
        alert.setTitle("Overwrite file?");
        alert.setHeaderText("Replace the existing destination?");
        var check =
                new Timeline(
                        new KeyFrame(
                                Duration.millis(250),
                                event -> {
                                    if (!available.getAsBoolean()) dismiss();
                                }));
        check.setCycleCount(Timeline.INDEFINITE);
        check.play();
        try {
            return alert.showAndWait().orElse(ButtonType.NO) == ButtonType.YES
                    && !dismissed
                    && available.getAsBoolean();
        } finally {
            check.stop();
            alert = null;
        }
    }

    /** Dismisses a pending decision and prevents more prompts for this batch. */
    public void dismiss() {
        dismissed = true;
        if (alert != null) {
            alert.setResult(ButtonType.NO);
            alert.close();
        }
    }
}
