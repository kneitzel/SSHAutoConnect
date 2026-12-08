package de.kneitzel.runtime;

import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.WString;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Adapts the authenticated system display probe to Win32 OpenSSH and TCP X11. */
final class WindowsX11 {
    /** Numeric loopback avoids OpenSSH's xauth rewrite of localhost to unix. */
    private static final String LOOPBACK = "127.0.0.1";
    /** Windows display fallback is limited to X servers on the local machine. */
    private static final Pattern DISPLAY = Pattern.compile(
            "(?:localhost|127\\.0\\.0\\.1)?:(\\d{1,5})(\\.\\d+)?", Pattern.CASE_INSENSITIVE);
    /** Modern Win32 OpenSSH quotes the executable inside its xauth shell command. */
    private static final Pattern XAUTH_PATH = Pattern.compile(
            "[a-zA-Z]:[\\\\/][\\p{L}\\p{N}\\\\/ .()_~\\-]+\\.exe", Pattern.CASE_INSENSITIVE);
    /** Win32 OpenSSH still inserts its temporary xauth file without shell quoting. */
    private static final Pattern TEMP_PATH = Pattern.compile("[a-zA-Z]:[\\\\/][a-zA-Z0-9\\\\/._~\\-]+");
    /** OpenSSH reads the first xauth record and expects the MIT cookie. */
    private static final Pattern COOKIE = Pattern.compile("\\S+\\s+MIT-MAGIC-COOKIE-1\\s+[a-fA-F0-9]{32}\\s*");

    /**
     * Chooses the configured display, process DISPLAY, or standard loopback display zero.
     * @param configured profile display override
     * @param environment local process environment
     * @return normalized loopback TCP address and screen
     * @throws IOException if the address is invalid or not a supported local display
     */
    static String display(String configured, Map<String, String> environment) throws IOException {
        String display = Objects.toString(configured, "").strip();
        if (display.isEmpty()) display = environment(environment, "DISPLAY").strip();
        if (display.isEmpty()) return LOOPBACK + ":0";
        var parsed = DISPLAY.matcher(display);
        if (!parsed.matches() || Integer.parseInt(parsed.group(1)) > 65535 - 6000)
            throw new IOException("Windows system X11 requires a loopback TCP DISPLAY such as 127.0.0.1:0.");
        return LOOPBACK + ":" + parsed.group(1) + Objects.toString(parsed.group(2), "");
    }

    /**
     * Distinguishes an absent candidate from a running endpoint before looking for the X11 tools.
     * @param display normalized loopback TCP display
     * @return whether the loopback listening socket accepted a connection
     */
    static boolean listening(String display) {
        int colon = display.indexOf(':');
        int screen = display.indexOf('.', colon);
        int port = 6000 + Integer.parseInt(display.substring(colon + 1, screen < 0 ? display.length() : screen));
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(LOOPBACK, port), 1_000);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    /**
     * Verifies the configured authority and requires the server to reject an anonymous client.
     * @param xauth installed executable that will also be used by OpenSSH
     * @param client installed xdpyinfo executable
     * @param display normalized loopback TCP display
     * @param environment captured authority context
     * @param trusted whether the requested mode is trusted forwarding
     * @throws IOException if the display cannot be authenticated in the requested mode
     * @throws InterruptedException if a probe process is interrupted
     */
    static void verifyAuthorization(Path xauth, Path client, String display, Map<String, String> environment,
                                    boolean trusted) throws IOException, InterruptedException {
        var configured = new HashMap<>(environment);
        configureDisplay(configured, display);
        var candidate = List.of(client.toString(), "-display", display);
        Path empty = Files.createTempFile("sshautoconnect-empty-auth-", ".xauth");
        try {
            var anonymous = new HashMap<>(configured);
            putEnvironment(anonymous, "XAUTHORITY", empty.toString());
            if (run(candidate, anonymous, false) != null)
                throw new IOException("The Windows X11 display accepts connections without Xauthority.");
            if (!hasCookie(List.of(xauth.toString(), "list", display), configured)
                    || run(candidate, configured, false) == null)
                throw new IOException("The Windows X11 display rejected setup. Check XAUTHORITY and DISPLAY.");
            if (!trusted) verifyUntrusted(xauth, display, configured);
        } finally {
            Files.deleteIfExists(empty);
        }
    }

    /**
     * Proves that the X SECURITY extension can generate a short-lived restricted cookie.
     * @param xauth installed xauth executable
     * @param display normalized loopback TCP display
     * @param environment configured authority environment
     * @throws IOException if the server does not provide usable restricted authorization
     * @throws InterruptedException if xauth is interrupted
     */
    private static void verifyUntrusted(Path xauth, String display, Map<String, String> environment)
            throws IOException, InterruptedException {
        Path authority = Files.createTempFile("sshautoconnect-untrusted-auth-", ".xauth");
        try {
            var args = List.of(xauth.toString(), "-f", authority.toString());
            var generate = new ArrayList<>(args);
            generate.addAll(List.of("generate", display, "MIT-MAGIC-COOKIE-1", "untrusted", "timeout", "10"));
            var list = new ArrayList<>(args);
            list.addAll(List.of("list", display));
            if (run(generate, environment, false) == null || !hasCookie(list, environment))
                throw new IOException("The Windows X11 server could not generate untrusted X SECURITY authorization.");
        } finally {
            Files.deleteIfExists(authority);
        }
    }

    /**
     * Checks the first xauth record without exposing cookie contents to logs or the terminal.
     * @param arguments xauth listing command
     * @param environment local authorization environment
     * @return whether OpenSSH can use the first reported record
     * @throws IOException if the listing does not complete
     * @throws InterruptedException if the listing is interrupted
     */
    private static boolean hasCookie(List<String> arguments, Map<String, String> environment)
            throws IOException, InterruptedException {
        String result = run(arguments, environment, true);
        return result != null && result.lines().findFirst().filter(COOKIE.asMatchPredicate()).isPresent();
    }

    /**
     * Runs one bounded probe without a shell or visible output.
     * @param arguments executable and its arguments
     * @param environment exact child environment
     * @param capture whether to capture the bounded xauth result
     * @return null on a nonzero exit, or the captured output on success
     * @throws IOException if the process cannot start or times out
     * @throws InterruptedException if the process wait is interrupted
     */
    private static String run(List<String> arguments, Map<String, String> environment, boolean capture)
            throws IOException, InterruptedException {
        var builder = new ProcessBuilder(arguments).redirectError(ProcessBuilder.Redirect.DISCARD);
        if (!capture) builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        builder.environment().putAll(environment);
        Process check = builder.start();
        try (var output = check.getInputStream()) {
            check.getOutputStream().close();
            if (!check.waitFor(3, TimeUnit.SECONDS)) throw new IOException("The Windows X11 display probe timed out.");
            if (check.exitValue() != 0) return null;
            return capture ? new String(output.readNBytes(1024), StandardCharsets.UTF_8) : "";
        } finally {
            if (check.isAlive()) check.destroyForcibly();
        }
    }

    /**
     * Locates the Windows OpenSSH client, preferring the Windows optional feature if installed.
     * @param environment local process environment
     * @return absolute executable path
     * @throws IOException if no executable can be located
     */
    static Path ssh(Map<String, String> environment) throws IOException {
        String root = environment(environment, "SystemRoot");
        Path ssh = root.isBlank() ? null : executable(root, "System32/OpenSSH/ssh.exe");
        if (ssh == null) ssh = findExecutable("ssh.exe", environment);
        if (ssh == null) throw new IOException("Windows OpenSSH client not found. Install it or add ssh.exe to PATH.");
        return ssh;
    }

    /**
     * Searches only absolute directories from the Windows PATH for a native executable.
     * @param name executable basename including .exe
     * @param environment local process environment
     * @return matching executable or null
     */
    static Path findExecutable(String name, Map<String, String> environment) {
        for (String segment : environment(environment, "PATH").split(";")) {
            String directory = segment.strip();
            if (directory.startsWith("\"") && directory.endsWith("\"") && directory.length() > 1)
                directory = directory.substring(1, directory.length() - 1);
            Path candidate = executable(directory, name);
            if (candidate != null) return candidate;
        }
        return null;
    }

    /**
     * Checks one Windows directory for an executable.
     * @param directory potential absolute search directory
     * @param name executable name relative to the directory
     * @return matching executable or null
     */
    private static Path executable(String directory, String name) {
        try {
            Path candidate = Path.of(directory).resolve(name);
            return candidate.isAbsolute() && Files.isRegularFile(candidate) && Files.isExecutable(candidate) ? candidate : null;
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    /**
     * Preserves a Windows executable path through OpenSSH's config parser and xauth subprocess.
     * @param path native executable path
     * @return one OpenSSH option argument
     * @throws IOException if the path would be unsafe in Win32 OpenSSH's shell command
     */
    static String xauthOption(String path) throws IOException {
        if (!XAUTH_PATH.matcher(path).matches())
            throw new IOException("Windows X11 requires a local xauth.exe path without shell metacharacters.");
        return "XAuthLocation=\"" + path.replace('\\', '/') + "\"";
    }

    /**
     * Validates the unquoted temp directory Win32 OpenSSH uses for generated cookies.
     * @param environment captured local process environment to configure
     * @throws IOException if Win32 OpenSSH cannot safely use the Windows temporary directory
     */
    static void configureUntrustedTemp(Map<String, String> environment) throws IOException {
        String override = environment(environment, "TMPDIR");
        if (TEMP_PATH.matcher(override).matches()) {
            Path configured = Path.of(override);
            if (Files.isDirectory(configured) && Files.isWritable(configured)) {
                putEnvironment(environment, "TMPDIR", override);
                return;
            }
        }
        Path directory = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        String path = directory.toString();
        if (!TEMP_PATH.matcher(path).matches()) {
            Function shortPath = NativeLibrary.getInstance("kernel32")
                    .getFunction("GetShortPathNameW", Function.ALT_CONVENTION);
            char[] result = new char[32768];
            int length = shortPath.invokeInt(new Object[]{new WString(path), result, result.length});
            if (length > 0 && length < result.length) path = Native.toString(result);
        }
        if (!TEMP_PATH.matcher(path).matches() || !Files.isDirectory(directory) || !Files.isWritable(directory))
            throw new IOException("Untrusted Windows X11 requires a writable temporary directory with a space-free path.");
        putEnvironment(environment, "TMPDIR", path);
    }

    /**
     * Serializes exact arguments using the Windows C runtime's backslash and quote rules.
     * @param arguments OpenSSH executable and arguments
     * @return Windows command line for ConPTY or WinPTY
     */
    static String commandLine(List<String> arguments) {
        var command = new StringBuilder();
        for (String argument : arguments) {
            if (!command.isEmpty()) command.append(' ');
            command.append('"');
            int backslashes = 0;
            for (int i = 0; i < argument.length(); i++) {
                char character = argument.charAt(i);
                if (character == '\\') {
                    backslashes++;
                    continue;
                }
                command.append("\\".repeat(character == '"' ? backslashes * 2 + 1 : backslashes));
                command.append(character);
                backslashes = 0;
            }
            command.append("\\".repeat(backslashes * 2)).append('"');
        }
        return command.toString();
    }

    /**
     * Reads a key without depending on the casing recorded in a copied Windows environment.
     * @param environment Windows process environment
     * @param name variable name
     * @return current value, or empty
     */
    private static String environment(Map<String, String> environment, String name) {
        return environment.entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue)
                .findFirst().orElse("");
    }

    /**
     * Shares the exact display and authority context with Xlib and OpenSSH.
     * @param environment target child environment
     * @param display normalized loopback TCP display
     */
    static void configureDisplay(Map<String, String> environment, String display) {
        putEnvironment(environment, "DISPLAY", display);
        // Xlib's Windows ports can use case-sensitive POSIX environment lookup.
        String authority = environment(environment, "XAUTHORITY");
        if (!authority.isEmpty()) putEnvironment(environment, "XAUTHORITY", authority);
    }

    /**
     * Replaces any case variant so the child sees a single canonical variable.
     * @param environment target child environment
     * @param name uppercase variable name
     * @param value new value
     */
    static void putEnvironment(Map<String, String> environment, String name, String value) {
        environment.keySet().removeIf(name::equalsIgnoreCase);
        environment.put(name, value);
    }

    /** All state belongs to the caller's display and process environment. */
    private WindowsX11() {}
}
