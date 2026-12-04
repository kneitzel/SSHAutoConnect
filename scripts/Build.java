import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Builds SSHAutoConnect with the Maven Wrapper and an isolated local repository. */
final class Build {
    /** Path to the app checkout's Maven Wrapper jar. */
    private static final String WRAPPER_JAR = ".mvn/wrapper/maven-wrapper.jar";
    /** Maven's local repository option. */
    private static final String REPOSITORY_OPTION = "-Dmaven.repo.local=";

    /** Restricts instantiation of the build entry point. */
    private Build() {}

    /**
     * Invokes the ordinary app build with the released dependencies from the POM.
     * @param args Maven options and goals for SSHAutoConnect, defaulting to clean verify
     * @throws IOException if Maven cannot start, the build fails, or the cache cannot be created
     * @throws InterruptedException if the build is interrupted
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        Path root = Path.of("").toRealPath();
        if (!Files.isRegularFile(root.resolve(WRAPPER_JAR)))
            throw new IllegalStateException("Run the build from the SSHAutoConnect checkout.");

        Path buildDirectory = Files.createDirectories(root.resolve(".build"));
        List<String> options = new ArrayList<>(Arrays.asList(args));
        Path repository = buildDirectory.resolve("maven-repository");
        for (String option : options)
            if (option.startsWith(REPOSITORY_OPTION))
                repository = root.resolve(option.substring(REPOSITORY_OPTION.length())).normalize();
        options.removeIf(option -> option.startsWith(REPOSITORY_OPTION));
        if (options.isEmpty()) options.addAll(List.of("clean", "verify"));

        var executable = ProcessHandle.current().info().command().orElseThrow();
        var command = new ArrayList<>(List.of(executable, "-Dmaven.multiModuleProjectDirectory=" + root,
                "-cp", root.resolve(WRAPPER_JAR).toString(),
                "org.apache.maven.wrapper.MavenWrapperMain", "-B", "-ntp",
                REPOSITORY_OPTION + repository));
        command.addAll(options);
        Process process = new ProcessBuilder(command).directory(root.toFile()).inheritIO().start();
        if (process.waitFor() != 0)
            throw new IOException("Maven build failed in " + root);
    }
}
