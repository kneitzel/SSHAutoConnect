package de.kneitzel.ui;

import de.kneitzel.model.AppConfig;
import de.kneitzel.model.DesktopEndpoint;
import de.kneitzel.model.DesktopProtocol;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.model.X11KeyboardLayout;
import de.kneitzel.model.X11Mode;
import de.neitzel.fx.rdp.RdpDesktopView;
import de.neitzel.rdp.RdpOptions;
import javafx.scene.input.KeyCode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Provides adapter-specific output choices and previews for the keyboard rule editor. */
final class KeyboardRulePreview {
    /** Modifier order used for user-visible chords. */
    static final List<KeyCode> MODIFIERS =
            List.of(KeyCode.CONTROL, KeyCode.ALT, KeyCode.ALT_GRAPH, KeyCode.SHIFT, KeyCode.META);

    /**
     * Adapter currently selected for rule editing or connection preview.
     *
     * @param label visible destination name
     * @param supportsChord whether this destination can send the given chord
     * @param supportsText whether this destination can send the given text
     * @param describeText explanation for a text rule on this destination
     */
    record Destination(String label, BiPredicate<KeyCode, Set<KeyCode>> supportsChord,
                       Predicate<String> supportsText, Function<String, String> describeText) {
        /** {@inheritDoc} */
        @Override public String toString() { return label; }

        /**
         * Describes a saved rule from the perspective of this destination.
         *
         * @param rule exact trigger and its assigned output
         * @return text or target-chord preview
         */
        String describe(KeyboardRule rule) {
            if (rule.text() != null) return describeText.apply(rule.text());
            String chord = chord(rule.target(), rule.targetModifiers());
            return supportsChord.test(rule.target(), rule.targetModifiers())
                    ? chord : "Unsupported target chord: " + chord;
        }

        /**
         * Tests a replacement against the available target key combinations.
         *
         * @param rule replacement to check
         * @return whether the rule can be assigned
         */
        boolean accepts(KeyboardRule rule) {
            return rule.target() == null ? supportsText.test(rule.text())
                    : supportsChord.test(rule.target(), rule.targetModifiers());
        }
    }

    /** Prevents construction of this utility. */
    private KeyboardRulePreview() {}

    /**
     * Lists actual saved destinations and representative destinations for new profiles.
     *
     * @param config profile settings used by the dialog
     * @return ordered destinations for preview and output selection
     */
    static List<Destination> destinations(AppConfig config) {
        List<Destination> destinations = new ArrayList<>();
        for (var profile : config.getProfiles()) {
            var target = profile.sshTarget();
            if (target != null) {
                destinations.add(terminal(profile.getName() + " · SSH terminal"));
                if (target.getX11Mode() != X11Mode.SYSTEM) {
                    destinations.add(x11(profile.getName() + " · Integrated X11",
                            target.getX11KeyboardLayout()));
                }
            }
            for (var endpoint : profile.getDesktopEndpoints()) {
                destinations.add(desktop(profile.getName() + " · " + endpoint.name(), endpoint));
            }
        }
        destinations.add(rdp("RDP · Deutsch (Windows)", RdpOptions.Layout.GERMAN, false));
        destinations.add(rdp("RDP · US (Windows)", RdpOptions.Layout.US, false));
        destinations.add(terminal("SSH terminal"));
        destinations.add(vnc("VNC desktop"));
        destinations.add(x11("Integrated X11 · Deutsch", X11KeyboardLayout.GERMAN));
        destinations.add(x11("Integrated X11 · US", X11KeyboardLayout.US));
        return List.copyOf(destinations);
    }

    /**
     * Describes an existing desktop endpoint.
     *
     * @param name displayed destination label
     * @param endpoint endpoint settings
     * @return preview for the endpoint's protocol and keyboard settings
     */
    static Destination desktop(String name, DesktopEndpoint endpoint) {
        return endpoint.protocol() == DesktopProtocol.RDP
                ? rdp(name, endpoint.keyboardLayout().resolve(Locale.getDefault()), endpoint.rdpTargetKeys())
                : vnc(name);
    }

    /**
     * Creates a preview for text and supported terminal input sequences.
     *
     * @param name displayed destination label
     * @return terminal preview
     */
    static Destination terminal(String name) {
        return new Destination(name, SshTerminalView::supportsKeyboardChord,
                text -> true, text -> "UTF-8 " + text);
    }

    /**
     * Creates a preview for the RFB keysym path.
     *
     * @param name displayed destination label
     * @return VNC preview
     */
    private static Destination vnc(String name) {
        return new Destination(name, (key, modifiers) -> VncDesktopView.targetKeysym(key) != 0
                && modifiers.stream().allMatch(modifier -> VncDesktopView.targetKeysym(modifier) != 0),
                text -> true, text -> "RFB keysym " + text);
    }

    /**
     * Creates a preview for layout-dependent Windows keystrokes and Unicode negotiation.
     *
     * @param name displayed destination label
     * @param layout configured target layout
     * @param forceTargetKeys whether to use target keys even when Unicode is available
     * @return Windows preview
     */
    private static Destination rdp(String name, RdpOptions.Layout layout, boolean forceTargetKeys) {
        return new Destination(name, (key, modifiers) -> RdpDesktopView.supportsTargetKey(key, layout)
                && modifiers.stream().allMatch(modifier -> RdpDesktopView.supportsTargetKey(modifier, layout)),
                text -> !forceTargetKeys || RdpDesktopView.describeTargetKeys(text, layout).isPresent(),
                text -> {
                    String keys = RdpDesktopView.describeTargetKeys(text, layout)
                            .orElse("unavailable on this layout");
                    return forceTargetKeys ? keys
                            : "Unicode " + text + " if negotiated. Otherwise " + keys + ".";
                });
    }

    /**
     * Creates a preview bounded by the initial WeirdX keyboard map. The German
     * layout uses a dead grave key and has no direct literal backtick stroke.
     *
     * @param name displayed destination label
     * @param layout virtual keyboard layout
     * @return preview explaining that the running display uses its current map
     */
    static Destination x11(String name, X11KeyboardLayout layout) {
        boolean german = layout == X11KeyboardLayout.GERMAN;
        Predicate<String> supported = text -> text.codePoints().allMatch(character ->
                (character >= ' ' && character <= '~' && (!german || character != '`'))
                        || (german && "äöüÄÖÜß€°²³µ§".indexOf(character) >= 0));
        return new Destination(name, (key, modifiers) -> x11Key(key)
                && (german || !modifiers.contains(KeyCode.ALT_GRAPH)), supported,
                text -> supported.test(text)
                        ? "X11 text " + text + " using the display’s active keymap (" + layout + " initially)."
                        : "Text has no direct key on the initial X11 keymap (" + layout + ").");
    }

    /**
     * Checks the common supported subset of the WeirdX built-in maps.
     *
     * @param key target virtual key
     * @return whether the virtual key has a corresponding standard keycode
     */
    private static boolean x11Key(KeyCode key) {
        int code = key.getCode();
        return (code >= 'A' && code <= 'Z')
                || (code >= '0' && code <= '9')
                || (code >= KeyCode.F1.getCode() && code <= KeyCode.F12.getCode())
                || switch (key) {
                    case ENTER, BACK_SPACE, TAB, ESCAPE, SPACE, LEFT, UP, RIGHT, DOWN, DELETE, HOME,
                            END, PAGE_UP, PAGE_DOWN, INSERT, BACK_QUOTE, MINUS, EQUALS, OPEN_BRACKET,
                            CLOSE_BRACKET, BACK_SLASH, SEMICOLON, QUOTE, COMMA, PERIOD, SLASH -> true;
                    default -> false;
                };
    }

    /**
     * Formats a virtual key with its modifiers in a consistent order.
     *
     * @param key key pressed after the modifiers
     * @param modifiers chord modifiers
     * @return displayed shortcut
     */
    static String chord(KeyCode key, Set<KeyCode> modifiers) {
        String prefix = MODIFIERS.stream().filter(modifiers::contains)
                .map(modifier -> modifier == KeyCode.ALT_GRAPH ? "AltGr" : modifier.getName())
                .collect(Collectors.joining("+"));
        return prefix.isEmpty() ? key.getName() : prefix + "+" + key.getName();
    }
}
