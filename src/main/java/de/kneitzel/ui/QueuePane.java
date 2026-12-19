package de.kneitzel.ui;

import de.kneitzel.runtime.FileQueue;
import javafx.animation.*;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;

/** A hideable, shared queue inspector. Polls only while attached to a scene. */
public final class QueuePane extends VBox {
    /** Jobs in admission order with recent history below. */
    private final ListView<FileQueue.Row> jobs = new ListView<>();

    /**
     * Builds a live queue inspector.
     * @param queue application admission controller
     * @param hide removes this inspector
     */
    public QueuePane(FileQueue queue, Runnable hide) {
        var close = new Button("Hide");
        close.setOnAction(e -> hide.run());
        var stop = new Button("Cancel batch");
        stop.disableProperty().bind(jobs.getSelectionModel().selectedItemProperty()
                .map(row -> row.cancel() == null).orElse(true));
        stop.setOnAction(e -> {
            var row = jobs.getSelectionModel().getSelectedItem();
            if (row != null && row.cancel() != null) row.cancel().run();
        });
        jobs.setId("transfers");
        jobs.setPlaceholder(new Label("No transfers"));
        jobs.setCellFactory(list -> new ListCell<>() {
            @Override protected void updateItem(FileQueue.Row row, boolean empty) {
                super.updateItem(row, empty);
                setText(empty ? null : row.toString());
                setTooltip(empty ? null : new Tooltip(row.toString()));
            }
        });
        setPrefWidth(260);
        setMinWidth(120);
        parentProperty().addListener((o, previous, parent) -> {
            prefWidthProperty().unbind();
            if (parent instanceof Region region)
                prefWidthProperty().bind(javafx.beans.binding.Bindings.min(280, region.widthProperty().multiply(.32)));
        });
        setPadding(new Insets(8));
        setSpacing(8);
        getChildren().addAll(new HBox(8, new Label("File queue"), close), jobs, stop);
        VBox.setVgrow(jobs, Priority.ALWAYS);
        var timer = new Timeline(new KeyFrame(Duration.millis(250), e -> refresh(queue)));
        timer.setCycleCount(Animation.INDEFINITE);
        sceneProperty().addListener((o, before, scene) -> {
            if (scene == null) timer.stop();
            else {
                refresh(queue);
                timer.play();
            }
        });
    }

    /**
     * Preserves selection by job identity when the queue changes.
     * @param queue application admission controller
     */
    private void refresh(FileQueue queue) {
        var rows = queue.rows();
        if (rows.equals(jobs.getItems())) return;
        var selected = jobs.getSelectionModel().getSelectedItem();
        var items = jobs.getItems();
        boolean progressOnly = rows.size() == items.size();
        for (int i = 0; progressOnly && i < rows.size(); i++)
            progressOnly = rows.get(i).id() == items.get(i).id();
        if (progressOnly) {
            for (int i = 0; i < rows.size(); i++)
                if (!rows.get(i).equals(items.get(i))) items.set(i, rows.get(i));
        } else items.setAll(rows);
        jobs.getSelectionModel().clearSelection();
        if (selected != null) rows.stream().filter(row -> row.id() == selected.id())
                .findFirst().ifPresent(jobs.getSelectionModel()::select);
    }
}
