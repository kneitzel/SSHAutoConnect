package de.kneitzel.runtime;

import com.pty4j.Command;
import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;

import de.kneitzel.SshConfig;
import de.kneitzel.model.X11Mode;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Runs one foreground OpenSSH client on a local PTY with X11 forwarding enabled. */
public final class X11Terminal {
    /** Windows clients use native executables and TCP display addresses. */
    private static final boolean WINDOWS = File.separatorChar == '\\';
    /** OpenSSH accepts a host or launchd socket followed by a display and optional screen. */
    private static final Pattern DISPLAY =
            Pattern.compile("[a-zA-Z0-9:/._-]*:[0-9]+(?:\\.[0-9]+)?");

    /** OpenSSH passes its xauth pathname to a shell, so use a safe alias for other paths. */
    private static final Pattern SHELL_SAFE_PATH = Pattern.compile("/[a-zA-Z0-9/._-]+");

    /**
     * Starts a resizable OpenSSH process using the selected profile and the local X server. OpenSSH
     * owns authentication prompts, host-key checks and both Xauthority cookies.
     *
     * @param target captured SSH and X11 profile settings
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @return process and PTY owned by the terminal tab
     * @throws IOException if a prerequisite is missing or the client fails to start
     * @throws InterruptedException if local display discovery is interrupted
     */
    public static SshShell open(SshConfig target, int columns, int rows)
            throws IOException, InterruptedException {
        if (WINDOWS) return prepareSystem(target).open(columns, rows);
        Map<String, String> environment = new HashMap<>(System.getenv());
        boolean mac = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("mac");
        Path ssh = sshExecutable(mac, environment);
        String display = localDisplay(target, environment, mac);
        return open(target, columns, rows, environment, mac, ssh, display);
    }

    /** Starts OpenSSH against the exact resolved display used by the automatic probe. */
    private static SshShell open(SshConfig target, int columns, int rows, Map<String, String> environment,
                                 boolean mac, Path ssh, String display) throws IOException {
        validateDisplay(display);
        environment.put("DISPLAY", display);
        environment.put("TERM", "xterm-256color");

        Path xauth = xauthExecutable(target.getXauthPath(), mac, environment);
        if (SHELL_SAFE_PATH.matcher(xauth.toString()).matches())
            return start(target, ssh, xauth, environment, columns, rows, null);

        // OpenSSH checks the executable path and then interpolates it when starting xauth.
        // A private alias supports paths with spaces without passing shell syntax.
        Path alias =
                Files.createTempDirectory(Path.of("/tmp"), "sshautoconnect-xauth-")
                        .resolve("xauth");
        try {
            Files.createSymbolicLink(alias, xauth);
            return start(target, ssh, alias, environment, columns, rows, alias);
        } catch (IOException | RuntimeException e) {
            removeAlias(alias);
            throw e;
        }
    }

    /** Resolves the profile override, environment or launchd display in the same order as OpenSSH. */
    private static String localDisplay(SshConfig target, Map<String, String> environment, boolean mac)
            throws IOException, InterruptedException {
        String display = Objects.toString(target.getX11Display(), "").strip();
        if (display.isEmpty()) display = environment.getOrDefault("DISPLAY", "");
        if (display.isBlank() && mac) display = launchdDisplay();
        return display;
    }

    /**
     * Opens the effective backend with the existing default input policy.
     * @param target captured SSH and X11 profile settings
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param login credentials and cancellation for the integrated backend
     * @return shell using the effective X11 backend
     * @throws IOException if prerequisites are missing or the client cannot start
     * @throws InterruptedException if the discovery or login is cancelled
     */
    public static SshShell openSelected(SshConfig target, int columns, int rows,
                                        PrivateX11Shell.Login login)
            throws IOException, InterruptedException {
        return openSelected(target, columns, rows, login, X11Keyboard.LEGACY);
    }

    /**
     * Selects and opens the effective backend, retaining the exact probe display and authority context.
     * @param target captured SSH and X11 profile settings
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param login credentials and cancellation for the integrated backend
     * @param keyboard per-session integrated display keyboard settings
     * @return shell using the effective X11 backend
     * @throws IOException if prerequisites are missing or the client cannot start
     * @throws InterruptedException if the discovery or login is cancelled
     */
    public static SshShell openSelected(SshConfig target, int columns, int rows,
                                        PrivateX11Shell.Login login, X11Keyboard keyboard)
            throws IOException, InterruptedException {
        if (target.getX11Mode() == X11Mode.WEIRDX_FIRST) {
            try {
                return PrivateX11Shell.openPreferred(target, columns, rows, login, !target.isTrustedX11(), keyboard);
            } catch (PrivateX11Shell.Unavailable unavailable) {
                try { return prepareSystem(target).open(columns, rows); }
                catch (IOException systemFailure) {
                    var failure = new IOException(unavailable.getMessage() + "; system display: "
                            + systemFailure.getMessage(), systemFailure);
                    failure.addSuppressed(unavailable);
                    throw failure;
                }
            }
        }
        Map<String, String> environment = new HashMap<>(System.getenv());
        boolean mac = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("mac");
        String resolved = target.getX11Mode() != X11Mode.AUTOMATIC ? ""
                : WINDOWS ? WindowsX11.display(target.getX11Display(), environment)
                : localDisplay(target, environment, mac);
        Path windowsXauth = WINDOWS && target.getX11Mode() == X11Mode.AUTOMATIC
                ? probeWindows(target, resolved, environment) : null;
        var mode = X11DisplayChoice.select(target, settings -> {
            if (!WINDOWS) return probe(settings, resolved, mac, environment);
            return windowsXauth == null ? X11DisplayChoice.Availability.ABSENT : X11DisplayChoice.Availability.READY;
        });
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("X11 opening cancelled");
        if (mode == X11Mode.PRIVATE || mode == X11Mode.PRIVATE_UNTRUSTED)
            return PrivateX11Shell.open(target, columns, rows, login, mode == X11Mode.PRIVATE_UNTRUSTED, keyboard);
        if (target.getX11Mode() != X11Mode.AUTOMATIC)
            return open(target, columns, rows);
        if (WINDOWS) return windowsDisplay(target, environment, resolved, windowsXauth).open(columns, rows);
        return open(target, columns, rows, environment, mac, sshExecutable(mac, environment), resolved);
    }

    /**
     * Probes the running system display for use by normal terminal tabs on a connected profile.
     * @param target captured settings with the desired managed forwarding trust
     * @return prepared display and OpenSSH context
     * @throws IOException if a usable system X11 server or client cannot be found
     * @throws InterruptedException if discovery is cancelled
     */
    static SystemDisplay prepareSystem(SshConfig target) throws IOException, InterruptedException {
        Map<String, String> environment = new HashMap<>(System.getenv());
        if (WINDOWS) {
            String display = WindowsX11.display(target.getX11Display(), environment);
            return prepareWindows(target, environment, display);
        }
        boolean mac = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("mac");
        String display = localDisplay(target, environment, mac);
        if (probe(target, display, mac, environment) != X11DisplayChoice.Availability.READY)
            throw new IOException("No running system X11 display was found.");
        return new SystemDisplay(target, Map.copyOf(environment), mac, sshExecutable(mac, environment), display, null);
    }

    /**
     * Captures the same executable and authorization context that passed the Windows probe.
     * @param target captured settings with the desired trust policy
     * @param environment local process environment
     * @param display normalized loopback TCP display
     * @return prepared Windows terminal backend
     * @throws IOException if a prerequisite is missing or fails the probe
     * @throws InterruptedException if discovery is cancelled
     */
    private static SystemDisplay prepareWindows(SshConfig target, Map<String, String> environment, String display)
            throws IOException, InterruptedException {
        Path xauth = probeWindows(target, display, environment);
        if (xauth == null) throw new IOException("No running system X11 display was found.");
        return windowsDisplay(target, environment, display, xauth);
    }

    /**
     * Keeps the verified display and executable with the captured OpenSSH environment.
     * @param target captured profile settings
     * @param environment local process environment
     * @param display verified loopback TCP display
     * @param xauth verified Windows xauth executable
     * @return prepared Windows terminal backend
     * @throws IOException if Windows OpenSSH cannot be found
     */
    private static SystemDisplay windowsDisplay(SshConfig target, Map<String, String> environment,
                                                String display, Path xauth) throws IOException {
        WindowsX11.configureDisplay(environment, display);
        WindowsX11.putEnvironment(environment, "TERM", "xterm-256color");
        if (!target.isTrustedX11()) WindowsX11.configureUntrustedTemp(environment);
        return new SystemDisplay(target, Map.copyOf(environment), false,
                WindowsX11.ssh(environment), display, xauth);
    }

    /**
     * Holds a verified X server and the local OpenSSH context for this connection attempt.
     * @param target captured settings with the selected X11 trust policy
     * @param environment local display and authorization environment
     * @param mac whether to use the macOS command search paths
     * @param ssh absolute OpenSSH executable path
     * @param display verified system display address
     * @param windowsXauth verified Windows xauth executable, or null on Unix
     */
    record SystemDisplay(SshConfig target, Map<String, String> environment, boolean mac, Path ssh, String display,
                         Path windowsXauth) {
        /**
         * Opens a new system-forwarded terminal with the verified display and its authority context.
         * @param columns initial terminal width
         * @param rows initial terminal height
         * @return independent OpenSSH shell
         * @throws IOException if its PTY or local OpenSSH process cannot start
         */
        SshShell open(int columns, int rows) throws IOException {
            if (windowsXauth != null)
                return start(target, ssh, windowsXauth, environment, columns, rows, null);
            return X11Terminal.open(target, columns, rows, new HashMap<>(environment), mac, ssh, display);
        }
    }

    /** Resolves the regular OpenSSH client from the same platform sources for both paths. */
    private static Path sshExecutable(boolean mac, Map<String, String> environment) throws IOException {
        Path ssh = findExecutable("ssh", environment);
        if (ssh == null && mac && Files.isExecutable(Path.of("/usr/bin/ssh"))) ssh = Path.of("/usr/bin/ssh");
        if (ssh == null) throw new IOException("OpenSSH client not found. Make ssh available on PATH.");
        return ssh;
    }

    /** Uses a Unix Xlib client with the same DISPLAY, screen and authority environment as OpenSSH. */
    static X11DisplayChoice.Availability probe(SshConfig target, String display, boolean mac,
                                                Map<String, String> environment)
            throws IOException, InterruptedException {
        boolean explicit = target.getX11Display() != null && !target.getX11Display().isBlank();
        if (display.isBlank()) return X11DisplayChoice.Availability.ABSENT;
        if (!DISPLAY.matcher(display).matches()) throw new IOException("Invalid local X11 DISPLAY.");
        boolean localSocket = display.startsWith(":") || display.startsWith("unix:") || display.startsWith("/");
        if (!explicit && !localSocket)
            throw new IOException("Set the display explicitly in the profile before probing a network X11 address.");
        if (!explicit && missingSocket(display)) return X11DisplayChoice.Availability.ABSENT;
        validateDisplay(display);
        xauthExecutable(target.getXauthPath(), mac, environment);
        Path client = mac && executable(Path.of("/opt/X11/bin/xdpyinfo"))
                ? Path.of("/opt/X11/bin/xdpyinfo") : findExecutable("xdpyinfo", environment);
        if (client == null) throw new IOException("Automatic display selection requires xdpyinfo to check X11 authorization.");
        var builder = new ProcessBuilder(client.toString(), "-display", display)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        builder.environment().putAll(environment);
        builder.environment().put("DISPLAY", display);
        Process check = builder.start();
        try {
            if (!check.waitFor(3, TimeUnit.SECONDS)) throw new IOException("The system X11 display probe timed out.");
            if (check.exitValue() == 0) return X11DisplayChoice.Availability.READY;
            if (!explicit && missingSocket(display)) return X11DisplayChoice.Availability.ABSENT;
            throw new IOException("The system X11 display rejected setup or the selected screen is unavailable. Check Xauthority and DISPLAY.");
        } finally {
            if (check.isAlive()) check.destroyForcibly();
        }
    }

    /**
     * Checks Windows display availability and retains the exact xauth executable used.
     * @param target captured profile settings
     * @param display normalized loopback TCP display
     * @param environment local process environment
     * @return verified executable, or null when the implicit local endpoint is absent
     * @throws IOException if an explicitly chosen endpoint or authorization check fails
     * @throws InterruptedException if the authorization check is interrupted
     */
    private static Path probeWindows(SshConfig target, String display, Map<String, String> environment)
            throws IOException, InterruptedException {
        if (!WindowsX11.listening(display)) {
            if (target.getX11Display() != null && !target.getX11Display().isBlank())
                throw new IOException("The configured Windows X11 display is unavailable.");
            return null;
        }
        Path xauth = xauthExecutable(target.getXauthPath(), false, environment);
        WindowsX11.xauthOption(xauth.toString());
        Path client = WindowsX11.findExecutable("xdpyinfo.exe", environment);
        if (client == null) throw new IOException("Windows X11 fallback requires xdpyinfo.exe on PATH.");
        WindowsX11.verifyAuthorization(xauth, client, display, environment, target.isTrustedX11());
        return xauth;
    }

    /** Proves the configured Unix endpoint is absent, including Linux abstract sockets. */
    private static boolean missingSocket(String display) throws IOException {
        if (display.startsWith("/")) {
            int screen = display.indexOf('.', display.lastIndexOf(':'));
            return Files.notExists(Path.of(screen < 0 ? display : display.substring(0, screen)));
        }
        int colon = display.lastIndexOf(':');
        String number = display.substring(colon + 1).split("\\.", 2)[0];
        String path = "/tmp/.X11-unix/X" + number;
        Path linuxSockets = Path.of("/proc/net/unix");
        if (!Files.isReadable(linuxSockets)) return false;
        try (var sockets = Files.lines(linuxSockets)) {
            return sockets.noneMatch(line -> line.endsWith(" " + path) || line.endsWith(" @" + path));
        }
    }

    /**
     * Starts the PTY and transfers ownership of any configured xauth alias to its process.
     *
     * @param target captured profile settings
     * @param ssh absolute OpenSSH executable path
     * @param xauth shell-safe executable path passed to OpenSSH
     * @param environment child environment with DISPLAY and terminal type
     * @param columns initial terminal width
     * @param rows initial terminal height
     * @param alias temporary xauth link to remove on exit, or null
     * @return shell with I/O connected to the PTY
     * @throws IOException if the client or PTY cannot start
     */
    private static SshShell start(
            SshConfig target,
            Path ssh,
            Path xauth,
            Map<String, String> environment,
            int columns,
            int rows,
            Path alias)
            throws IOException {
        var argv = WINDOWS ? arguments(target, ssh, WindowsX11.xauthOption(xauth.toString()))
                : arguments(target, ssh, xauth);
        // Win32 OpenSSH quotes the xauth path when its untrusted authorization has an expiry.
        if (WINDOWS && !target.isTrustedX11()) argv.addAll(1, List.of("-o", "ForwardX11Timeout=1200"));
        var command = WINDOWS ? new Command.RawCommandString(WindowsX11.commandLine(argv))
                : new Command.CommandList(argv);
        var process =
                new PtyProcessBuilder(command)
                        .setEnvironment(environment)
                        .setInitialColumns(columns)
                        .setInitialRows(rows)
                        .setRedirectErrorStream(true)
                        .setUseWinConPty(WINDOWS)
                        .start();
        return new LocalShell(process, alias, target.isTrustedX11());
    }

    /**
     * Builds OpenSSH arguments without a command shell. Each tab owns its client and remote PTY.
     *
     * @param target captured SSH and X11 settings
     * @param ssh path to OpenSSH
     * @param xauth validated shell-safe path to the local xauth executable
     * @return individual arguments in execution order
     */
    static List<String> arguments(SshConfig target, Path ssh, Path xauth) {
        return arguments(target, ssh, "XAuthLocation=" + xauth);
    }

    /**
     * Builds the shared OpenSSH option list with the platform's xauth configuration token.
     * @param target captured SSH and X11 settings
     * @param ssh path to OpenSSH
     * @param xauthOption platform-specific OpenSSH xauth configuration token
     * @return arguments in execution order
     */
    private static List<String> arguments(SshConfig target, Path ssh, String xauthOption) {
        List<String> arguments =
                new ArrayList<>(
                        List.of(
                                ssh.toString(),
                                "-tt",
                                target.isTrustedX11() ? "-Y" : "-X",
                                "-o",
                                "ForwardX11Trusted=" + (target.isTrustedX11() ? "yes" : "no"),
                                "-o",
                                xauthOption,
                                "-S",
                                "none",
                                "-o",
                                "ControlMaster=no",
                                "-o",
                                "ControlPersist=no",
                                "-o",
                                "ForkAfterAuthentication=no",
                                "-o",
                                "BatchMode=no",
                                "-p",
                                Integer.toString(target.getPort()),
                                "-l",
                                target.getUsername()));
        String key = target.getPrivateKeyPath();
        if (key != null && !key.isBlank())
            arguments.addAll(
                    List.of(
                            "-i",
                            key.startsWith("~/")
                                    ? Path.of(System.getProperty("user.home"))
                                            .resolve(key.substring(2))
                                            .toString()
                                    : key));
        arguments.addAll(List.of("--", target.getHostname()));
        return arguments;
    }

    /**
     * Checks for a usable display address and the launch socket for an absolute display address.
     *
     * @param display local X11 display
     * @throws IOException if no usable display address is available
     */
    static void validateDisplay(String display) throws IOException {
        if (display.isBlank())
            throw new IOException(
                    "No local X11 display. Start your X server or set a display in the profile.");
        if (!DISPLAY.matcher(display).matches())
            throw new IOException("Invalid local X11 DISPLAY.");
        if (display.startsWith("/")) {
            int screen = display.indexOf('.', display.lastIndexOf(':'));
            Path socket = Path.of(screen < 0 ? display : display.substring(0, screen));
            if (!Files.exists(socket))
                throw new IOException(
                        "Local X11 display socket is unavailable. Start the X server or update the"
                            + " profile display.");
        }
    }

    /**
     * Looks up the XQuartz launch socket for a macOS application opened outside a shell.
     *
     * @return display exported by launchd, or an empty string
     * @throws IOException if launchd output cannot be read
     * @throws InterruptedException if the lookup was cancelled
     */
    private static String launchdDisplay() throws IOException, InterruptedException {
        Process lookup =
                new ProcessBuilder("/bin/launchctl", "getenv", "DISPLAY")
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
        try (InputStream output = lookup.getInputStream()) {
            if (!lookup.waitFor(2, TimeUnit.SECONDS) || lookup.exitValue() != 0) return "";
            return new String(output.readAllBytes(), StandardCharsets.UTF_8).strip();
        } finally {
            if (lookup.isAlive()) lookup.destroyForcibly();
        }
    }

    /**
     * Resolves the profile override or the platform's installed xauth executable.
     *
     * @param override optional absolute xauth path
     * @param mac whether XQuartz is the platform default
     * @param environment command search path
     * @return executable used to arrange local Xauthority
     * @throws IOException if the executable is missing or unusable
     */
    static Path xauthExecutable(String override, boolean mac, Map<String, String> environment)
            throws IOException {
        if (override != null && !override.isBlank()) {
            try {
                Path configured = Path.of(override);
                if (configured.isAbsolute() && executable(configured)) return configured;
            } catch (InvalidPathException ignored) {
                // Report the same configuration diagnostic for malformed and inaccessible paths.
            }
            throw new IOException(
                    "The profile's local xauth path must be an absolute path to an executable"
                        + " file.");
        }
        Path quartz = Path.of("/opt/X11/bin/xauth");
        if (mac && executable(quartz)) return quartz;
        Path xauth = WINDOWS ? WindowsX11.findExecutable("xauth.exe", environment)
                : findExecutable("xauth", environment);
        if (xauth == null)
            throw new IOException(
                    "Local xauth not found for the system display. Install it or set Local xauth executable on the profile's X11 tab.");
        return xauth;
    }

    /**
     * Finds an executable in the application's process environment.
     *
     * @param name executable basename
     * @param environment current process environment
     * @return absolute executable path, or null if unavailable
     */
    private static Path findExecutable(String name, Map<String, String> environment) {
        for (String directory :
                environment.getOrDefault("PATH", "").split(Pattern.quote(File.pathSeparator))) {
            if (directory.isBlank()) continue;
            try {
                Path candidate = Path.of(directory).resolve(name);
                if (candidate.isAbsolute() && executable(candidate)) return candidate;
            } catch (InvalidPathException ignored) {
                // Ignore unusable PATH entries.
            }
        }
        return null;
    }

    /**
     * Checks whether a path names an executable file.
     *
     * @param candidate possible executable
     * @return whether the file exists and the current user can execute it
     */
    private static boolean executable(Path candidate) {
        return Files.isRegularFile(candidate) && Files.isExecutable(candidate);
    }

    /**
     * Removes the private directory and its xauth alias after process exit.
     *
     * @param alias temporary link created for this client, or null
     */
    private static void removeAlias(Path alias) {
        if (alias == null) return;
        try {
            Files.deleteIfExists(alias);
            Files.deleteIfExists(alias.getParent());
        } catch (IOException e) {
            System.getLogger(X11Terminal.class.getName())
                    .log(System.Logger.Level.WARNING, "Could not remove temporary xauth link", e);
        }
    }

    /** Restricts construction to the PTY opener. */
    private X11Terminal() {}

    /** Adapts the foreground client and local PTY to the embedded terminal. */
    private static final class LocalShell implements SshShell {
        /** OpenSSH process started with a local PTY. */
        private final PtyProcess process;

        /** Optional private xauth alias removed when the client ends. */
        private final Path alias;

        /** Whether the client and its streams have been closed. */
        private boolean closed;

        /** Indicates the OpenSSH trust policy used for this process. */
        private final boolean trusted;

        /**
         * Takes ownership of a started OpenSSH client.
         *
         * @param process client with an attached PTY
         * @param alias temporary xauth link, or null
         */
        private LocalShell(PtyProcess process, Path alias, boolean trusted) {
            this.process = process;
            this.alias = alias;
            this.trusted = trusted;
        }

        @Override
        public void watchStatus(java.util.function.Consumer<String> status) {
            status.accept("OpenSSH · system display · " + (trusted ? "trusted" : "untrusted") + " forwarding requested");
        }

        @Override
        public InputStream output() {
            return process.getInputStream();
        }

        @Override
        public OutputStream input() {
            return process.getOutputStream();
        }

        @Override
        public boolean connected() {
            return process.isAlive();
        }

        @Override
        public boolean transportConnected() {
            return true;
        }

        @Override
        public int exitStatus() {
            return process.isAlive() ? -1 : process.exitValue();
        }

        @Override
        public void resize(int columns, int rows) {
            if (!process.isAlive()) return;
            try {
                process.setWinSize(new WinSize(columns, rows));
            } catch (IllegalStateException e) {
                if (process.isAlive()) throw e;
            }
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            closed = true;
            try {
                if (process.isAlive()) {
                    process.destroy();
                    if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly();
                        process.waitFor(1500, TimeUnit.MILLISECONDS);
                    }
                }
            } catch (InterruptedException e) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
            } finally {
                closeStream(process.getInputStream());
                closeStream(process.getOutputStream());
                removeAlias(alias);
            }
        }

        /**
         * Closes an individual PTY stream even if its peer is already closed.
         *
         * @param stream PTY stream to release
         */
        private static void closeStream(java.io.Closeable stream) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // The PTY may already have hung up as the process exited.
            }
        }
    }
}
