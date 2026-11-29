package de.kneitzel.runtime;

import de.kneitzel.SshConfig;

import java.util.*;

/** Opens the system terminal with an interactive SSH client. */
public final class TerminalLauncher {
    /**
     * Builds the SSH command as distinct process arguments.
     *
     * @param target SSH target for the operation
     * @return SSH executable and its individual arguments in launch order
     */
    public static List<String> arguments(SshConfig target) {
        List<String> ssh =
                new ArrayList<>(List.of("ssh", "-p", Integer.toString(target.getPort())));
        if (target.getPrivateKeyPath() != null && !target.getPrivateKeyPath().isBlank())
            ssh.addAll(
                    List.of(
                            "-i",
                            target.getPrivateKeyPath().startsWith("~/")
                                    ? System.getProperty("user.home")
                                            + target.getPrivateKeyPath().substring(1)
                                    : target.getPrivateKeyPath()));
        ssh.add("--");
        ssh.add(target.getUsername() + "@" + target.getHostname());
        return ssh;
    }

    /**
     * Starts the platform's terminal configured for this target.
     *
     * @param target SSH target for the operation
     * @throws Exception if the terminal process cannot be launched
     */
    public static void launch(SshConfig target) throws Exception {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        List<String> ssh = arguments(target);
        if (os.startsWith("mac")) {
            String shell =
                    ssh.stream()
                            .map(TerminalLauncher::quote)
                            .collect(java.util.stream.Collectors.joining(" "));
            String apple =
                    "tell application \"Terminal\"\nactivate\ndo script \""
                            + shell.replace("\\", "\\\\").replace("\"", "\\\"")
                            + "\"\nend tell";
            new ProcessBuilder("osascript", "-e", apple).start();
        } else {
            List<String> args =
                    new ArrayList<>(
                            os.startsWith("windows")
                                    ? List.of("wt.exe", "--")
                                    : List.of(target.getXtermCommand(), "-e"));
            args.addAll(ssh);
            new ProcessBuilder(args).start();
        }
    }

    /**
     * Quotes one literal argument for the Unix shell.
     *
     * @param value literal process argument to embed in a shell command
     * @return shell-quoted literal argument
     */
    private static String quote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    /** Restricts construction of the terminal launcher. */
    private TerminalLauncher() {}
}
