package de.kneitzel.ui;

import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardRuleSet;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Edits a detached set of exact keyboard replacements with destination-specific output choices. */
final class KeyboardRuleDialog {
    /** Prevents construction of this dialog factory. */
    private KeyboardRuleDialog() {}

    /**
     * Opens a draft set; closing it without confirmation discards all changes.
     *
     * @param owner owner of the modal dialog
     * @param existing original set, or null when creating
     * @param otherSets sets available for checking name uniqueness
     * @param destinations preview contexts available to the rule editor
     * @return the confirmed set, if any
     */
    static Optional<KeyboardRuleSet> show(Window owner, KeyboardRuleSet existing,
                                          List<KeyboardRuleSet> otherSets,
                                          List<KeyboardRulePreview.Destination> destinations) {
        Dialog<KeyboardRuleSet> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(existing == null ? "Add keyboard rule set" : "Edit keyboard rule set");
        TextField name = new TextField(existing == null ? "" : existing.name());
        name.setAccessibleText("Rule set name");
        Button add = new Button("Add rule");
        Button edit = new Button("Edit rule");
        Button remove = new Button("Remove rule");
        ListView<KeyboardRule> rules = new ListView<>(FXCollections.observableArrayList(
                existing == null ? List.of() : existing.rules()));
        rules.setPrefHeight(155);
        ComboBox<KeyboardRulePreview.Destination> preview = new ComboBox<>(
                FXCollections.observableArrayList(destinations));
        preview.setAccessibleText("Preview destination");
        preview.getSelectionModel().selectFirst();
        rules.setCellFactory(list -> new ListCell<>() {
            /** {@inheritDoc} */
            @Override
            protected void updateItem(KeyboardRule rule, boolean empty) {
                super.updateItem(rule, empty);
                setText(empty || rule == null ? null : KeyboardRulePreview.chord(rule.trigger(), rule.modifiers())
                        + " → " + preview.getValue().describe(rule));
            }
        });
        preview.valueProperty().addListener((property, before, after) -> rules.refresh());
        var selected = rules.getSelectionModel().selectedItemProperty();
        edit.disableProperty().bind(selected.isNull());
        remove.disableProperty().bind(selected.isNull());
        add.setOnAction(event -> editRule(dialog.getDialogPane().getScene().getWindow(), null,
                preview.getValue()).ifPresent(rule -> rules.getItems().add(rule)));
        edit.setOnAction(event -> editRule(dialog.getDialogPane().getScene().getWindow(), selected.get(),
                preview.getValue()).ifPresent(rule -> rules.getItems().set(
                        rules.getSelectionModel().getSelectedIndex(), rule)));
        remove.setOnAction(event -> rules.getItems().remove(rules.getSelectionModel().getSelectedIndex()));

        Label error = errorLabel();
        dialog.getDialogPane().setContent(new VBox(8, new Label("Rule set name"), name,
                new Label("Preview destination and available outputs"), preview,
                rules, new HBox(8, add, edit, remove), error));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var result = new AtomicReference<KeyboardRuleSet>();
        String id = existing == null ? UUID.randomUUID().toString() : existing.id();
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, event -> {
            try {
                var value = new KeyboardRuleSet(id, name.getText(), rules.getItems());
                if (otherSets.stream().anyMatch(set -> !set.id().equals(id)
                        && set.name().equals(value.name()))) {
                    throw new IllegalArgumentException("A keyboard rule set already uses that name.");
                }
                result.set(value);
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
                event.consume();
            }
        });
        dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
        return dialog.showAndWait();
    }

    /**
     * Edits one local trigger and the destination's text or chord output.
     *
     * @param owner parent rule-set dialog
     * @param existing original rule, or null when creating
     * @param destination selected destination and supported output combinations
     * @return the confirmed replacement, if any
     */
    private static Optional<KeyboardRule> editRule(Window owner, KeyboardRule existing,
                                                    KeyboardRulePreview.Destination destination) {
        Dialog<KeyboardRule> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(existing == null ? "Add keyboard rule" : "Edit keyboard rule");
        TextField recorded = new TextField();
        recorded.setEditable(false);
        recorded.setAccessibleText("Recorded local shortcut");
        Button record = new Button("Record shortcut");
        var trigger = new ShortcutRecorder(recorded, existing);
        record.setOnAction(event -> trigger.arm());

        RadioButton textMode = new RadioButton("Send text");
        RadioButton keyMode = new RadioButton("Send target keys");
        ToggleGroup mode = new ToggleGroup();
        textMode.setToggleGroup(mode);
        keyMode.setToggleGroup(mode);
        mode.selectToggle(existing == null || existing.text() != null ? textMode : keyMode);
        TextField text = new TextField(existing == null || existing.text() == null ? "" : existing.text());
        text.setAccessibleText("Replacement text");
        text.disableProperty().bind(textMode.selectedProperty().not());
        ComboBox<KeyCode> target = new ComboBox<>();
        target.setAccessibleText("Target key");
        HBox modifiers = new HBox(7);
        var modifierBoxes = new EnumMap<KeyCode, CheckBox>(KeyCode.class);
        for (KeyCode modifier : KeyboardRulePreview.MODIFIERS) {
            CheckBox box = new CheckBox(modifier == KeyCode.ALT_GRAPH ? "AltGr" : modifier.getName());
            box.setSelected(existing != null && existing.targetModifiers().contains(modifier));
            modifiers.getChildren().add(box);
            modifierBoxes.put(modifier, box);
        }
        target.disableProperty().bind(keyMode.selectedProperty().not());
        modifiers.disableProperty().bind(keyMode.selectedProperty().not());
        Label output = new Label();
        output.setWrapText(true);
        Runnable update = () -> {
            Set<KeyCode> selected = selectedModifiers(modifierBoxes);
            KeyCode before = target.getValue();
            var supported = Arrays.stream(KeyCode.values()).filter(KeyboardRule::isChordKey)
                    .filter(key -> destination.supportsChord().test(key, selected)).toList();
            if (!supported.equals(target.getItems())) {
                target.getItems().setAll(supported);
                target.setValue(supported.contains(before) ? before : null);
            }
            if (textMode.isSelected()) {
                output.setText(text.getText().isEmpty() ? "" : destination.describeText().apply(text.getText()));
            } else if (target.getValue() != null) {
                output.setText(KeyboardRulePreview.chord(target.getValue(), selected));
            } else {
                output.setText("");
            }
        };
        update.run();
        if (existing != null && existing.target() != null && target.getItems().contains(existing.target())) {
            target.setValue(existing.target());
            update.run();
        }
        modifierBoxes.values().forEach(box ->
                box.selectedProperty().addListener((property, before, after) -> update.run()));
        textMode.selectedProperty().addListener((property, before, after) -> update.run());
        text.textProperty().addListener((property, before, after) -> update.run());
        target.valueProperty().addListener((property, before, after) -> {
            if (after != null) output.setText(KeyboardRulePreview.chord(after, selectedModifiers(modifierBoxes)));
        });

        Label error = errorLabel();
        var content = new VBox(8, new Label("Local shortcut"), new HBox(6, recorded, record),
                textMode, text, keyMode, modifiers, target, output, error);
        content.setPadding(new Insets(4));
        content.setPrefWidth(415);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        var result = new AtomicReference<KeyboardRule>();
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, event -> {
            try {
                if (trigger.key == null) throw new IllegalArgumentException("Record a local shortcut first.");
                if (keyMode.isSelected() && target.getValue() == null)
                    throw new IllegalArgumentException("Select a supported target key.");
                KeyboardRule rule = textMode.isSelected()
                        ? new KeyboardRule(trigger.key, trigger.modifiers, text.getText(), null, Set.of())
                        : new KeyboardRule(trigger.key, trigger.modifiers, null, target.getValue(),
                                selectedModifiers(modifierBoxes));
                if (!destination.accepts(rule))
                    throw new IllegalArgumentException("This output is unavailable on " + destination.label() + ".");
                result.set(rule);
            } catch (IllegalArgumentException ex) {
                error.setText(ex.getMessage());
                event.consume();
            }
        });
        dialog.setResultConverter(button -> button == ButtonType.OK ? result.get() : null);
        return dialog.showAndWait();
    }

    /**
     * Captures the selected target modifier checkboxes.
     *
     * @param boxes checkbox for each recognized modifier
     * @return selected modifier virtual keys
     */
    private static Set<KeyCode> selectedModifiers(EnumMap<KeyCode, CheckBox> boxes) {
        var result = EnumSet.noneOf(KeyCode.class);
        boxes.forEach((code, box) -> {
            if (box.isSelected()) result.add(code);
        });
        return result;
    }

    /**
     * Creates an area for validation feedback.
     *
     * @return wrapping label for a validation error
     */
    private static Label errorLabel() {
        Label label = new Label();
        label.setWrapText(true);
        label.setStyle("-fx-text-fill: -fx-accent;");
        return label;
    }

    /** Captures one chord inside the modal dialog without forwarding any events. */
    private static final class ShortcutRecorder {
        /** Read-only control receiving the temporary key filters. */
        private final TextField field;
        /** Most recent recorded non-modifier key. */
        private KeyCode key;
        /** Most recent exact trigger modifiers. */
        private Set<KeyCode> modifiers = Set.of();
        /** Whether the next pressed non-modifier key should be captured. */
        private boolean armed;
        /** Held keys whose corresponding release events should also be consumed. */
        private final Set<KeyCode> held = EnumSet.noneOf(KeyCode.class);

        /**
         * Shows an original shortcut if present and begins listening in the focused field.
         *
         * @param field field used exclusively for keyboard capture
         * @param original previous rule, or null for a new shortcut
         */
        ShortcutRecorder(TextField field, KeyboardRule original) {
            this.field = field;
            if (original != null) {
                key = original.trigger();
                modifiers = original.modifiers();
                field.setText(KeyboardRulePreview.chord(key, modifiers));
            }
            field.addEventFilter(KeyEvent.ANY, this::handle);
            field.focusedProperty().addListener((property, before, after) -> {
                if (!after) {
                    armed = false;
                    held.clear();
                    field.setPromptText("");
                }
            });
        }

        /** Focuses and arms the recorder for the next local shortcut. */
        void arm() {
            armed = true;
            field.requestFocus();
            field.setPromptText("Press the local shortcut");
            field.selectAll();
        }

        /**
         * Captures a press and swallows its matching events inside the recorder.
         *
         * @param event local keyboard event addressed to the recording field
         */
        private void handle(KeyEvent event) {
            if (!armed && held.isEmpty()) return;
            event.consume();
            if (event.getEventType() == KeyEvent.KEY_RELEASED) {
                held.remove(event.getCode());
                return;
            }
            if (event.getEventType() != KeyEvent.KEY_PRESSED) return;
            KeyCode pressed = event.getCode();
            held.add(pressed);
            if (!armed || !KeyboardRule.isChordKey(pressed)) return;
            var active = EnumSet.noneOf(KeyCode.class);
            if (event.isControlDown()) active.add(KeyCode.CONTROL);
            if (held.contains(KeyCode.ALT_GRAPH)) active.add(KeyCode.ALT_GRAPH);
            else if (event.isAltDown()) active.add(KeyCode.ALT);
            if (event.isShiftDown()) active.add(KeyCode.SHIFT);
            if (event.isMetaDown()) active.add(KeyCode.META);
            key = pressed;
            modifiers = Set.copyOf(active);
            armed = false;
            field.setText(KeyboardRulePreview.chord(key, modifiers));
        }
    }
}
