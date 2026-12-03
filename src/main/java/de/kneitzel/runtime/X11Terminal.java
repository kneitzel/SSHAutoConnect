package de.kneitzel.runtime;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;

import de.kneitzel.SshConfig;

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
        if (File.separatorChar != '/')
            throw new IOException("X11 Terminal requires Unix OpenSSH and a local X server.");
        Map<String, String> environment = new HashMap<>(System.getenv());
        boolean mac = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("mac");
        Path ssh = findExecutable("ssh", environment);
        if (ssh == null && mac && Files.isExecutable(Path.of("/usr/bin/ssh")))
            ssh = Path.of("/usr/bin/ssh");
        if (ssh == null)
            throw new IOException(
                    "OpenSSH client not found. Install ssh and make it available on PATH.");

        String display = Objects.toString(target.getX11Display(), "").strip();
        if (display.isEmpty()) display = environment.getOrDefault("DISPLAY", "");
        if (display.isBlank() && mac) display = launchdDisplay();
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
        var process =
                new PtyProcessBuilder(arguments(target, ssh, xauth).toArray(String[]::new))
                        .setEnvironment(environment)
                        .setInitialColumns(columns)
                        .setInitialRows(rows)
                        .setRedirectErrorStream(true)
                        .start();
        return new LocalShell(process, alias);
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
        List<String> arguments =
                new ArrayList<>(
                        List.of(
                                ssh.toString(),
                                "-tt",
                                target.isTrustedX11() ? "-Y" : "-X",
                                "-o",
                                "ForwardX11Trusted=" + (target.isTrustedX11() ? "yes" : "no"),
                                "-o",
                                "XAuthLocation=" + xauth,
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
        Path xauth = findExecutable("xauth", environment);
        if (xauth == null)
            throw new IOException(
                    "Local xauth not found. Install it or set its executable path in the profile.");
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

        /**
         * Takes ownership of a started OpenSSH client.
         *
         * @param process client with an attached PTY
         * @param alias temporary xauth link, or null
         */
        private LocalShell(PtyProcess process, Path alias) {
            this.process = process;
            this.alias = alias;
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
