package de.kneitzel.ui;

import de.kneitzel.SshConfig;
import de.kneitzel.model.AppConfig;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.KeyboardRuleSet;
import de.kneitzel.model.X11Mode;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Edits reusable keyboard rules and provides selectors for connection-level overrides. */
public final class KeyboardRulesPane extends VBox {
    /** Explicitly use the built-in behavior even if a global default is saved. */
    private static final String BUILT_IN = "";
    /** Detached rule-set list owned by the settings dialog. */
    private final ListView<KeyboardRuleSet> sets;
    /** Selection of the keyboard rules inherited by connections without overrides. */
    private final Picker defaultSet;

    /**
     * Initializes a detached draft of the application's keyboard rules.
     *
     * @param config currently saved configuration
     */
    public KeyboardRulesPane(AppConfig config) {
        super(8);
        sets = new ListView<>(FXCollections.observableArrayList(config.getKeyboardRuleSets()));
        sets.setPrefHeight(105);
        sets.setAccessibleText("Custom keyboard rule sets");
        defaultSet = new Picker(false);
        defaultSet.update(sets.getItems(), Objects.toString(config.getDefaultKeyboardRuleSetId(), BUILT_IN));
        Button add = new Button("Add rule set");
        Button edit = new Button("Edit rule set");
        Button remove = new Button("Remove rule set");
        var selection = sets.getSelectionModel().selectedItemProperty();
        edit.disableProperty().bind(selection.isNull());
        remove.disableProperty().bind(selection.isNull());
        var destinations = KeyboardRulePreview.destinations(config);
        add.setOnAction(event -> KeyboardRuleDialog.show(getScene().getWindow(), null,
                sets.getItems(), destinations).ifPresent(value -> {
                    sets.getItems().add(value);
                    sets.getSelectionModel().select(value);
                    defaultSet.update(sets.getItems(), defaultSet.selectedId());
                }));
        edit.setOnAction(event -> KeyboardRuleDialog.show(getScene().getWindow(), selection.get(),
                sets.getItems(), destinations).ifPresent(value -> {
                    int index = sets.getSelectionModel().getSelectedIndex();
                    sets.getItems().set(index, value);
                    sets.getSelectionModel().select(index);
                    defaultSet.update(sets.getItems(), defaultSet.selectedId());
                }));
        remove.setOnAction(event -> {
            sets.getItems().remove(selection.get());
            defaultSet.update(sets.getItems(), defaultSet.selectedId());
        });
        getChildren().addAll(new Label("Keyboard rule sets"), sets, new HBox(8, add, edit, remove),
                new Label("Default keyboard rule set"), defaultSet);
    }

    /**
     * Applies the current draft. Connections that used a removed set use built-in behavior.
     *
     * @param candidate detached configuration to change
     */
    public void applyTo(AppConfig candidate) {
        candidate.setKeyboardRuleSets(new ArrayList<>(sets.getItems()));
        candidate.setDefaultKeyboardRuleSetId(defaultSet.selectedId());
        var ids = sets.getItems().stream().map(KeyboardRuleSet::id).toList();
        for (var profile : candidate.getProfiles()) {
            SshConfig target = profile.sshTarget();
            if (target != null && isRemoved(target.getKeyboardRuleSetId(), ids))
                target.setKeyboardRuleSetId(BUILT_IN);
            profile.setDesktopEndpoints(profile.getDesktopEndpoints().stream()
                    .map(endpoint -> isRemoved(endpoint.keyboardRuleSetId(), ids)
                            ? endpoint.withKeyboardRuleSetId(BUILT_IN) : endpoint)
                    .toList());
        }
    }

    /**
     * Detects if a connection was explicitly assigned a set removed in this draft.
     *
     * @param id stored rule-set preference
     * @param remaining current IDs
     * @return whether the explicit custom rule set was removed
     */
    private static boolean isRemoved(String id, List<String> remaining) {
        return id != null && !id.isEmpty() && !remaining.contains(id);
    }

    /**
     * Makes a connection-level selector containing an inherit and a built-in option.
     *
     * @param config source of reusable rule sets
     * @param selection connection's stored selection, if any
     * @return independent selector for the editor
     */
    public static Picker connectionPicker(AppConfig config, String selection) {
        var picker = new Picker(true);
        picker.update(config.getKeyboardRuleSets(), selection);
        return picker;
    }

    /**
     * Checks every saved route before accepting rule edits or a change to the selected set.
     *
     * @param candidate proposed settings
     */
    public static void validateCompatibility(AppConfig candidate) {
        for (var profile : candidate.getProfiles()) {
            var ssh = profile.sshTarget();
            if (ssh != null) {
                var rules = candidate.resolveKeyboardRules(ssh.getKeyboardRuleSetId());
                validateDestination(rules, KeyboardRulePreview.terminal(profile.getName() + " · SSH"));
                if (ssh.getX11Mode() == X11Mode.PRIVATE || ssh.getX11Mode() == X11Mode.PRIVATE_UNTRUSTED
                        || ssh.getX11Mode() == X11Mode.AUTOMATIC && ssh.isAllowPrivateX11()) {
                    validateDestination(rules,
                            KeyboardRulePreview.x11(profile.getName() + " · Integrated X11", ssh.getX11KeyboardLayout()));
                }
            }
            for (var endpoint : profile.getDesktopEndpoints()) {
                validateDestination(candidate.resolveKeyboardRules(endpoint.keyboardRuleSetId()),
                        KeyboardRulePreview.desktop(profile.getName() + " · " + endpoint.name(), endpoint));
            }
        }
    }

    /**
     * Rejects custom replacements that the chosen connection cannot send.
     *
     * @param rules resolved immutable rules
     * @param destination selected connection
     */
    static void validateDestination(List<KeyboardRule> rules, KeyboardRulePreview.Destination destination) {
        for (var rule : rules) {
            if (!destination.accepts(rule)) {
                throw new IllegalArgumentException(destination.label() + " cannot send the rule for "
                        + KeyboardRulePreview.chord(rule.trigger(), rule.modifiers())
                        + ". Choose a compatible keyboard rule set.");
            }
        }
    }

    /**
     * Visible selection for a saved keyboard rule set.
     *
     * @param id rule-set ID, built-in choice, or null to inherit
     * @param label visible choice label
     */
    public record Choice(String id, String label) {
        /** {@inheritDoc} */
        @Override public String toString() { return label; }
    }

    /** Rule-set selector with distinct inherit and explicit built-in choices. */
    public static final class Picker extends ComboBox<Choice> {
        /** Whether the selector is allowed to inherit the application's default. */
        private final boolean allowInheritance;

        /**
         * Creates an empty rule-set selector.
         *
         * @param allowInheritance whether the configuration can inherit a default
         */
        private Picker(boolean allowInheritance) {
            this.allowInheritance = allowInheritance;
            setAccessibleText("Keyboard rule set");
        }

        /**
         * Refreshes available choices while keeping a selected ID if it still exists.
         *
         * @param sets ordered custom rule sets
         * @param selected selection to preserve
         */
        private void update(List<KeyboardRuleSet> sets, String selected) {
            var choices = new ArrayList<Choice>();
            if (allowInheritance) choices.add(new Choice(null, "Use application default"));
            Choice builtIn = new Choice(BUILT_IN, "Built-in behavior");
            choices.add(builtIn);
            for (var set : sets) choices.add(new Choice(set.id(), set.name()));
            getItems().setAll(choices);
            setValue(choices.stream().filter(choice -> Objects.equals(choice.id(), selected))
                    .findFirst().orElse(builtIn));
        }

        /**
         * Reads the current keyboard rule preference.
         *
         * @return rule-set ID, empty for built-in behavior, or null for inheritance
         */
        public String selectedId() {
            return getValue() == null ? BUILT_IN : getValue().id();
        }
    }
}
