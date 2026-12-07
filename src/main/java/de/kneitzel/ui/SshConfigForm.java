package de.kneitzel.ui;

import de.kneitzel.*;
import de.kneitzel.config.Configurations;
import de.kneitzel.model.*;
import de.kneitzel.security.Credentials;
import de.neitzel.fx.injection.NeitzelViewDependencies;
import de.neitzel.fx.view.*;
import de.neitzel.injection.ApplicationContext;

import jakarta.inject.Singleton;
import lombok.Getter;

import javafx.beans.property.*;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.util.*;
import java.util.function.Consumer;

/** A real NeitzelLib FXML Component. Its presentation model is assigned exactly once. */
@Singleton
public class SshConfigForm extends VBox implements HasViewModel {

    /** Creates an instance of {@code SshConfigForm}. */
    public SshConfigForm() {}

    /** Observable model reference used by the FXML component. */
    private final ObjectProperty<Object> boundModel = new SimpleObjectProperty<>(this, "model");
    /** Bindings shared between the model properties and editor controls. */
    private ViewModel viewModel;
    /** Detached target configuration being edited. */
    private SshConfig working;
    /** Saved draft signature used to detect unsaved edits. */
    private String baseline;
    /** Password entry for the current draft. */
    @FXML private PasswordField password;
    /** Private-key passphrase entry for the current draft. */
    @FXML private PasswordField passphrase;
    /** Display backend selector populated from the supported modes. */
    @FXML private ComboBox<X11Mode> x11Mode;
    /** Switch for OpenSSH-equivalent X11 forwarding on ordinary terminal connections. */
    @FXML private ComboBox<X11ForwardingMode> x11Forwarding;
    /** Layout selector for the integrated display. */
    @FXML private ComboBox<X11KeyboardLayout> x11KeyboardLayout;
    /** Area shared by SSH settings and any profile-level settings tabs. */
    @FXML @Getter private TabPane settingsTabs;
    /** Ordered local forwardings displayed in the editor. */
    @FXML private ListView<PortMapping> mappings;
    /** Named commands displayed in the editor. */
    @FXML private ListView<NamedCommand> commands;
    /** Ordered lifecycle assignments scoped to the SSH session. */
    @FXML private ListView<CommandAssignment> sessionEvents;

    /**
     * Exposes the observable draft model to the component binding layer.
     *
     * @return property containing the bound draft model
     */
    public ObjectProperty<Object> modelProperty() {
        return boundModel;
    }

    /**
     * Reads the model bound to the component.
     *
     * @return currently bound model
     */
    public Object getModel() {
        return boundModel.get();
    }

    /**
     * Assigns the model used by the component's bindings.
     *
     * @param value draft to bind to this component
     */
    public void setModel(Object value) {
        if (boundModel.get() != null && boundModel.get() != value)
            throw new IllegalStateException("Component model cannot be replaced");
        boundModel.set(value);
    }

    /** Lists the available X11 display backends and virtual keyboard layouts. */
    @FXML private void initialize() {
        x11Mode.getItems().setAll(X11Mode.values());
        x11Forwarding.getItems().setAll(X11ForwardingMode.values());
        x11KeyboardLayout.getItems().setAll(X11KeyboardLayout.values());
    }

    @Override
    public void setViewModel(ViewModel value) {
        viewModel = value;
    }

    /**
     * Loads a configured form from its FXML resource.
     *
     * @return loaded FXML component
     */
    public static SshConfigForm create() {
        TargetDraft draft = new TargetDraft();
        var loaded =
                ViewLoader.loadWithDependencies(
                        SshConfigForm.class.getResource("EditorShell.fxml"),
                        draft,
                        new NeitzelViewDependencies(new ApplicationContext("de.kneitzel.ui"),
                                java.util.Set.of(SshConfigForm.class)),
                        new ViewModelContext());
        VBox shell = (VBox) loaded.getRoot();
        SshConfigForm form = (SshConfigForm) shell.getChildren().getFirst();
        shell.getChildren().clear();
        form.setModel(draft);
        return form;
    }

    /**
     * Populates the editor with a detached draft and initial credentials.
     *
     * @param profileName display label of the profile
     * @param config configuration document or target settings to use
     * @param credentials session authentication material
     */
    public void load(String profileName, SshConfig config, Credentials credentials) {
        working = Configurations.copy(config, SshConfig.class);
        set("profileName", profileName);
        set("name", config.getName());
        set("hostname", config.getHostname());
        set("port", Integer.toString(config.getPort()));
        set("username", config.getUsername());
        set("privateKeyPath", config.getPrivateKeyPath());
        set("xtermCommand", config.getXtermCommand());
        set("x11Display", Objects.toString(config.getX11Display(), ""));
        set("xauthPath", Objects.toString(config.getXauthPath(), ""));
        set("trustedX11", config.isTrustedX11());
        set("x11Mode", config.getX11Mode());
        set("x11Forwarding", config.getX11Forwarding());
        set("allowPrivateX11", config.isAllowPrivateX11());
        set("rootlessX11", config.isRootlessX11());
        set("x11KeyboardLayout", config.getX11KeyboardLayout());
        set("uploadDirectory", config.getUploadDirectory());
        set("autoConnect", config.isAutoConnect());
        set("saveCredentials", config.isSaveCredentials());
        password.setText(credentials.password());
        passphrase.setText(credentials.passphrase());
        refresh();
        baseline = signature();
    }

    /**
     * Writes an editor value through its view-model property.
     *
     * @param name bound draft property to update
     * @param value new value assigned to the named view-model property
     */
    @SuppressWarnings("unchecked")
    private void set(String name, Object value) {
        ((javafx.beans.property.Property<Object>) (Object) viewModel.property(name))
                .setValue(value);
    }

    /**
     * Reads the trimmed profile name entered in the editor.
     *
     * @return trimmed profile name
     */
    public String profileName() {
        return ((TargetDraft) getModel()).getProfileName().strip();
    }

    /**
     * Converts editor values into a detached target configuration.
     *
     * @return target settings represented by the draft
     */
    public SshConfig value() {
        TargetDraft d = (TargetDraft) getModel();
        SshConfig result = Configurations.copy(working, SshConfig.class);
        result.setName(d.getName());
        result.setHostname(d.getHostname().strip());
        result.setPort(Integer.parseInt(d.getPort().strip()));
        result.setUsername(d.getUsername().strip());
        result.setPrivateKeyPath(d.getPrivateKeyPath());
        result.setXtermCommand(d.getXtermCommand());
        result.setX11Display(d.getX11Display().strip());
        result.setXauthPath(d.getXauthPath().strip());
        result.setTrustedX11(d.isTrustedX11());
        result.setX11Mode(d.getX11Mode());
        result.setX11Forwarding(d.getX11Forwarding());
        result.setAllowPrivateX11(d.isAllowPrivateX11());
        result.setRootlessX11(d.isRootlessX11());
        result.setX11KeyboardLayout(d.getX11KeyboardLayout());
        result.setUploadDirectory(d.getUploadDirectory());
        result.setAutoConnect(d.isAutoConnect());
        result.setSaveCredentials(d.isSaveCredentials());
        return result;
    }

    /**
     * Reads the two transient credential fields.
     *
     * @return credentials entered in the form
     */
    public Credentials credentials() {
        return new Credentials(password.getText(), passphrase.getText());
    }

    /**
     * Compares current editor values with their saved signature.
     *
     * @return whether the draft differs from the saved baseline
     */
    public boolean dirty() {
        return !Objects.equals(baseline, signature());
    }

    /** Records the current form values as the saved baseline. */
    public void markSaved() {
        baseline = signature();
    }

    /** Empties both credential controls when releasing the form. */
    public void clearSecrets() {
        password.clear();
        passphrase.clear();
        baseline = null;
    }

    /**
     * Computes the snapshot used to detect edits since loading or saving.
     *
     * @return comparable representation of current draft values
     */
    private String signature() {
        return new com.google.gson.Gson().toJson(getModel())
                + new com.google.gson.Gson().toJson(working)
                + "|"
                + password.getText()
                + "|"
                + passphrase.getText();
    }

    /** Refreshes the editable lists from the current target draft. */
    private void refresh() {
        mappings.getItems().setAll(working.getPortMappings());
        commands.getItems().setAll(working.getCommands());
        sessionEvents.getItems().setAll(working.getAssignments());
        renderAssignments(sessionEvents);
    }

    /** Opens the dialog for a new local forwarding. */
    @FXML
    private void addMapping() {
        mappingDialog(
                new PortMapping(),
                m -> {
                    working.getPortMappings().add(m);
                    refresh();
                });
    }

    /** Edits the currently selected forwarding in a dialog. */
    @FXML
    private void editMapping() {
        PortMapping m = mappings.getSelectionModel().getSelectedItem();
        if (m != null)
            mappingDialog(
                    Configurations.copy(m, PortMapping.class),
                    value -> {
                        int i = working.getPortMappings().indexOf(m);
                        working.getPortMappings().set(i, value);
                        refresh();
                    });
    }

    /** Removes the selected forwarding from the draft. */
    @FXML
    private void removeMapping() {
        PortMapping m = mappings.getSelectionModel().getSelectedItem();
        if (m != null) {
            working.getPortMappings().remove(m);
            refresh();
        }
    }

    /**
     * Validates forwarding settings before passing them to the save action.
     *
     * @param mapping local forwarding rule
     * @param save action receiving the confirmed editor value
     */
    private void mappingDialog(PortMapping mapping, Consumer<PortMapping> save) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Forwarding");
        TextField local = new TextField("" + mapping.getLocalPort()),
                remote = new TextField("" + mapping.getRemotePort());
        ListView<CommandAssignment> events = new ListView<>();
        events.getItems().setAll(mapping.getAssignments());
        events.setPrefHeight(160);
        renderAssignments(events);
        Button add = new Button("Assign event"), remove = new Button("Remove assignment");
        add.setOnAction(
                e ->
                        assignment(
                                false,
                                a -> {
                                    mapping.getAssignments().add(a);
                                    events.getItems().setAll(mapping.getAssignments());
                                }));
        remove.setOnAction(
                e -> {
                    mapping.getAssignments().remove(events.getSelectionModel().getSelectedItem());
                    events.getItems().setAll(mapping.getAssignments());
                });
        Button up = new Button("Move up"), down = new Button("Move down");
        up.setOnAction(e -> move(mapping.getAssignments(), events, -1));
        down.setOnAction(e -> move(mapping.getAssignments(), events, 1));
        dialog.getDialogPane()
                .setContent(
                        new VBox(
                                8,
                                new Label("Local port (loopback only)"),
                                local,
                                new Label("Remote localhost port"),
                                remote,
                                new Label("Events — execution order"),
                                events,
                                new HBox(6, add, remove, up, down)));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane()
                .lookupButton(ButtonType.OK)
                .addEventFilter(
                        javafx.event.ActionEvent.ACTION,
                        e -> {
                            try {
                                int l = Integer.parseInt(local.getText()),
                                        r = Integer.parseInt(remote.getText());
                                if (l < 1 || l > 65535 || r < 1 || r > 65535)
                                    throw new IllegalArgumentException();
                                mapping.setLocalPort(l);
                                mapping.setRemotePort(r);
                            } catch (Exception x) {
                                e.consume();
                                Fx.error("Ports must be 1–65535");
                            }
                        });
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) save.accept(mapping);
    }

    /** Opens the dialog for a new named command. */
    @FXML
    private void addCommand() {
        commandDialog(
                new NamedCommand(),
                c -> {
                    working.getCommands().add(c);
                    refresh();
                });
    }

    /** Opens the editor for the selected named command. */
    @FXML
    private void editCommand() {
        NamedCommand c = commands.getSelectionModel().getSelectedItem();
        if (c != null)
            commandDialog(
                    Configurations.copy(c, NamedCommand.class),
                    value -> {
                        working.getCommands().set(working.getCommands().indexOf(c), value);
                        refresh();
                    });
    }

    /** Removes the selected named command and handles its assignments. */
    @FXML
    private void removeCommand() {
        NamedCommand c = commands.getSelectionModel().getSelectedItem();
        if (c == null) return;
        boolean used =
                working.getAssignments().stream().anyMatch(a -> a.getCommandId().equals(c.getId()))
                        || working.getPortMappings().stream()
                                .flatMap(m -> m.getAssignments().stream())
                                .anyMatch(a -> a.getCommandId().equals(c.getId()));
        if (used) {
            Fx.error("Remove this command's event assignments first");
            return;
        }
        working.getCommands().remove(c);
        refresh();
    }

    /**
     * Edits command text, display name and execution timeout.
     *
     * @param command named command to edit or execute
     * @param save action receiving the confirmed editor value
     */
    private void commandDialog(NamedCommand command, Consumer<NamedCommand> save) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Named remote command");
        TextField name = new TextField(command.getName()),
                timeout = new TextField("" + command.getTimeoutSeconds());
        TextArea text = new TextArea(command.getCommand());
        text.setPrefRowCount(6);
        dialog.getDialogPane()
                .setContent(
                        new VBox(
                                8,
                                new Label("Name"),
                                name,
                                new Label("Remote shell command (non-interactive)"),
                                text,
                                new Label("Timeout seconds"),
                                timeout));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane()
                .lookupButton(ButtonType.OK)
                .addEventFilter(
                        javafx.event.ActionEvent.ACTION,
                        e -> {
                            try {
                                int seconds = Integer.parseInt(timeout.getText());
                                if (name.getText().isBlank()
                                        || text.getText().isBlank()
                                        || seconds < 1
                                        || seconds > 3600) throw new IllegalArgumentException();
                                command.setName(name.getText().strip());
                                command.setCommand(text.getText());
                                command.setTimeoutSeconds(seconds);
                            } catch (Exception x) {
                                e.consume();
                                Fx.error("Provide a name, command and timeout of 1–3600 seconds");
                            }
                        });
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) save.accept(command);
    }

    /**
     * Selects a command and a lifecycle event for an assignment.
     *
     * @param session true to offer SSH-session events, false to offer forwarding events
     * @param save action receiving the confirmed editor value
     */
    private void assignment(boolean session, Consumer<CommandAssignment> save) {
        if (working.getCommands().isEmpty()) {
            Fx.error("Create a named command first");
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Optional event assignment");
        ComboBox<NamedCommand> command = new ComboBox<>();
        command.getItems().setAll(working.getCommands());
        command.getSelectionModel().selectFirst();
        ComboBox<CommandEvent> event = new ComboBox<>();
        event.getItems()
                .setAll(
                        Arrays.stream(CommandEvent.values())
                                .filter(v -> v.sessionEvent() == session)
                                .toList());
        event.getSelectionModel().selectFirst();
        CheckBox required = new CheckBox("Required (cleanup still cannot veto disconnect)");
        dialog.getDialogPane()
                .setContent(
                        new VBox(
                                8,
                                new Label("Command"),
                                command,
                                new Label("Event"),
                                event,
                                required));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            CommandAssignment a =
                    new CommandAssignment(command.getValue().getId(), event.getValue());
            a.setRequired(required.isSelected());
            save.accept(a);
        }
    }

    /** Appends a command assignment to the session event list. */
    @FXML
    private void addSessionEvent() {
        assignment(
                true,
                a -> {
                    working.getAssignments().add(a);
                    refresh();
                });
    }

    /** Removes the selected session assignment. */
    @FXML
    private void removeSessionEvent() {
        working.getAssignments().remove(sessionEvents.getSelectionModel().getSelectedItem());
        refresh();
    }

    /** Moves the selected session assignment earlier in execution order. */
    @FXML
    private void sessionUp() {
        move(working.getAssignments(), sessionEvents, -1);
    }

    /** Moves the selected session assignment later in execution order. */
    @FXML
    private void sessionDown() {
        move(working.getAssignments(), sessionEvents, 1);
    }

    /**
     * Moves a selected item by one position within the backing order.
     *
     * @param <T> value type carried by the operation
     * @param values ordered values used by the operation
     * @param view loaded desktop view
     * @param direction offset in the assignment order
     */
    private <T> void move(List<T> values, ListView<T> view, int direction) {
        int i = view.getSelectionModel().getSelectedIndex();
        int j = i + direction;
        if (i >= 0 && j >= 0 && j < values.size()) {
            Collections.swap(values, i, j);
            view.getItems().setAll(values);
            view.getSelectionModel().select(j);
        }
    }

    /**
     * Creates the display text for an ordered list of assignments.
     *
     * @param list list whose cells display the assigned command and event
     */
    private void renderAssignments(ListView<CommandAssignment> list) {
        list.setCellFactory(
                v ->
                        new ListCell<>() {
                            @Override
                            protected void updateItem(CommandAssignment a, boolean empty) {
                                super.updateItem(a, empty);
                                setText(
                                        empty || a == null
                                                ? null
                                                : a.getEvent()
                                                        + ": "
                                                        + working.getCommands().stream()
                                                                .filter(
                                                                        c ->
                                                                                c.getId()
                                                                                        .equals(
                                                                                                a
                                                                                                        .getCommandId()))
                                                                .map(NamedCommand::getName)
                                                                .findFirst()
                                                                .orElse("Missing command")
                                                        + (a.isRequired()
                                                                ? " [required]"
                                                                : " [best effort]"));
                            }
                        });
    }
}
