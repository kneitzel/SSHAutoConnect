package de.kneitzel.ui;

import de.kneitzel.SshConfig;
import de.kneitzel.config.Configurations;
import de.kneitzel.model.AppConfig;
import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.model.DesktopProtocol;
import de.kneitzel.model.RdpKeyboardLayout;
import de.neitzel.fx.injection.NeitzelViewDependencies;
import de.neitzel.fx.view.ViewLoader;
import de.neitzel.fx.view.ViewModelContext;
import de.neitzel.injection.ApplicationContext;

import javafx.beans.value.ObservableBooleanValue;
import javafx.collections.FXCollections;
import javafx.scene.control.*;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.List;
import java.util.Set;

/** Edits a profile's desktop endpoint list without mutating its saved configuration. */
public final class DesktopEndpointsForm extends VBox {
    /** Supplies view dependencies for ordinary bound endpoint forms. */
    private static final NeitzelViewDependencies DEPENDENCIES =
            new NeitzelViewDependencies(new ApplicationContext("de.kneitzel.ui"), Set.of());
    /** Whether the parent profile draft has an enabled SSH target. */
    private final ObservableBooleanValue sshEnabled;
    /** Target used to resolve endpoint routes in this draft. */
    private final SshConfig sshTarget;
    /** Ordered endpoints in the detached profile draft. */
    private final ListView<DesktopEndpoint> endpoints;
    /** Rule sets made available by the application settings. */
    private final AppConfig config;

    /**
     * Creates an editor for a detached copy of the endpoint list.
     *
     * @param values immutable settings belonging to the current profile
     * @param sshTarget SSH target reserved for the profile draft
     * @param sshEnabled whether routing through the reserved target is available
     * @param config rule-set selection and default to show in the editor
     */
    public DesktopEndpointsForm(List<DesktopEndpoint> values, SshConfig sshTarget,
                                ObservableBooleanValue sshEnabled, AppConfig config) {
        super(8);
        this.sshTarget = sshTarget;
        this.sshEnabled = sshEnabled;
        this.config = config;
        endpoints = new ListView<>(FXCollections.observableArrayList(values));
        endpoints.setId("desktopEndpointList");
        endpoints.setAccessibleText("Remote desktop endpoints");
        Button rdp = new Button("Add RDP");
        rdp.setOnAction(event -> edit(DesktopProtocol.RDP, null));
        Button vnc = new Button("Add VNC");
        vnc.disableProperty().bind(javafx.beans.binding.Bindings.not(sshEnabled));
        vnc.setOnAction(event -> edit(DesktopProtocol.VNC, null));
        Button edit = new Button("Edit endpoint");
        Button remove = new Button("Remove endpoint");
        var selection = endpoints.getSelectionModel().selectedItemProperty();
        edit.disableProperty().bind(selection.isNull());
        edit.setOnAction(event -> edit(selection.get().protocol(), selection.get()));
        remove.disableProperty().bind(selection.isNull());
        remove.setOnAction(event -> endpoints.getItems().remove(selection.get()));
        setVgrow(endpoints, Priority.ALWAYS);
        getChildren().addAll(endpoints, new HBox(8, rdp, vnc, edit, remove));
    }

    /**
     * Captures the current endpoint draft list.
     * @return an immutable copy of the edited endpoints in display order
     */
    public List<DesktopEndpoint> values() {
        return List.copyOf(endpoints.getItems());
    }

    /**
     * Opens a bound endpoint draft and applies it to the list only on confirmation.
     *
     * @param protocol desktop protocol being configured
     * @param saved endpoint to edit, or null when adding an endpoint
     */
    private void edit(DesktopProtocol protocol, DesktopEndpoint saved) {
        var draft = new DesktopEndpointDraft(protocol, saved);
        try (var context = new ViewModelContext();
                var view = ViewLoader.loadWithDependencies(
                        DesktopEndpointsForm.class.getResource("DesktopEndpointForm.fxml"),
                        draft, DEPENDENCIES, context)) {
            var root = view.getRoot();
            var rdpFields = root.lookup("#rdpFields");
            rdpFields.setVisible(protocol == DesktopProtocol.RDP);
            rdpFields.setManaged(rdpFields.isVisible());
            @SuppressWarnings("unchecked")
            var keyboardLayout = (ComboBox<RdpKeyboardLayout>) root.lookup("#rdpKeyboardLayout");
            keyboardLayout.getItems().setAll(RdpKeyboardLayout.values());
            keyboardLayout.setValue(saved == null ? RdpKeyboardLayout.LEGACY : saved.keyboardLayout());
            root.lookup("#desktopViaSsh").setDisable(protocol == DesktopProtocol.VNC);
            var keyboardRules = KeyboardRulesPane.connectionPicker(config, saved == null ? null : saved.keyboardRuleSetId());
            ((VBox) root.lookup("#desktopKeyboardRules")).getChildren().add(keyboardRules);
            var validation = (Label) root.lookup("#desktopValidation");
            var dialog = new Dialog<DesktopEndpoint>();
            Window owner = getScene().getWindow();
            dialog.initOwner(owner);
            dialog.setTitle((saved == null ? "Add " : "Edit ") + protocol + " endpoint");
            dialog.getDialogPane().setContent(root);
            dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            var accept = dialog.getDialogPane().lookupButton(ButtonType.OK);
            accept.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                try {
                    validate(draft, saved, keyboardRules.selectedId());
                } catch (IllegalArgumentException e) {
                    validation.setText(e.getMessage());
                    event.consume();
                }
            });
            dialog.setResultConverter(button ->
                    button == ButtonType.OK ? draft.endpoint(sshEnabled.get() ? sshTarget.getId() : null)
                            .withKeyboardRuleSetId(keyboardRules.selectedId()) : null);
            dialog.showAndWait().ifPresent(result -> {
                if (saved == null) endpoints.getItems().add(result);
                else endpoints.getItems().set(endpoints.getItems().indexOf(saved), result);
                endpoints.getSelectionModel().select(result);
            });
        }
    }

    /**
     * Checks editor values and name uniqueness against the parent draft.
     *
     * @param draft endpoint currently being edited
     * @param saved previous value to exclude from the name check
     * @param keyboardRuleSetId rule-set preference selected in the editor
     */
    private void validate(DesktopEndpointDraft draft, DesktopEndpoint saved, String keyboardRuleSetId) {
        SshConfig target = sshEnabled.get() ? sshTarget : null;
        DesktopEndpoint value = draft.endpoint(target == null ? null : target.getId());
        Configurations.validateDesktopEndpoint(value, target);
        KeyboardRulesPane.validateDestination(config.resolveKeyboardRules(keyboardRuleSetId),
                KeyboardRulePreview.desktop(value.name(), value));
        if (endpoints.getItems().stream().anyMatch(existing ->
                existing != saved && existing.name().equals(value.name())))
            throw new IllegalArgumentException("An endpoint named " + value.name() + " already exists");
    }
}
