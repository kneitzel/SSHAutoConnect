package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.*;
import java.awt.Rectangle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import net.schmizz.sshj.userauth.method.AuthKeyboardInteractive;
import net.schmizz.sshj.userauth.method.ChallengeResponseProvider;
import net.schmizz.sshj.userauth.password.Resource;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.lang.reflect.Proxy;
import java.lang.reflect.InvocationTargetException;
import net.schmizz.sshj.connection.channel.Channel;
import net.schmizz.sshj.connection.channel.forwarded.ConnectListener;
import net.schmizz.sshj.connection.channel.forwarded.X11Forwarder;
import net.schmizz.sshj.SSHClient;
import net.schmizz.sshj.connection.channel.direct.Session;
import net.schmizz.sshj.connection.ConnectionException;
import net.schmizz.sshj.transport.TransportException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Integration checks restricted to the disposable localhost fixture launched by verify.sh. */
@Timeout(value = 75, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class IsolationTest {
    private final Path scratch = Path.of(System.getProperty("x11.fixture"));
    private final int port = Integer.getInteger("x11.port");

    /** Opens the configured ephemeral port and verifies the server key using only fixture material. */
    private SSHClient connect(String knownHosts) throws IOException {
        return connect(new SSHClient(), knownHosts);
    }

    /** Connects the supplied transport to the independently pinned test host. */
    private SSHClient connect(SSHClient ssh, String knownHosts) throws IOException {
        try {
            ssh.setConnectTimeout(5000);
            ssh.setTimeout(8000);
            ssh.loadKnownHosts(scratch.resolve(knownHosts).toFile());
            ssh.connect("127.0.0.1", port);
            return ssh;
        } catch (IOException | RuntimeException e) {
            ssh.close();
            throw e;
        }
    }

    /** Logs in with the encrypted fixture key. */
    private void login(SSHClient ssh, String account) throws IOException {
        ssh.authPublickey(account, ssh.loadKeys(scratch.resolve("key").toString(), "fixture-passphrase"));
    }

    /** Tests two simultaneously live PTYs on the same host and exercises both remote UID boundaries. */
    @Test void simultaneousDisplays() throws Exception {
        try (var a = new Terminal("alice"); var b = new Terminal("alice")) {
            assertNotEquals(a.address, b.address);
            String first = a.holdClient();
            String second = b.holdClient();
            assertNotEquals(first, second);
            a.noListener();
            b.noListener();
            a.finishClient();
            b.finishClient();
            a.shell.changeWindowDimensions(99, 37, 0, 0);
            assertTrue(a.run("stty size", 0).contains("37 99"));
            a.rejectOwnCookieAt(b);
            b.rejectOwnCookieAt(a);

            // The documented OS boundary: stock xauth supplies either display's correct cookie to the same UID.
            assertEquals(second, a.vendorAt(b.address));
            assertEquals(first, b.vendorAt(a.address));
            a.run("umask 077; xauth extract \"$HOME/expired-entry\" \"$DISPLAY\"", 0);
            a.close();
            assertEquals(second, b.vendor());
            try (var fresh = new Terminal("alice")) {
                assertNotEquals(first, fresh.vendor());
                fresh.run("display-probe \"$DISPLAY\" fixture-auth < \"$HOME/expired-entry\"", 1);
                assertEquals(1, fresh.display.rejected.get());
                assertEquals(second, b.vendor());
            }
            try (var other = new Terminal("bob")) {
                assertNotEquals(second, other.vendor());
                b.run("display-probe " + other.address, 1);
                other.run("display-probe " + b.address, 1);
                other.rejectOwnCookieAt(b);
                assertEquals(second, b.vendor());
            }
            System.out.printf("Two simultaneous PTYs %s and %s: separate helper identities, cross-cookie rejection both ways, same-UID shared authority confirmed, different-UID isolation confirmed.%n", a.address, b.address);
        }
    }

    /** Runs real selection, window-manager and toolkit clients on this SSH terminal's display. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.extensions", matches = "true")
    void desktopCompatibility() throws Exception {
        try (var a = new Terminal("alice")) {
            String report = a.run("desktop-probe", 0);
            System.out.println(report);
            assertTrue(report.contains("SECURITY present"), report);
            assertTrue(report.contains("Selection 25 bytes matched"), report);
            assertTrue(report.contains("Selection 163840 bytes matched"), report);
            assertTrue(report.contains("twm, Athena and WM_STATE Normal passed"), report);
        }
    }

    /** A real Xlib client uses a generated untrusted authorization on the private SSH display. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.extensions", matches = "true")
    void privateSecurity() throws Exception {
        try (var a = new Terminal("alice"); var session = a.ssh.startSession();
                var check = session.exec("DISPLAY=" + a.address + " timeout 12 security-probe private");
                var output = new BufferedReader(new InputStreamReader(check.getInputStream(), StandardCharsets.US_ASCII))) {
            assertEquals("ready", output.readLine());
            String stage = nativeWindow(check);
            nativeTool("xdotool", "windowfocus", stage, "mousemove", "--window", stage,
                    "62", "62", "click", "1", "keydown", "Shift_L");
            try {
                check.getOutputStream().write(10);
                check.getOutputStream().flush();
                check.join(8, TimeUnit.SECONDS);
            } finally {
                nativeTool("xdotool", "keyup", "Shift_L");
            }
            String report = output.lines().collect(java.util.stream.Collectors.joining("\n"));
            System.out.println(report);
            assertEquals(0, check.getExitStatus(), report);
            assertTrue(report.contains("private untrusted SECURITY=0"), report);
            assertTrue(report.contains("revoked the live client and denied reconnect"), report);
            assertTrue(a.run("security-probe lifecycle", 0).contains("idle expiry and revocation passed"));
            a.vendor();
        }
    }

    /** The normal forwarding cookie is bound to the helper's untrusted authorization. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.extensions", matches = "true")
    void restrictedBootstrap() throws Exception {
        try (var a = new Terminal("alice", new SSHClient(), true);
                var b = new Terminal("bob")) {
            assertTrue(a.run("security-probe restricted", 0).contains("admitted as untrusted"));
            a.rejectOwnCookieAt(b);
            b.rejectOwnCookieAt(a);
            assertTrue(a.run("security-probe restricted", 0).contains("root image and SECURITY denied"));
        }
    }

    /** A native close sends WM_DELETE_WINDOW to the reparented client while twm survives. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.extensions", matches = "true")
    void managedClose() throws Exception {
        try (var a = new Terminal("alice")) {
            a.run("twm -f /dev/null >~/ticket08-twm.log 2>&1 & echo $! >~/ticket08-twm.pid", 0);
            Thread.sleep(500);
            try (var appSession = a.ssh.startSession();
                    var app = appSession.exec("DISPLAY=" + a.address + " timeout 12 ui-events managed");
                    var output = new BufferedReader(new InputStreamReader(app.getInputStream(), StandardCharsets.US_ASCII))) {
                String stage = nativeWindow(app);
                String id = output.readLine();
                assertNotNull(id);
                assertTrue(id.matches("[0-9]+"));
                boolean managed = false;
                for (int attempt = 0; attempt < 20; attempt++) {
                    String properties = a.run("xprop -id " + id + " WM_STATE WM_PROTOCOLS 2>/dev/null || true", 0);
                    if (properties.contains("Normal") && properties.contains("WM_DELETE_WINDOW")) {
                        managed = true;
                        break;
                    }
                    Thread.sleep(125);
                }
                assertTrue(managed, () -> "twm did not set WM_STATE for " + id);
                nativeTool("ui-events", stage);
                app.join(5, TimeUnit.SECONDS);
                assertEquals(0, app.getExitStatus());
                assertEquals("closed", output.readLine());
                a.run("kill -0 $(cat ~/ticket08-twm.pid)", 0);
                a.vendor();
            } finally {
                a.run("kill $(cat ~/ticket08-twm.pid) 2>/dev/null || true", 0);
            }
        }
    }

    /** Drives a genuine GTK 3 text entry, paste and dialog response across SSH. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.extensions", matches = "true")
    void gtkEntry() throws Exception {
        try (var a = new Terminal("alice");
                var selection = a.ssh.startSession();
                var clip = selection.exec("DISPLAY=" + a.address
                        + " timeout 20 sh -c 'printf GtkClip | xclip -selection clipboard -in -quiet'");
                var session = a.ssh.startSession();
                var cmd = session.exec("DISPLAY=" + a.address + " GDK_BACKEND=x11 timeout 20 zenity --entry"
                        + " --title=Ticket08Gtk --width=360 --text='GTK X11 text'")) {
            String stage = nativeWindow(cmd);
            var before = toolkitBounds(a, "Ticket08Gtk");
            recordToolkitFrame(stage, "gtk", before);
            focusToolkit(stage, before);
            nativeTool("xdotool", "type", "--delay", "45", "Typed");
            nativeTool("xdotool", "key", "ctrl+v");
            Thread.sleep(350);
            if (cmd.getExitStatus() != null)
                fail("GTK exited during entry: " + new String(cmd.getErrorStream().readAllBytes(),
                        StandardCharsets.UTF_8));
            int[] resized = resizeToolkit(a, stage, "Ticket08Gtk", before[2]);
            recordToolkitFrame(stage, "gtk", resized);
            nativeTool("xdotool", "key", "Return");
            cmd.join(6, TimeUnit.SECONDS);
            assertEquals(0, cmd.getExitStatus(), () -> "GTK dialog did not accept input");
            assertEquals("TypedGtkClip", new String(cmd.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8).strip());
        }
    }

    /** Drives an actual Qt 5 terminal through its XCB backend and checks remote shell input. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.extensions", matches = "true")
    void qtTerminal() throws Exception {
        try (var a = new Terminal("alice")) {
            a.run("printf '%s\\n' 'echo Qt X11 text' 'read -r value'"
                    + " 'printf \"%s\" \"$value\" > \"$HOME/ticket08-qt-input\"' > \"$HOME/ticket08-qt.sh\"", 0);
            try (var selection = a.ssh.startSession();
                    var clip = selection.exec("DISPLAY=" + a.address
                            + " timeout 20 sh -c 'printf QtClip | xclip -selection clipboard -in -quiet'");
                    var session = a.ssh.startSession();
                    var cmd = session.exec("DISPLAY=" + a.address
                            + " QT_QPA_PLATFORM=xcb QT_X11_NO_MITSHM=1 dbus-run-session --"
                            + " timeout 20 qterminal -e 'sh ticket08-qt.sh'")) {
                String stage = nativeWindow(cmd);
                var before = toolkitBounds(a, "qterminal");
                recordToolkitFrame(stage, "qt", before);
                focusToolkit(stage, resizeToolkit(a, stage, "qterminal", before[2]));
                nativeTool("xdotool", "type", "--delay", "45", "Typed");
                nativeTool("xdotool", "key", "ctrl+shift+v");
                Thread.sleep(350);
                nativeTool("xdotool", "key", "Return");
                assertEquals("TypedQtClip", a.run("for attempt in 1 2 3 4 5; do"
                        + " test -f ~/ticket08-qt-input && break; sleep .2; done; cat ~/ticket08-qt-input", 0));
            }
        }
    }

    /** Requires a change in the toolkit's X geometry after resizing the native stage. */
    private static int[] resizeToolkit(Terminal a, String stage, String name, int oldWidth) throws Exception {
        nativeTool("xdotool", "windowsize", stage, "850", "620");
        for (int i = 0; i < 10; i++) {
            int[] bounds = toolkitBounds(a, name);
            if (bounds[2] != oldWidth) return bounds;
            Thread.sleep(125);
        }
        throw new AssertionError("Toolkit did not receive the stage resize: " + name);
    }

    /** Resolves the local position of the toolkit's own X window on the virtual screen. */
    private static int[] toolkitBounds(Terminal a, String window) throws Exception {
        for (int attempt = 0; attempt < 20; attempt++) {
            String selector = window.equals("qterminal")
                    ? "id=$(xwininfo -root -tree | awk 'tolower($0) ~ /qterminal/ && "
                            + "$0 ~ /[0-9][0-9][0-9]x[0-9][0-9][0-9]/ {print $1; exit}'); "
                            + "xwininfo -id \"$id\""
                    : "xwininfo -name Ticket08Gtk";
            String info = a.run(selector + " 2>/dev/null || true", 0);
            var fields = java.util.regex.Pattern.compile(
                    "(?:Absolute upper-left X|Absolute upper-left Y|Width|Height):\\s*(-?\\d+)")
                    .matcher(info);
            int[] bounds = fields.results().limit(4).mapToInt(field -> Integer.parseInt(field.group(1))).toArray();
            if (bounds.length == 4 && bounds[2] > 30 && bounds[3] > 30) return bounds;
            Thread.sleep(100);
        }
        throw new AssertionError("Toolkit window was not found: " + window + "\n"
                + a.run("xwininfo -root -tree", 0));
    }

    /** Saves the displayed application and checks that its region has visible light and dark pixels. */
    private static void recordToolkitFrame(String stage, String name, int[] bounds) throws Exception {
        Path screenshot = Path.of("target", "ticket08-" + name + ".png").toAbsolutePath();
        for (int attempt = 0; attempt < 20; attempt++) {
            nativeTool("import", "-window", stage, screenshot.toString());
            var image = javax.imageio.ImageIO.read(screenshot.toFile());
            int dark = 0, light = 0;
            for (int y = Math.max(0, bounds[1] + 8); y < Math.min(image.getHeight(), bounds[1] + bounds[3]); y++) {
                for (int x = Math.max(0, bounds[0] + 8); x < Math.min(image.getWidth(), bounds[0] + bounds[2]); x++) {
                    int rgb = image.getRGB(x, y) & 0xffffff;
                    if (rgb < 0x303030) dark++;
                    if (rgb > 0xdddddd) light++;
                }
            }
            if (dark > 10 && light > 50) return;
            Thread.sleep(100);
        }
        fail("No visible toolkit content in " + screenshot);
    }

    /** Sends native input only over the toolkit window on the dedicated display. */
    private static void focusToolkit(String stage, int[] bounds) throws Exception {
        nativeTool("xdotool", "windowfocus", stage, "mousemove", "--window", stage,
                Integer.toString(bounds[0] + bounds[2] / 2),
                Integer.toString(bounds[1] + bounds[3] / 2), "click", "1");
    }

    /** A real Xlib application observes native focus, input, resize and close on separate stages. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.rootless", matches = "true")
    void rootlessWindows(boolean restricted) throws Exception {
        try (var a = new Terminal("alice", new SSHClient(), restricted, true);
                var session = a.ssh.startSession();
                var app = session.exec("DISPLAY=" + a.address + " timeout 30 rootless-client");
                var output = new BufferedReader(new InputStreamReader(app.getInputStream(), StandardCharsets.US_ASCII))) {
            assertEquals("ready", output.readLine());
            String main = nativeWindow(app, "^WeirdX: Rootless main$");
            String dialog = nativeWindow(app, "^WeirdX: Rootless dialog$");
            assertNotEquals(main, dialog);
            assertNativeOwner(dialog, main);
            int scale = Integer.parseInt(System.getenv().getOrDefault("GDK_SCALE", "1"));
            rootlessInput(main, "m", scale);
            expectRootless(output, "focus main");
            expectRootless(output, "button main 25 40");
            expectRootless(output, "key main m");
            rootlessInput(dialog, "d", scale);
            expectRootless(output, "focus dialog");
            expectRootless(output, "button dialog 25 40");
            expectRootless(output, "key dialog d");
            nativeTool("xdotool", "windowsize", dialog, "" + 270 * scale, "" + 145 * scale);
            expectRootless(output, "size dialog 270 145");
            rootlessInput(main, "s", scale);
            expectRootless(output, "focus main");
            expectRootless(output, "size main 420 260");
            assertNativeSize(main, 420 * scale, 260 * scale);
            nativeTool("xdotool", "windowsize", main, "" + 760 * scale, "" + 500 * scale);
            expectRootless(output, "size main 760 500");
            assertRightEdgePainted(main, scale);
            nativeTool("ui-events", dialog);
            expectRootless(output, "close dialog");
            assertStageGone("^WeirdX: Rootless dialog$");
            rootlessInput(main, "r", scale);
            expectRootless(output, "key main r");
            nativeTool("ui-events", main);
            expectRootless(output, "close main");
            app.join(5, TimeUnit.SECONDS);
            assertEquals(0, app.getExitStatus());
            assertStageGone("^WeirdX: Rootless main$");
            a.vendor();
        }
    }

    /** Requires a client-side ConfigureWindow to resize its native stage. */
    private static void assertNativeSize(String stage, int width, int height) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            var geometry = new ProcessBuilder("xdotool", "getwindowgeometry", "--shell", stage).start();
            if (geometry.waitFor(1, TimeUnit.SECONDS) && geometry.exitValue() == 0) {
                var fields = new String(geometry.getInputStream().readAllBytes(), StandardCharsets.US_ASCII)
                        .lines().toList();
                if (fields.contains("WIDTH=" + width) && fields.contains("HEIGHT=" + height)) return;
            }
            geometry.destroyForcibly();
            Thread.sleep(100);
        }
        fail("The native stage did not reach " + width + " × " + height);
    }

    /** Checks drawable pixels beyond the original virtual root after the native resize. */
    private static void assertRightEdgePainted(String stage, int scale) throws Exception {
        var image = Path.of("target", "rootless-resize-" + scale + "x.png");
        int x = 710 * scale, y = 460 * scale;
        int color = -1;
        for (int attempt = 0; attempt < 20; attempt++) {
            nativeTool("import", "-window", stage, image.toString());
            var pixels = javax.imageio.ImageIO.read(image.toFile());
            if (pixels.getWidth() > x && pixels.getHeight() > y) {
                color = pixels.getRGB(x, y) & 0xffffff;
                if (color == 0x446688) return;
            }
            Thread.sleep(100);
        }
        fail("No test rectangle at " + x + "," + y + " in " + image + ", pixel=" + color);
    }

    /** Drives a real GTK X11 application with a modal dialog mapped to an owned stage. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.rootless", matches = "true")
    void rootlessGtk() throws Exception {
        try (var a = new Terminal("alice", new SSHClient(), false, true);
                var session = a.ssh.startSession();
                var app = session.exec("DISPLAY=" + a.address + " GDK_BACKEND=x11 timeout 25 rootless-gtk");
                var output = new BufferedReader(new InputStreamReader(app.getInputStream(), StandardCharsets.US_ASCII))) {
            String version = output.readLine();
            assertNotNull(version);
            assertTrue(version.startsWith("GTK 3."), version);
            System.out.println(version);
            String main = nativeWindow(app, "^WeirdX: Rootless GTK main$");
            String dialog = nativeWindow(app, "^WeirdX: Rootless GTK dialog$");
            assertNativeOwner(dialog, main);
            String scale = System.getenv().getOrDefault("GDK_SCALE", "1");
            nativeTool("import", "-window", dialog, "target/rootless-gtk-dialog-" + scale + "x.png");
            nativeTool("xdotool", "windowfocus", dialog, "type", "--delay", "45", "Fx42");
            nativeTool("xdotool", "key", "Return");
            expectRootless(output, "gtk accepted Fx42");
            assertStageGone("^WeirdX: Rootless GTK dialog$");
            nativeTool("import", "-window", main, "target/rootless-gtk-main-" + scale + "x.png");
            nativeTool("ui-events", main);
            expectRootless(output, "gtk main closed");
            app.join(5, TimeUnit.SECONDS);
            assertEquals(0, app.getExitStatus());
            a.vendor();
        }
    }

    /** Drives the toolkits' own menus and tooltips over SSH and checks their native pixels and dismissal. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"GTK", "Qt"})
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.rootless", matches = "true")
    void rootlessPopups(String toolkit) throws Exception {
        String program = "popup-" + toolkit.toLowerCase(java.util.Locale.ROOT);
        String title = "Rootless " + toolkit + " popups";
        try (var a = new Terminal("alice", new SSHClient(), false, true);
                var session = a.ssh.startSession();
                var app = session.exec("DISPLAY=" + a.address + " GDK_BACKEND=x11 QT_QPA_PLATFORM=xcb timeout 32 " + program);
                var output = new BufferedReader(new InputStreamReader(app.getInputStream(), StandardCharsets.US_ASCII))) {
            String main = nativeWindow(app, "^WeirdX: " + title + "$");
            String version = assertTimeoutPreemptively(java.time.Duration.ofSeconds(4), output::readLine);
            assertNotNull(version);
            assertTrue(version.startsWith(toolkit + " "), version);
            System.out.println(version);
            int scale = Integer.parseInt(System.getenv().getOrDefault("GDK_SCALE", "1"));
            nativeTool("xdotool", "windowmove", main, "" + 210 * scale, "" + 140 * scale, "windowfocus", main);
            Rectangle local = nativeBounds(main);
            Rectangle remote = xBounds(a.run("xwininfo -name '" + title + "'", 0));
            hoverTooltip(main, scale);
            Rectangle tip = popupBounds(a, app, local, remote, scale);
            assertPopupPixels(tip, program + "-tooltip", scale, true);
            nativeTool("xdotool", "mousemove", "--window", main, "" + 240 * scale, "" + 110 * scale);
            assertPopupPixels(tip, program + "-tooltip", scale, false);

            nativeTool("xdotool", "mousemove", "--window", main, "" + 43 * scale, "" + 168 * scale, "click", "1");
            Rectangle menu = popupBounds(a, app, local, remote, scale);
            assertTrue(menu.y + menu.height > local.y + local.height, "Menu extends past the owner");
            assertPopupPixels(menu, program + "-menu", scale, true);
            nativeTool("xdotool", "mousemove", "" + (menu.x + menu.width / 2),
                    "" + (menu.y + menu.height / 2), "sleep", "0.55", "click", "1");
            expectRootless(output, "menu activated");
            assertPopupPixels(menu, program + "-menu", scale, false);

            nativeTool("xdotool", "mousemove", "--window", main, "" + 43 * scale, "" + 168 * scale, "click", "1");
            assertPopupPixels(menu, program + "-menu", scale, true);
            nativeTool("xdotool", "key", "Escape");
            assertPopupPixels(menu, program + "-menu", scale, false);

            nativeTool("xdotool", "mousemove", "--window", main, "" + 43 * scale, "" + 168 * scale, "click", "1");
            assertPopupPixels(menu, program + "-menu", scale, true);
            // GtkMenu can disregard the first release within its 500 ms opening gesture.
            nativeTool("xdotool", "mousemove", "--window", main, "" + 240 * scale, "" + 110 * scale,
                    "sleep", "0.55", "click", "1");
            assertPopupPixels(menu, program + "-menu", scale, false);

            hoverTooltip(main, scale);
            assertPopupPixels(tip, program + "-tooltip", scale, true);
            nativeTool("xdotool", "mousemove", "--window", main, "" + 240 * scale, "" + 110 * scale);
            assertPopupPixels(tip, program + "-tooltip", scale, false);
            nativeTool("ui-events", main);
            app.join(5, TimeUnit.SECONDS);
            assertEquals(0, app.getExitStatus());
            assertStageGone("^WeirdX: " + title + "$");
        }
    }

    /** Moves from a neutral location onto the tooltip button and leaves the pointer there. */
    private static void hoverTooltip(String stage, int scale) throws Exception {
        nativeTool("xdotool", "mousemove", "--window", stage, "" + 230 * scale, "" + 106 * scale,
                "sleep", "0.12", "mousemove", "--window", stage, "" + 37 * scale, "" + 33 * scale,
                "sleep", "0.12", "mousemove", "--window", stage, "" + 43 * scale, "" + 33 * scale);
    }

    /** Reads the native client-area geometry from the dedicated Xvfb desktop. */
    private static Rectangle nativeBounds(String id) throws Exception {
        var tool = new ProcessBuilder("xwininfo", "-id", id).start();
        assertTrue(tool.waitFor(4, TimeUnit.SECONDS));
        assertEquals(0, tool.exitValue());
        return xBounds(new String(tool.getInputStream().readAllBytes(), StandardCharsets.US_ASCII));
    }

    /** Reads absolute inner coordinates and drawable dimensions from xwininfo. */
    private static Rectangle xBounds(String info) {
        var fields = java.util.regex.Pattern.compile(
                        "(?:Absolute upper-left X|Absolute upper-left Y|Width|Height):\\s*(-?\\d+)")
                .matcher(info).results().limit(4).mapToInt(field -> Integer.parseInt(field.group(1))).toArray();
        assertEquals(4, fields.length, info);
        return new Rectangle(fields[0], fields[1], fields[2], fields[3]);
    }

    /** Finds the toolkit's mapped X popup and derives its expected local owner-relative geometry. */
    private static Rectangle popupBounds(Terminal a, Session.Command app, Rectangle local, Rectangle remote, int scale)
            throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            String info = a.run("for id in $(xwininfo -root -children | awk '$1 ~ /^0x/ {print $1}'); do "
                    + "xwininfo -id \"$id\" 2>/dev/null | awk '/Override Redirect State: yes/{o=1} /Map State: IsViewable/{v=1} "
                    + "/Width:/{w=$2} {s=s $0 \"\\n\"} END {if(o && v && w>20) printf \"%s\", s}'; done", 0);
            if (!info.isBlank()) {
                Rectangle popup = xBounds(info);
                return new Rectangle(local.x + (popup.x - remote.x) * scale,
                        local.y + (popup.y - remote.y) * scale, popup.width * scale, popup.height * scale);
            }
            if (app.getExitStatus() != null)
                fail("Toolkit exited with " + app.getExitStatus() + "\n"
                        + new String(app.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
            Thread.sleep(100);
        }
        throw new AssertionError("The toolkit did not map its override-redirect popup\n"
                + a.run("xwininfo -root -tree", 0));
    }

    /** Requires visible themed pixels and text in the local popup or their removal on dismiss. */
    private static void assertPopupPixels(Rectangle region, String name, int scale, boolean visible) throws Exception {
        var shot = Path.of("target", name + "-" + scale + "x.png");
        var probe = visible ? shot : Path.of("target", "popup-dismissed.png");
        String crop = region.width + "x" + region.height + "+" + region.x + "+" + region.y;
        for (int attempt = 0; attempt < 15; attempt++) {
            nativeTool("import", "-window", "root", "-crop", crop, probe.toString());
            var pixels = javax.imageio.ImageIO.read(probe.toFile());
            int themed = 0, light = 0;
            for (int y = 0; y < pixels.getHeight(); y++) {
                for (int x = 0; x < pixels.getWidth(); x++) {
                    int rgb = pixels.getRGB(x, y);
                    int red = (rgb >>> 16) & 255, green = (rgb >>> 8) & 255, blue = rgb & 255;
                    if (red >= 145 && red - green > 70 && blue - green > 35) themed++;
                    if (red > 225 && green > 225 && blue > 225) light++;
                }
            }
            if (visible ? themed > 30 && light > 10 : themed == 0) return;
            Thread.sleep(100);
        }
        fail("Popup pixels must be " + (visible ? "visible" : "gone") + " at " + region + " in " + probe);
    }

    /** Compares the native transient property with the owning JavaFX stage. */
    private static void assertNativeOwner(String dialog, String main) throws Exception {
        var property = new ProcessBuilder("xprop", "-id", dialog, "WM_TRANSIENT_FOR").start();
        assertTrue(property.waitFor(4, TimeUnit.SECONDS));
        assertEquals(0, property.exitValue());
        assertTrue(new String(property.getInputStream().readAllBytes(), StandardCharsets.US_ASCII)
                .contains("0x" + Long.toHexString(Long.parseLong(main))));
    }

    /** Requires the native stage to disappear after a remote client destroys its window. */
    private static void assertStageGone(String title) throws Exception {
        for (int attempt = 0; attempt < 30; attempt++) {
            var search = new ProcessBuilder("xdotool", "search", "--onlyvisible", "--name", title).start();
            if (search.waitFor(1, TimeUnit.SECONDS) && search.exitValue() == 1) return;
            search.destroyForcibly();
            Thread.sleep(100);
        }
        fail("Stage remained visible: " + title);
    }

    /** Directs physical events exclusively at the chosen native fixture stage. */
    private static void rootlessInput(String stage, String key, int scale) throws Exception {
        nativeTool("xdotool", "windowraise", stage, "windowfocus", stage, "mousemove", "--window", stage,
                "" + 25 * scale, "" + 40 * scale, "click", "1", "key", key);
    }

    /** Waits for the remote application to report the named X11 event. */
    private static void expectRootless(BufferedReader output, String expected) {
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(6), () -> {
            String line;
            while ((line = output.readLine()) != null) {
                System.out.println(line);
                if (line.equals(expected)) return;
            }
            fail("Missing client event: " + expected);
        }, "Missing client event: " + expected);
    }

    /** Native input on the dedicated Xvfb desktop drives a real remote Athena dialog. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.ui", matches = "true")
    void remoteDialog() throws Exception {
        try (var a = new Terminal("alice");
                var session = a.ssh.startSession();
                var cmd =
                        session.exec(
                                "LC_ALL=C xmessage -display "
                                        + a.address
                                        + " -geometry 280x100+20+20 -buttons Cancel:3,Accept:37"
                                        + " -print 'Press Accept'")) {
            int scale = Integer.parseInt(System.getenv().getOrDefault("GDK_SCALE", "1"));
            String window = nativeWindow(cmd);
            var shot = Path.of("target", "xmessage-" + scale + "x.png").toAbsolutePath();
            awaitInk(window, shot, scale, 87, 104, 35, 10);
            nativeTool(
                    "xdotool",
                    "windowfocus",
                    window,
                    "mousemove",
                    "--window",
                    window,
                    Integer.toString(110 * scale),
                    Integer.toString(107 * scale),
                    "click",
                    "1");
            cmd.join(5, TimeUnit.SECONDS);
            assertEquals(37, cmd.getExitStatus());
            assertEquals(
                    "Accept",
                    new String(cmd.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                            .strip());
        }
    }

    /** Checks native keyboard translation using the shell inside a forwarded xterm. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.ui", matches = "true")
    void terminalInput() throws Exception {
        try (var a = new Terminal("alice");
                var session = a.ssh.startSession();
                var cmd =
                        session.exec(
                                "DISPLAY="
                                        + a.address
                                        + " xterm -fn fixed -xrm 'XTerm*renderFont:false' -geometry"
                                        + " 42x10+10+10 -e sh -c 'read value; test \"$value\" ="
                                        + " Fx42 && touch ~/typed'")) {
            int scale = Integer.parseInt(System.getenv().getOrDefault("GDK_SCALE", "1"));
            String w = nativeWindow(cmd);
            nativeTool(
                    "xdotool",
                    "windowfocus",
                    w,
                    "mousemove",
                    "--window",
                    w,
                    "" + 60 * scale,
                    "" + 50 * scale);
            nativeTool("xdotool", "type", "--delay", "60", "Fx42");
            nativeTool("xdotool", "key", "Return");
            cmd.join(6, TimeUnit.SECONDS);
            assertEquals(0, cmd.getExitStatus());
            a.run("test -f ~/typed && rm ~/typed", 0);
        }
    }

    /** Checks that xclock repaints into the enlarged drawable after a native stage resize. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.ui", matches = "true")
    void clockResize() throws Exception {
        try (var a = new Terminal("alice");
                var session = a.ssh.startSession();
                var cmd =
                        session.exec(
                                "DISPLAY="
                                        + a.address
                                        + " xclock -norender -geometry 140x140+10+10")) {
            int scale = Integer.parseInt(System.getenv().getOrDefault("GDK_SCALE", "1"));
            String w = nativeWindow(cmd);
            var shot = Path.of("target", "xclock-" + scale + "x.png").toAbsolutePath();
            awaitInk(w, shot, scale, 17, 58, 18, 45);
            nativeTool("xdotool", "windowsize", w, "" + 800 * scale, "" + 620 * scale);
            awaitInk(w, shot, scale, 165, 40, 120, 190);
            var resized = javax.imageio.ImageIO.read(shot.toFile());
            for (int y=58*scale;y<103*scale;y++) for (int x=17*scale;x<35*scale;x++) {
                assertEquals(0xffffff, resized.getRGB(x,y) & 0xffffff, "Stale clock ticks after resize");
            }
            nativeTool("ui-events", w);
            cmd.join(5, TimeUnit.SECONDS);
            assertEquals(0, cmd.getExitStatus());
        }
    }

    /** Checks coordinates, virtual warp, focus-loss releases, resize and WM close from Xlib. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.ui", matches = "true")
    void nativeEvents() throws Exception {
        try (var a = new Terminal("alice");
                var session = a.ssh.startSession();
                var cmd = session.exec("DISPLAY=" + a.address + " ui-events");
                var lines =
                        new BufferedReader(
                                new InputStreamReader(
                                        cmd.getInputStream(), StandardCharsets.US_ASCII))) {
            int scale = Integer.parseInt(System.getenv().getOrDefault("GDK_SCALE", "1"));
            String w = nativeWindow(cmd);
            nativeTool("xdotool", "mousemove", "3", "4");
            cmd.getOutputStream().write(10);
            cmd.getOutputStream().flush();
            assertEquals("warp 61 65 41 45", lines.readLine());
            var cursor = new ProcessBuilder("xdotool", "getmouselocation", "--shell").start();
            assertTrue(
                    new String(cursor.getInputStream().readAllBytes(), StandardCharsets.US_ASCII)
                            .startsWith("X=3\nY=4\n"));
            nativeTool(
                    "xdotool",
                    "windowfocus",
                    w,
                    "mousemove",
                    "--window",
                    w,
                    "" + 67 * scale,
                    "" + 51 * scale,
                    "keydown",
                    "Shift_L",
                    "mousedown",
                    "1");
            assertEquals("key down 65505 0", lines.readLine());
            assertEquals("button down 1 47 31 1", lines.readLine());
            nativeTool("ui-events", "focus-peer");
            assertEquals("button up 1 47 31 257", lines.readLine());
            assertEquals("key up 65505 1", lines.readLine());
            nativeTool(
                    "xdotool",
                    "mouseup",
                    "1",
                    "keyup",
                    "Shift_L",
                    "windowsize",
                    w,
                    "" + 700 * scale,
                    "" + 520 * scale);
            assertEquals("size 240 160", lines.readLine());
            nativeTool("ui-events", w);
            assertEquals("closed", lines.readLine());
            cmd.join(5, TimeUnit.SECONDS);
            assertEquals(0, cmd.getExitStatus());
        } finally {
            nativeTool("xdotool", "mouseup", "1", "keyup", "Shift_L");
        }
    }

    /** Waits for the visible helper stage or reports an early remote program exit. */
    private static String nativeWindow(Session.Command cmd) throws Exception {
        return nativeWindow(cmd, "^WeirdX private display$");
    }

    /** Resolves a visible native window created by the helper. */
    private static String nativeWindow(Session.Command cmd, String title) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (cmd.getExitStatus() != null)
                fail(new String(cmd.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
            var search =
                    new ProcessBuilder(
                                    "xdotool",
                                    "search",
                                    "--onlyvisible",
                                    "--name",
                                    title)
                            .start();
            if (search.waitFor(1, TimeUnit.SECONDS) && search.exitValue() == 0)
                return new String(search.getInputStream().readAllBytes(), StandardCharsets.US_ASCII)
                        .lines()
                        .findFirst()
                        .orElseThrow();
            Thread.sleep(100);
        }
        throw new AssertionError("JavaFX stage did not open: " + title);
    }

    /** Runs a bounded native desktop action in the isolated qualification container. */
    private static void nativeTool(String... args) throws Exception {
        var tool = new ProcessBuilder(args).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            assertTrue(tool.waitFor(4, TimeUnit.SECONDS), args[0]);
            assertEquals(0, tool.exitValue(), args[0]);
        } finally {
            tool.destroyForcibly();
        }
    }

    /** Require actual glyph pixels inside the button before delivering a click. */
    private static void awaitInk(String window, Path shot, int scale, int x, int y, int w, int h)
            throws Exception {
        for (int i = 0; i < 40; i++) {
            nativeTool("import", "-window", window, shot.toString());
            var image = javax.imageio.ImageIO.read(shot.toFile());
            int dark = 0, light = 0;
            for (int j = y * scale; j < (y + h) * scale; j++)
                for (int k = x * scale; k < (x + w) * scale; k++) {
                    int rgb = image.getRGB(k, j) & 0xffffff;
                    if ((rgb & 255) < 100 && ((rgb >>> 8) & 255) < 100 && (rgb >>> 16) < 100)
                        dark++;
                    if (rgb == 0xffffff) light++;
                }
            if (dark >= 10 * scale && light >= 50 * scale) return;
            Thread.sleep(100);
        }
        fail("No rendered text at expected position in " + shot);
    }

    /** Holds one authenticated client's next response at the actual SSH channel write boundary. */
    private static final class PausedWriter extends SSHClient {
        final AtomicBoolean armed = new AtomicBoolean();
        final CountDownLatch blocked = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);

        @Override public X11Forwarder registerX11Forwarder(ConnectListener listener) {
            return super.registerX11Forwarder(channel -> {
                var out = new FilterOutputStream(channel.getOutputStream()) {
                    @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                        if (armed.compareAndSet(true, false)) {
                            blocked.countDown();
                            try {
                                if (!resume.await(8, TimeUnit.SECONDS)) throw new IOException("Fixture stalled");
                            } catch (InterruptedException cancelled) {
                                Thread.currentThread().interrupt();
                                throw new InterruptedIOException("Channel cancelled");
                            }
                        }
                        out.write(bytes, offset, length);
                    }
                };
                listener.gotConnect(replaceStream(channel, "getOutputStream", out));
            });
        }
    }

    /** Replaces exactly one stream accessor on an otherwise real SSHJ forwarded channel. */
    private static Channel.Forwarded replaceStream(Channel.Forwarded channel, String accessor, Object stream) {
        return (Channel.Forwarded) Proxy.newProxyInstance(IsolationTest.class.getClassLoader(),
                new Class<?>[]{Channel.Forwarded.class}, (proxy, method, args) -> {
                    if (method.getName().equals(accessor)) return stream;
                    try {
                        return method.invoke(channel, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    /** Delays delivery of legitimate setup frames to exercise the two pending-setup slots and timeout. */
    @Test void pendingSetupLimitAndDeadline() throws Exception {
        var waiting = new CountDownLatch(2);
        var allow = new CountDownLatch(1);
        var ssh = new SSHClient() {
            @Override public X11Forwarder registerX11Forwarder(ConnectListener listener) {
                return super.registerX11Forwarder(channel -> {
                    var delayed = new FilterInputStream(channel.getInputStream()) {
                        @Override public int read(byte[] b, int off, int len) throws IOException {
                            if (allow.getCount() > 0) {
                                waiting.countDown();
                                try {
                                    if (!allow.await(10, TimeUnit.SECONDS)) throw new IOException("Fixture timeout");
                                } catch (InterruptedException deadline) {
                                    throw new InterruptedIOException("Setup deadline");
                                }
                            }
                            return super.read(b, off, len);
                        }
                    };
                    listener.gotConnect(replaceStream(channel, "getInputStream", delayed));
                });
            }
        };
        try (var a = new Terminal("alice", ssh); var b = new Terminal("bob");
             var s1 = ssh.startSession(); var s2 = ssh.startSession();
             var first = s1.exec("display-probe " + a.address); var second = s2.exec("display-probe " + a.address)) {
            assertTrue(waiting.await(3, TimeUnit.SECONDS));
            a.run("display-probe \"$DISPLAY\"", 1);
            assertTrue(b.vendor().startsWith("VENDOR=WeirdX-"));
            first.join(7, TimeUnit.SECONDS);
            second.join(1, TimeUnit.SECONDS);
            assertEquals(1, first.getExitStatus());
            assertEquals(1, second.getExitStatus());
            assertEquals(2, a.display.rejected.get());
            allow.countDown();
            assertTrue(a.vendor().startsWith("VENDOR=WeirdX-"));
        } finally {
            allow.countDown();
        }
    }

    /** Two clients share real pixels on A while B remains independent, during a stalled reply and after abort. */
    @Test void slowAndAbortedClient() throws Exception {
        var writer = new PausedWriter();
        try (var a = new Terminal("alice", writer); var b = new Terminal("bob")) {
            a.send("shared-client \"$DISPLAY\" produce; printf 'PRODUCER-%d\\n' $?\n");
            String ready = a.lines.readLine();
            assertNotNull(ready);
            assertTrue(ready.matches("PIXMAP=[0-9]+"), ready);
            String pixmap = ready.substring(7);
            try (var observer = new Observer(a, pixmap); var independent = new Observer(b, pixmap)) {
                writer.armed.set(true);
                a.send("p\n");
                assertEquals("REPLY-DEFERRED", a.lines.readLine());
                try {
                    assertTrue(writer.blocked.await(3, TimeUnit.SECONDS));
                    observer.check("shared");
                    independent.check("independent");
                } finally {
                    writer.resume.countDown();
                }
                a.send("f\n");
                assertEquals("ROUNDTRIP", a.lines.readLine());
                a.send("a\n");
                assertEquals("PRODUCER-0", a.lines.readLine());
                observer.awaitRetirement();
                independent.check("independent");
                // Unexpected child death on A must leave both the shell and B's open X client responsive.
                var child = ProcessHandle.of(a.display.pid()).orElseThrow();
                assertTrue(child.destroyForcibly());
                child.onExit().get(3, TimeUnit.SECONDS);
                independent.check("independent");
                a.run("display-probe \"$DISPLAY\"", 1);
                assertEquals("alive", a.run("echo alive", 0));
            }
        } finally {
            writer.resume.countDown();
        }
    }

    /** A long-lived Xlib observer on the supplied transport and display. */
    private static final class Observer implements AutoCloseable {
        private final Session session;
        private final Session.Command cmd;
        private final BufferedReader replies;

        Observer(Terminal terminal, String pixmap) throws IOException {
            session = terminal.ssh.startSession();
            try {
                cmd = session.exec("shared-client " + terminal.address + " observe " + pixmap);
                replies = new BufferedReader(new InputStreamReader(cmd.getInputStream(), StandardCharsets.US_ASCII));
                assertEquals("READY", replies.readLine());
            } catch (IOException | AssertionError failure) {
                session.close();
                throw failure;
            }
        }

        /** Checks shared state and imposes an upper bound below the blocked writer's deadline. */
        void check(String mode) throws IOException {
            assertTimeoutPreemptively(java.time.Duration.ofSeconds(2),
                    () -> assertEquals("CHECK-0", query(mode), mode));
        }

        /** Waits for the forwarded disconnect, which can arrive after the producer's shell reports exit. */
        void awaitRetirement() {
            assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () -> {
                String result = query("retired");
                while ("CHECK-2".equals(result)) {
                    Thread.sleep(25);
                    result = query("retired");
                }
                assertEquals("CHECK-0", result, "retired");
            }, "The observer did not see the producer's resources retire");
        }

        /** Sends one observation request and returns its result line. */
        private String query(String mode) throws IOException {
            cmd.getOutputStream().write((mode + "\n").getBytes(StandardCharsets.US_ASCII));
            cmd.getOutputStream().flush();
            return replies.readLine();
        }

        @Override public void close() throws IOException {
            session.close();
        }
    }

    /** Confirms a separately installed server exits when the owner's input pipe closes. */
    @Test void bootstrapAndParentEof() throws Exception {
        Path launcher = Path.of(System.getProperty("x11.launcher"));
        for (boolean ready : List.of(false, true)) {
            var server = LocalX11Server.start(launcher, new byte[16], false, false);
            Process child = server.process();
            try (server) {
                if (ready) {
                    try (var connection = server.connect()) {
                        assertTrue(connection.isConnected());
                    }
                }
                child.getOutputStream().close();
                assertTrue(child.waitFor(5, TimeUnit.SECONDS));
                assertEquals(0, child.exitValue());
            }
        }
    }

    /** At the channel limit a new connection is refused and all existing observers stay usable. */
    @Test void channelLimitAndReuse() throws Exception {
        try (var a = new Terminal("alice")) {
            var observers = new java.util.ArrayList<Observer>();
            try {
                for (int i = 0; i < 8; i++)
                    observers.add(new Observer(a, "99"));
                a.run("display-probe \"$DISPLAY\"", 1);
                for (var observer : observers) observer.check("independent");
            } finally {
                for (var observer : observers) observer.close();
            }
            assertTrue(a.vendor().startsWith("VENDOR=WeirdX-"));
        }
    }

    /** A terminal owns a transport, negotiated session, PTY and helper process. */
    private final class Terminal implements AutoCloseable {
        private final SSHClient ssh;
        private PrivateDisplay display;
        private Session.Shell shell;
        private BufferedReader lines;
        private String address;
        private boolean closed;

        Terminal(String user) throws Exception {
            this(user, new SSHClient());
        }

        Terminal(String user, SSHClient client) throws Exception {
            this(user, client, false);
        }

        /** Opens a real SSH PTY and registers the chosen fixed helper trust policy. */
        Terminal(String user, SSHClient client, boolean restricted) throws Exception {
            this(user, client, restricted, false);
        }

        /** Opens a fixture SSH PTY with the selected trust and presentation. */
        Terminal(String user, SSHClient client, boolean restricted, boolean rootless) throws Exception {
            ssh = connect(client, "known");
            try {
                login(ssh, user);
                Session session = ssh.startSession();
                session.allocatePTY("xterm", 80, 24, 0, 0, Map.of());
                display = new PrivateDisplay(Path.of(System.getProperty("x11.launcher")),
                        ignored -> {}, restricted, rootless);
                display.negotiate(ssh, session);
                shell = session.startShell();
                lines = new BufferedReader(new InputStreamReader(shell.getInputStream(), StandardCharsets.UTF_8));
                run("stty -echo; PS1=''", 0);
                address = run("printenv DISPLAY", 0).strip();
                assertTrue(address.matches("localhost:[0-9]+\\.0"), address);
            } catch (Exception | AssertionError failure) {
                close();
                throw failure;
            }
        }

        /** Collects PTY lines up to a line-delimited exit status, without running a local shell. */
        String run(String command, int expectedStatus) throws IOException {
            shell.getOutputStream().write((command + "; printf '\\nX11PROOF-%d\\n' $?\n").getBytes(StandardCharsets.UTF_8));
            shell.getOutputStream().flush();
            StringBuilder output = new StringBuilder();
            String line;
            while ((line = lines.readLine()) != null) {
                if (line.matches("X11PROOF-[0-9]+")) {
                    assertEquals("X11PROOF-" + expectedStatus, line, output::toString);
                    return output.toString().strip();
                }
                if (output.length() > 16384) throw new IOException("Unexpected fixture output");
                output.append(line).append('\n');
            }
            throw new EOFException("Terminal closed before command completion");
        }

        /** Keeps an Xlib client alive on the PTY while the second display completes its roundtrip. */
        String holdClient() throws IOException {
            send("display-probe \"$DISPLAY\" hold; printf 'X11DONE-%d\\n' $?\n");
            String vendor = lines.readLine();
            assertNotNull(vendor);
            assertTrue(vendor.matches("VENDOR=WeirdX-[0-9a-f-]{36}"), vendor);
            return vendor;
        }

        /** Releases the held client's stdin and waits for its second roundtrip and close. */
        void finishClient() throws IOException {
            send("\n");
            assertEquals("X11DONE-0", lines.readLine());
        }

        /** Writes human terminal input through the SSH PTY. */
        void send(String input) throws IOException {
            shell.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
            shell.getOutputStream().flush();
        }

        /** Reads the current session's display identity. */
        String vendor() throws IOException { return vendorAt(address); }

        /** Requires a completed Xlib roundtrip and reads this helper's public identifier. */
        String vendorAt(String target) throws IOException {
            String result = run("display-probe " + target, 0);
            assertTrue(result.matches("VENDOR=WeirdX-[0-9a-f-]{36}"), result);
            return result;
        }

        /** Explicitly presents the calling session's fixture authorization to the other display. */
        void rejectOwnCookieAt(Terminal other) throws IOException {
            int before = other.display.rejected.get();
            run("xauth extract - \"$DISPLAY\" | display-probe " + other.address + " fixture-auth", 1);
            assertEquals(before + 1, other.display.rejected.get());
        }

        /** A real, running helper must have no TCP listener. */
        void noListener() throws Exception {
            assertTrue(ProcessHandle.of(display.pid()).orElseThrow().isAlive());
            var inspect = new ProcessBuilder("lsof", "-nP", "-a", "-p", Long.toString(display.pid()),
                    "-iTCP", "-sTCP:LISTEN").redirectErrorStream(true).start();
            String output = new String(inspect.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(inspect.waitFor(5, TimeUnit.SECONDS));
            assertEquals("", output);
            assertEquals(1, inspect.exitValue());
        }

        @Override public void close() throws Exception {
            if (closed) return;
            closed = true;
            try { ssh.close(); } finally {
                if (display != null) {
                    display.close();
                    assertTrue(display.pid() == 0 || ProcessHandle.of(display.pid()).isEmpty());
                }
            }
        }
    }

    /** Checks host identity failure, cancellation before authentication, and a real PAM dialogue. */
    @Test void loginControls() throws Exception {
        assertThrows(TransportException.class, () -> connect("unknown"));
        assertThrows(TransportException.class, () -> connect("changed"));
        try (var ssh = connect("known")) {
            ssh.authPassword("interactive", Files.readString(scratch.resolve("interactive")).strip().toCharArray());
            assertTrue(ssh.isAuthenticated());
        }
    }

    /** Cancels an actual in-flight keyboard-interactive prompt before releasing the prompt callback. */
    @Test void cancelDuringLogin() throws Exception {
        var prompted = new CountDownLatch(1);
        var released = new CountDownLatch(1);
        var provider = new ChallengeResponseProvider() {
            @Override public List<String> getSubmethods() { return List.of(); }
            @Override public void init(Resource resource, String name, String instruction) { }
            @Override public char[] getResponse(String prompt, boolean echo) {
                prompted.countDown();
                try {
                    if (!released.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Prompt timed out");
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                }
                return new char[0];
            }
            @Override public boolean shouldRetry() { return false; }
        };
        try (var ssh = connect("known"); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var auth = executor.submit(() -> {
                ssh.auth("interactive", new AuthKeyboardInteractive(provider));
                return ssh.isAuthenticated();
            });
            try {
                assertTrue(prompted.await(5, TimeUnit.SECONDS));
                ssh.getSocket().close();
            } finally {
                released.countDown();
            }
            assertThrows(ExecutionException.class, () -> auth.get(8, TimeUnit.SECONDS));
            // The SSHJ reader updates transport state after the underlying socket closes.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (ssh.isConnected() && System.nanoTime() < deadline) Thread.sleep(10);
            assertFalse(ssh.isConnected());
        }
    }

    /** A server may accept a PTY while refusing x11-req. */
    @Test void forwardingRefused() throws Exception {
        try (var ssh = connect("known"); var display = new PrivateDisplay(Path.of(System.getProperty("x11.launcher")), message -> {}, false, false)) {
            login(ssh, "denied");
            try (var session = ssh.startSession()) {
                session.allocateDefaultPTY();
                assertThrows(ConnectionException.class, () -> display.negotiate(ssh, session));
                try (var command = session.exec("test -z \"$DISPLAY\"")) {
                    command.join(5, TimeUnit.SECONDS);
                    assertEquals(0, command.getExitStatus());
                }
            }
        }
    }
}
