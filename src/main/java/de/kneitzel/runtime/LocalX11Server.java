package de.kneitzel.runtime;

import de.kneitzel.Launcher;
import javafx.application.Platform;
import javafx.beans.Observable;

import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.UnixDomainSocketAddress;
import java.net.URISyntaxException;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Owns a separately installed X11 server process and its per-display local endpoint. */
final class LocalX11Server implements AutoCloseable {
    /** Name of the optional external launcher. */
    private static final String NAME = "SSHAutoConnect-WeirdX";

    /** Filename of the optional standalone server JAR in the app image. */
    private static final String SERVER_JAR = "sshautoconnect-weirdx-standalone.jar";

    /** Local server authentication method. */
    static final String AUTHENTICATION = "MIT-MAGIC-COOKIE-1";

    /** Retained desktop variables needed by JavaFX on the supported platforms. */
    private static final Set<String> DISPLAY_ENVIRONMENT = Set.of("DISPLAY", "XAUTHORITY", "WAYLAND_DISPLAY",
            "XDG_RUNTIME_DIR", "GDK_SCALE", "HOME", "SystemRoot", "SYSTEMROOT", "USERPROFILE",
            "LOCALAPPDATA", "TEMP", "TMP");

    /** Bounded time for the optional executable to create its listening socket. */
    private static final long STARTUP_NANOS = TimeUnit.SECONDS.toNanos(5);

    /** Owner-only directory holding the socket and Xauthority. */
    private final Path directory;

    /** Socket address for the independent X11 server. */
    private final UnixDomainSocketAddress address;

    /** Child process with no SSH transport or credentials. */
    private final Process process;

    /** Whether the selected keyboard features require the helper's acknowledgement. */
    private final boolean awaitKeyboard;

    /** Reports that the installed helper rejected the requested keyboard configuration. */
    static final class UnsupportedKeyboardException extends IOException {
        /** Provides an actionable diagnostic without exposing the private settings path. */
        UnsupportedKeyboardException() {
            super("WeirdX did not accept the requested keyboard layout or rules. Install the matching WeirdX keyboard build.");
        }
    }

    /**
     * Records a successful process launch.
     * @param directory owner-only server directory
     * @param socket listening socket path
     * @param process launched standalone server
     * @param awaitKeyboard whether the server must acknowledge the keyboard configuration
     */
    private LocalX11Server(Path directory, Path socket, Process process, boolean awaitKeyboard) {
        this.directory = directory;
        this.address = UnixDomainSocketAddress.of(socket);
        this.process = process;
        this.awaitKeyboard = awaitKeyboard;
    }

    /**
     * Discovers an explicit standalone helper, the app-image JAR, or a separately installed launcher.
     * @return the selected launcher or JAR, or null when unavailable
     */
    static Path discover() {
        return discover(classJar(Launcher.class));
    }

    /**
     * Looks up WeirdX relative to a packaged application JAR.
     * @param applicationJar the application JAR, or null outside an app image
     * @return the selected launcher or JAR, or null when unavailable
     */
    static Path discover(Path applicationJar) {
        String configured = System.getProperty("sshautoconnect.weirdx.launcher", System.getenv("SSHAUTOCONNECT_WEIRDX"));
        if (configured != null && !configured.isBlank()) {
            Path path = absolutePath(configured);
            if (path == null) return null;
            boolean available = standaloneJar(path) ? readableJar(path) : executable(path);
            return available ? path : null;
        }
        if (applicationJar != null) {
            Path server = applicationJar.getParent().resolve("lib").resolve(SERVER_JAR);
            if (readableJar(server)) return server;
        }
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        if (os.startsWith("mac")) {
            String bundle = NAME + ".app/Contents/MacOS/" + NAME;
            for (Path applications : List.of(Path.of(System.getProperty("user.home"), "Applications"),
                    Path.of("/Applications"))) {
                Path launcher = applications.resolve(bundle);
                if (executable(launcher)) return launcher;
            }
        }
        String path = System.getenv("PATH");
        if (path == null) return null;
        String executable = os.startsWith("win") ? NAME + ".exe" : NAME;
        for (String entry : path.split(Pattern.quote(File.pathSeparator))) {
            Path directory = absolutePath(entry);
            if (directory == null) continue;
            Path candidate = directory.resolve(executable);
            if (executable(candidate)) return candidate;
        }
        return null;
    }

    /** Parses a launcher or search directory without accepting relative or malformed paths. */
    private static Path absolutePath(String value) {
        try {
            Path path = Path.of(value);
            return path.isAbsolute() ? path : null;
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    /** Checks whether a path names an installed launcher. */
    private static boolean executable(Path path) {
        return Files.isRegularFile(path) && Files.isExecutable(path);
    }

    /**
     * Tests whether the path names the standalone WeirdX server JAR.
     * @param path configured or discovered file
     * @return whether the filename identifies the standalone server JAR
     */
    private static boolean standaloneJar(Path path) {
        return path.getFileName() != null && path.getFileName().toString().equals(SERVER_JAR);
    }

    /**
     * Checks that Java can read a standalone server JAR without requiring its execute bit.
     * @param path potential standalone server JAR
     * @return whether the file is a readable JAR candidate
     */
    private static boolean readableJar(Path path) {
        return Files.isRegularFile(path) && Files.isReadable(path);
    }

    /**
     * Launches the server with a private socket and independent local authorization.
     * @param launcher path to the standalone WeirdX executable or JAR
     * @param cookie private X11 authorization secret
     * @param restricted whether forwarded clients use restricted authorization
     * @param rootless whether to open one native stage per managed window
     * @param keyboard immutable settings of this integrated display
     * @return running server with ownership of the private directory
     * @throws IOException if setup files or the server process cannot be created
     */
    static LocalX11Server start(Path launcher, byte[] cookie, boolean restricted, boolean rootless,
                                X11Keyboard keyboard) throws IOException {
        Path directory = privateDirectory();
        try {
            Path authority = directory.resolve("auth");
            Path socket = directory.resolve("X");
            writeAuthority(authority, cookie);
            var command = command(launcher);
            command.addAll(List.of("--socket", socket.toString(),
                    "--authority", authority.toString(), "--exit-on-stdin-eof"));
            if (restricted) command.add("--untrusted");
            if (rootless) command.add("--rootless");
            if (keyboard.enabled()) {
                Path settings = directory.resolve(X11Keyboard.FILE);
                keyboard.write(settings);
                command.add(X11Keyboard.OPTION);
                command.add(settings.toString());
            }
            var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.environment().keySet().retainAll(DISPLAY_ENVIRONMENT);
            return new LocalX11Server(directory, socket, builder.start(), keyboard.enabled());
        } catch (IOException | RuntimeException failure) {
            try { deleteDirectory(directory); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    /**
     * Builds a child command with only WeirdX and the two JavaFX modules it needs.
     * @param launcher selected standalone server JAR or executable
     * @return mutable command for appending the existing X11 options
     * @throws IOException if the app image lacks its Java launcher or JavaFX modules
     */
    private static ArrayList<String> command(Path launcher) throws IOException {
        if (!standaloneJar(launcher))
            return new ArrayList<>(List.of(launcher.toString()));

        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        Path java = Path.of(System.getProperty("java.home"), "bin", os.startsWith("win") ? "java.exe" : "java");
        if (!executable(java)) throw new IOException("Java launcher missing from the SSHAutoConnect runtime");
        Path base = classJar(Observable.class);
        Path graphics = classJar(Platform.class);
        if (base == null || graphics == null) throw new IOException("JavaFX modules missing from the app image");
        return new ArrayList<>(List.of(java.toString(), "-Xmx64m",
                "-Djava.awt.headless=" + !os.startsWith("mac"),
                "--module-path", base + File.pathSeparator + graphics,
                "--add-modules", "javafx.graphics", "--enable-native-access=javafx.graphics",
                "-jar", launcher.toString()));
    }

    /**
     * Identifies the JAR that supplied an application or JavaFX class.
     * @param type class whose code source locates a packaged dependency
     * @return absolute path to the JAR, or null if the class is loaded from elsewhere
     */
    private static Path classJar(Class<?> type) {
        var source = type.getProtectionDomain().getCodeSource();
        if (source == null || !"file".equals(source.getLocation().getProtocol())) return null;
        try {
            Path jar = Path.of(source.getLocation().toURI());
            return Files.isRegularFile(jar) ? jar : null;
        } catch (URISyntaxException ignored) {
            return null;
        }
    }

    /** Opens a fresh stream, waiting for the listener on first use while the process is alive. */
    SocketChannel connect() throws IOException {
        long expires = System.nanoTime() + STARTUP_NANOS;
        while (process.isAlive()) {
            if (keyboardReady() && Files.exists(address.getPath())) {
                try { return SocketChannel.open(address); }
                catch (java.net.ConnectException | java.nio.file.NoSuchFileException notReady) {
                    if (System.nanoTime() - expires >= 0)
                        throw new IOException("Local X11 server did not accept connections", notReady);
                }
            }
            if (System.nanoTime() - expires >= 0) {
                if (!keyboardReady()) throw new UnsupportedKeyboardException();
                throw new IOException("Local X11 server did not create its socket");
            }
            try { Thread.sleep(25); }
            catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Local X11 connection cancelled", stopped);
            }
        }
        if (!keyboardReady()) throw new UnsupportedKeyboardException();
        throw new IOException("Local X11 server exited before accepting a connection");
    }

    /**
     * Checks whether the helper parsed and acknowledged the configured keyboard protocol.
     * @return whether the selected keyboard policy allows connecting to the helper
     */
    private boolean keyboardReady() {
        return !awaitKeyboard || Files.isRegularFile(directory.resolve(X11Keyboard.READY));
    }

    /** Returns the process for exit observation and diagnostic PID reporting. */
    Process process() { return process; }

    /** Creates the private directory atomically with the platform's access controls. */
    private static Path privateDirectory() throws IOException {
        var filesystem = FileSystems.getDefault();
        if (filesystem.supportedFileAttributeViews().contains("posix"))
            return Files.createTempDirectory("sac-x", PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rwx------")));
        var owner = filesystem.getUserPrincipalLookupService().lookupPrincipalByName(System.getProperty("user.name"));
        var access = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
        var acl = new FileAttribute<List<AclEntry>>() {
            @Override public String name() { return "acl:acl"; }
            @Override public List<AclEntry> value() { return List.of(access); }
        };
        return Files.createTempDirectory("sac-x", acl);
    }

    /** Writes a standard FamilyWild Xauthority record in the protected directory. */
    private static void writeAuthority(Path file, byte[] cookie) throws IOException {
        try (var out = new DataOutputStream(Files.newOutputStream(file))) {
            byte[] method = AUTHENTICATION.getBytes(StandardCharsets.US_ASCII);
            out.writeShort(0xffff);
            out.writeShort(0); // Address.
            out.writeShort(0); // Display number.
            out.writeShort(method.length);
            out.write(method);
            out.writeShort(cookie.length);
            out.write(cookie);
        }
    }

    /** Stops the server, bounding both its graceful exit and forced termination. */
    @Override public void close() throws IOException {
        try {
            try { process.getOutputStream().close(); }
            catch (IOException stopped) { if (process.isAlive()) process.destroy(); }
            if (process.onExit().completeOnTimeout(null, 2, TimeUnit.SECONDS).join() == null) {
                process.destroyForcibly();
                if (process.onExit().completeOnTimeout(null, 3, TimeUnit.SECONDS).join() == null)
                    throw new IOException("Local X11 server failed to exit");
            }
        } finally {
            deleteDirectory(directory);
        }
    }

    /** Removes only the files owned by the display. */
    private static void deleteDirectory(Path directory) throws IOException {
        Files.deleteIfExists(directory.resolve("X"));
        Files.deleteIfExists(directory.resolve("auth"));
        Files.deleteIfExists(directory.resolve(X11Keyboard.READY));
        Files.deleteIfExists(directory.resolve(X11Keyboard.FILE));
        Files.deleteIfExists(directory);
    }
}
