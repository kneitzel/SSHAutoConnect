package de.kneitzel.ui;

import de.kneitzel.model.KvmEndpoint;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Edits a detached list of KVM devices in the profile editor. */
public final class KvmEndpointsForm extends VBox {
    /** Named device drafts displayed in saved order. */
    private final ListView<KvmEndpoint> endpoints;

    /**
     * Initializes a copy of the profile's devices for editing.
     *
     * @param values ordered KVM endpoints in the saved profile
     */
    public KvmEndpointsForm(List<KvmEndpoint> values) {
        super(8);
        endpoints = new ListView<>(FXCollections.observableArrayList(values));
        endpoints.setId("kvmEndpointList");
        endpoints.setAccessibleText("KVM endpoints");
        var add = new Button("Add KVM endpoint");
        var edit = new Button("Edit KVM endpoint");
        var remove = new Button("Remove KVM endpoint");
        var selection = endpoints.getSelectionModel().selectedItemProperty();
        add.setOnAction(event -> edit(null));
        edit.disableProperty().bind(selection.isNull());
        edit.setOnAction(event -> edit(selection.get()));
        remove.disableProperty().bind(selection.isNull());
        remove.setOnAction(event -> endpoints.getItems().remove(selection.get()));
        setVgrow(endpoints, Priority.ALWAYS);
        getChildren().addAll(endpoints, new HBox(8, add, edit, remove));
    }

    /**
     * Reads the current draft independently of the editor controls.
     *
     * @return edited device endpoints in list order
     */
    public List<KvmEndpoint> values() {
        return List.copyOf(endpoints.getItems());
    }

    /**
     * Edits one device and updates the list only after confirmation.
     *
     * @param existing original device entry, or null when adding
     */
    private void edit(KvmEndpoint existing) {
        Dialog<KvmEndpoint> dialog = new Dialog<>();
        dialog.initOwner(getScene().getWindow());
        dialog.setTitle(existing == null ? "Add KVM endpoint" : "Edit KVM endpoint");
        TextField name = new TextField(existing == null ? "" : existing.name());
        name.setId("kvmName");
        name.setAccessibleText("Endpoint name");
        TextField address = new TextField(existing == null ? "" : existing.url());
        address.setId("kvmUrl");
        address.setAccessibleText("Device address");
        address.setPromptText("http://device/");
        Label nameError = validationLabel("kvmNameValidation");
        Label addressError = validationLabel("kvmUrlValidation");
        var content = new VBox(7, new Label("Endpoint name"), name, nameError,
                new Label("Device address"), address, addressError);
        content.setPrefWidth(350);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var result = new AtomicReference<KvmEndpoint>();
        String id = existing == null ? UUID.randomUUID().toString() : existing.id();
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, event -> {
            nameError.setText("");
            addressError.setText("");
            String label = name.getText().strip();
            if (label.isBlank() || endpoints.getItems().stream()
                    .anyMatch(endpoint -> !endpoint.id().equals(id) && endpoint.name().equals(label))) {
                nameError.setText(label.isBlank() ? "Enter an endpoint name." : "An endpoint already uses that name.");
                name.requestFocus();
                event.consume();
                return;
            }
            try {
                result.set(new KvmEndpoint(id, label, address.getText()));
            } catch (IllegalArgumentException ex) {
                addressError.setText(ex.getMessage());
                address.requestFocus();
                event.consume();
            }
        });
        dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
        dialog.showAndWait().ifPresent(value -> {
            if (existing == null) endpoints.getItems().add(value);
            else endpoints.getItems().set(endpoints.getItems().indexOf(existing), value);
            endpoints.getSelectionModel().select(value);
        });
    }

    /**
     * Creates inline feedback beneath the invalid field.
     *
     * @param id UI identifier for tests and styling
     * @return feedback label with no layout space when empty
     */
    private static Label validationLabel(String id) {
        Label error = new Label();
        error.setId(id);
        error.setWrapText(true);
        error.visibleProperty().bind(error.textProperty().isNotEmpty());
        error.managedProperty().bind(error.visibleProperty());
        return error;
    }
}
