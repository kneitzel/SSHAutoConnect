package de.kneitzel.ui;

import de.kneitzel.input.CommittedText;
import de.kneitzel.input.SessionKeyboard;
import de.kneitzel.model.KeyboardRule;
import de.kneitzel.runtime.VncConnection;

import javafx.geometry.Point2D;
import javafx.scene.Scene;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.*;
import javafx.scene.layout.StackPane;
import javafx.stage.Window;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/** Scales the latest VNC framebuffer and translates focused JavaFX input into RFB input. */
public final class VncDesktopView extends StackPane {
    /** Desktop image whose actual scene bounds also define the input transform. */
    private final ImageView image = new ImageView();

    /** Keysyms recorded at make time so modifier changes cannot alter the release. */
    private final EnumMap<KeyCode, Integer> heldKeys = new EnumMap<>(KeyCode.class);

    /** Buttons that must be released even if focus is lost or the pointer leaves the image. */
    private final EnumSet<MouseButton> heldButtons = EnumSet.noneOf(MouseButton.class);

    /** Pairs native commits while the unchanged legacy shortcut policy is in use. */
    private final CommittedText legacyText = new CommittedText();

    /** Optional session-local mapping, enabled by a source profile or custom rules. */
    private SessionKeyboard keyboard;

    /** Connection receiving input for the image currently being rendered. */
    private VncConnection connection;

    /** Fractional vertical scroll distance carried to the next event. */
    private double wheelY;

    /** Fractional horizontal scroll distance carried to the next event. */
    private double wheelX;

    /** Initializes the aspect-fit framebuffer and local input handling. */
    public VncDesktopView() {
        setStyle("-fx-background-color: #111;");
        setFocusTraversable(true);
        image.setMouseTransparent(true);
        image.setPreserveRatio(true);
        image.setSmooth(false);
        image.fitWidthProperty().bind(widthProperty());
        image.fitHeightProperty().bind(heightProperty());
        getChildren().add(image);
        setOnKeyPressed(this::pressKey);
        setOnKeyReleased(this::releaseKey);
        setOnKeyTyped(
                event -> {
                    if (isFocused() && usable() && keyboard != null && keyboard.typed(event)) {
                        event.consume();
                        return;
                    }
                    if (isFocused()
                            && usable()
                            && !event.isControlDown()
                            && !event.isMetaDown()
                            && (!event.isAltDown() || heldKeys.containsKey(KeyCode.ALT_GRAPH))) {
                        if (legacyText.accept(event.getCharacter(), CommittedText.Source.TYPED)) {
                            type(event.getCharacter());
                        }
                        event.consume();
                    }
                });
        setInputMethodRequests(remoteInputMethodRequests());
        setOnInputMethodTextChanged(
                event -> {
                    if (isFocused() && usable()) {
                        if (keyboard != null) keyboard.composed(event);
                        else if (legacyText.accept(event.getCommitted(), CommittedText.Source.IME)) {
                            type(event.getCommitted());
                        }
                        event.consume();
                    }
                });
        setOnMouseMoved(this::move);
        setOnMouseDragged(this::move);
        setOnMousePressed(this::pressButton);
        setOnMouseReleased(this::releaseButton);
        setOnScroll(this::scroll);
        focusedProperty()
                .addListener(
                        (property, previous, focused) -> {
                            if (!focused) releaseInput();
                        });
        sceneProperty()
                .flatMap(Scene::windowProperty)
                .flatMap(Window::focusedProperty)
                .addListener(
                        (property, previous, focused) -> {
                            if (!Boolean.TRUE.equals(focused)) releaseInput();
                        });
    }

    /**
     * Anchors native composition near the remote surface, whose caret position is unavailable.
     * @return requests used by JavaFX to enable input-method events for the focused surface
     */
    private InputMethodRequests remoteInputMethodRequests() {
        return new InputMethodRequests() {
            @Override
            public Point2D getTextLocation(int offset) {
                Point2D anchor = localToScreen(0, 0);
                return anchor == null ? Point2D.ZERO : anchor;
            }

            @Override
            public int getLocationOffset(int x, int y) {
                return -1;
            }

            @Override
            public void cancelLatestCommittedText() {}

            @Override
            public String getSelectedText() {
                return "";
            }
        };
    }

    /**
     * Configures the new session's keyboard before its connection opens.
     * @param appleOptionText whether the operating system uses Option for text
     * @param rules user replacements for this endpoint
     */
    void configureKeyboard(boolean appleOptionText, List<KeyboardRule> rules) {
        if (!appleOptionText && rules.isEmpty()) return;
        keyboard = new SessionKeyboard(appleOptionText, rules, new SessionKeyboard.Sink() {
            @Override
            public void text(String text) {
                type(text);
            }

            @Override
            public void key(KeyCode key, boolean down) {
                int symbol = targetKeysym(key);
                if (symbol != 0 && usable()) connection.key(symbol, down);
            }
        });
    }

    /**
     * Prepares for frames and input for this connection.
     *
     * @param newConnection connection that owns the next frame
     */
    void attach(VncConnection newConnection) {
        detach();
        connection = newConnection;
    }

    /** Releases held input and clears the image before discarding the connection. */
    void detach() {
        releaseInput();
        connection = null;
        image.setImage(null);
    }

    /**
     * Paints a stable snapshot and refreshes the geometry when the remote desktop resizes.
     *
     * @param frame latest completed framebuffer update
     */
    void paint(VncConnection.Frame frame) {
        var current = (WritableImage) image.getImage();
        if (current == null
                || current.getWidth() != frame.width()
                || current.getHeight() != frame.height()) {
            current = new WritableImage(frame.width(), frame.height());
            image.setImage(current);
            layout();
        }
        current.getPixelWriter()
                .setPixels(
                        0,
                        0,
                        frame.width(),
                        frame.height(),
                        PixelFormat.getIntArgbInstance(),
                        frame.argb(),
                        0,
                        frame.width());
    }

    /**
     * Produces remote pixels from the displayed image bounds, with clamping for held buttons.
     *
     * @param x local horizontal position
     * @param y local vertical position
     * @param clamp whether an in-progress drag can leave the image
     * @return remote pixel coordinates, or null outside the image when not clamped
     */
    Point2D remotePoint(double x, double y, boolean clamp) {
        var frame = image.getImage();
        var bounds = image.getBoundsInParent();
        if (frame == null || bounds.getWidth() <= 0 || bounds.getHeight() <= 0) return null;
        if (!clamp
                && (x < bounds.getMinX()
                        || x >= bounds.getMaxX()
                        || y < bounds.getMinY()
                        || y >= bounds.getMaxY())) return null;
        int rx = (int) Math.floor((x - bounds.getMinX()) * frame.getWidth() / bounds.getWidth());
        int ry = (int) Math.floor((y - bounds.getMinY()) * frame.getHeight() / bounds.getHeight());
        return new Point2D(
                Math.clamp(rx, 0, (int) frame.getWidth() - 1),
                Math.clamp(ry, 0, (int) frame.getHeight() - 1));
    }

    /**
     * Sends physical keys and shortcut letters. Committed ordinary text uses the typed event.
     *
     * @param event local key press
     */
    private void pressKey(KeyEvent event) {
        if (!isFocused() || !usable()) return;
        if (keyboard != null) {
            if (keyboard.press(event)) event.consume();
            return;
        }
        if (!KeyboardRule.isModifier(event.getCode())) legacyText.reset();
        int keysym = physicalKeysym(event);
        if (keysym == 0) return;
        if (heldKeys.putIfAbsent(event.getCode(), keysym) == null) connection.key(keysym, true);
        event.consume();
    }

    /**
     * Releases a key using the symbol accepted at press time.
     *
     * @param event local key release
     */
    private void releaseKey(KeyEvent event) {
        if (keyboard != null) {
            if (isFocused() && usable() && keyboard.release(event)) event.consume();
            return;
        }
        Integer keysym = heldKeys.remove(event.getCode());
        if (keysym != null && usable()) {
            connection.key(keysym, false);
            event.consume();
        }
    }

    /**
     * Converts a JavaFX physical key or chord into its X11 keysym.
     *
     * @param event pressed key and active modifiers
     * @return keysym, or zero when an ordinary key should use a committed text event
     */
    static int physicalKeysym(KeyEvent event) {
        int symbol = namedKeysym(event.getCode());
        return symbol != 0 ? symbol : shortcutKeysym(event);
    }

    /**
     * Converts a requested target key into the matching RFB symbol.
     * @param key virtual target key
     * @return keysym or zero for an undefined key
     */
    static int targetKeysym(KeyCode key) {
        int symbol = namedKeysym(key);
        if (symbol != 0) return symbol;
        String text = key.getChar();
        return text != null && text.codePointCount(0, text.length()) == 1
                ? textKeysym(Character.toLowerCase(text.codePointAt(0))) : 0;
    }

    /**
     * Converts nonprinting keys without needing the event's printable text.
     * @param key virtual target key
     * @return named keysym or zero if unmapped
     */
    private static int namedKeysym(KeyCode key) {
        return switch (key) {
            case BACK_SPACE -> 0xff08;
            case TAB -> 0xff09;
            case ENTER -> 0xff0d;
            case ESCAPE -> 0xff1b;
            case HOME -> 0xff50;
            case LEFT, KP_LEFT -> 0xff51;
            case UP, KP_UP -> 0xff52;
            case RIGHT, KP_RIGHT -> 0xff53;
            case DOWN, KP_DOWN -> 0xff54;
            case PAGE_UP -> 0xff55;
            case PAGE_DOWN -> 0xff56;
            case END -> 0xff57;
            case INSERT -> 0xff63;
            case DELETE -> 0xffff;
            case SHIFT -> 0xffe1;
            case CONTROL -> 0xffe3;
            case CAPS -> 0xffe5;
            case ALT -> 0xffe9;
            case ALT_GRAPH -> 0xfe03;
            case META, COMMAND, WINDOWS -> 0xffeb;
            case F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12 ->
                    0xffbe + key.getCode() - KeyCode.F1.getCode();
            case F13, F14, F15, F16, F17, F18, F19, F20, F21, F22, F23, F24 ->
                    0xffca + key.getCode() - KeyCode.F13.getCode();
            case NUM_LOCK -> 0xff7f;
            case SCROLL_LOCK -> 0xff14;
            case PAUSE -> 0xff13;
            case PRINTSCREEN -> 0xff61;
            case CONTEXT_MENU -> 0xff67;
            case HELP -> 0xff6a;
            default -> 0;
        };
    }

    /**
     * Resolves the printable part of an explicitly modified shortcut.
     *
     * @param event local key press
     * @return physical printable keysym for a shortcut, or zero for committed text
     */
    private static int shortcutKeysym(KeyEvent event) {
        if (!event.isControlDown() && !event.isAltDown() && !event.isMetaDown()) return 0;
        String text = event.getText();
        if (text.isEmpty() || text.codePoints().anyMatch(Character::isISOControl))
            text = event.getCode().getChar();
        if (text == null || text.codePointCount(0, text.length()) != 1) return 0;
        if (!event.isShiftDown()) text = text.toLowerCase(Locale.ROOT);
        int point = text.codePointAt(0);
        return Character.isISOControl(point) ? 0 : textKeysym(point);
    }

    /**
     * Sends committed text without physical key tracking.
     *
     * @param text committed keyboard or input-method text
     */
    private void type(String text) {
        text.codePoints()
                .filter(point -> !Character.isISOControl(point))
                .forEach(point -> connection.type(textKeysym(point)));
    }

    /**
     * Maps a Unicode code point into the corresponding RFB/X11 character keysym.
     *
     * @param point Unicode code point
     * @return Latin-1 keysym or an X11 Unicode keysym
     */
    static int textKeysym(int point) {
        return point <= 0xff ? point : 0x01000000 | point;
    }

    /**
     * Sends pointer motion in image coordinates, clamping an active drag.
     *
     * @param event local pointer movement
     */
    private void move(MouseEvent event) {
        if (isFocused() && usable()) move(event.getX(), event.getY(), !heldButtons.isEmpty());
    }

    /**
     * Places focus and presses a button at the selected remote point.
     *
     * @param event local mouse press
     */
    private void pressButton(MouseEvent event) {
        int button = buttonNumber(event.getButton());
        if (!usable() || button == 0 || !move(event.getX(), event.getY(), false)) return;
        requestFocus();
        if (heldButtons.add(event.getButton())) connection.button(button, true);
        event.consume();
    }

    /**
     * Releases a held button, even when the pointer leaves the display.
     *
     * @param event local mouse release
     */
    private void releaseButton(MouseEvent event) {
        if (usable() && heldButtons.remove(event.getButton())) {
            move(event.getX(), event.getY(), true);
            connection.button(buttonNumber(event.getButton()), false);
            event.consume();
        }
    }

    /**
     * Converts accumulated scroll deltas into RFB wheel clicks.
     *
     * @param event local scroll event
     */
    private void scroll(ScrollEvent event) {
        if (!isFocused() || !usable() || !move(event.getX(), event.getY(), false)) return;
        wheelY += event.getDeltaY();
        wheelX += event.getDeltaX();
        int vertical = (int) (wheelY / 40);
        int horizontal = (int) (wheelX / 40);
        wheelY -= vertical * 40d;
        wheelX -= horizontal * 40d;
        if (vertical != 0) connection.scroll(vertical > 0 ? 4 : 5, Math.abs(vertical));
        if (horizontal != 0) connection.scroll(horizontal > 0 ? 6 : 7, Math.abs(horizontal));
        event.consume();
    }

    /**
     * Maps and submits a pointer position before the accompanying button or wheel action.
     *
     * @param x local horizontal position
     * @param y local vertical position
     * @param clamp whether to use the closest point at the image boundary
     * @return whether the movement was inside the desktop or clamped into it
     */
    private boolean move(double x, double y, boolean clamp) {
        Point2D point = remotePoint(x, y, clamp);
        if (point == null) return false;
        connection.move((int) point.getX(), (int) point.getY());
        return true;
    }

    /**
     * Translates the three conventional buttons into their RFB bit positions.
     *
     * @param button local button
     * @return RFB button number, or zero for an unmapped button
     */
    private static int buttonNumber(MouseButton button) {
        return switch (button) {
            case PRIMARY -> 1;
            case MIDDLE -> 2;
            case SECONDARY -> 3;
            default -> 0;
        };
    }

    /** Releases held keys and buttons when the view or its window loses focus. */
    private void releaseInput() {
        if (keyboard != null) keyboard.clear();
        legacyText.reset();
        if (usable()) {
            heldKeys.values().forEach(keysym -> connection.key(keysym, false));
            heldButtons.forEach(button -> connection.button(buttonNumber(button), false));
        }
        heldKeys.clear();
        heldButtons.clear();
        wheelY = 0;
        wheelX = 0;
    }

    /**
     * Checks whether pointer and keyboard events can reach the desktop.
     * @return whether this attachment has a complete desktop and can receive input
     */
    private boolean usable() {
        return connection != null && image.getImage() != null;
    }
}
