import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributeView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Builds SSHAutoConnect and its pinned development snapshots from the application and WeirdX checkouts. */
final class Build {
    /** Public source of the NeitzelLib snapshot. */
    private static final String NEITZEL_SOURCE = "https://github.com/kneitzel/NeitzelLib.git";
    /** NeitzelLib revision used by the docking and RDP integration. */
    private static final String NEITZEL_REVISION = "21d240def46fc768e40d3f78ca5e0d0e3f924f3d";
    /** Public source for the terminal library fork. */
    private static final String JEDITERM_SOURCE = "https://gitea.neitzel.de/konrad/JediTermFX.git";
    /** JediTermFX fork revision for the 1.1.2-SNAPSHOT dependency. */
    private static final String JEDITERM_REVISION = "c974e1e36da9e1d010e94d4c1dcaa26005bf7e2b";
    /** Upstream location of the WeirdX pilot fork. */
    private static final String WEIRDX_SOURCE = "https://gitea.neitzel.de/konrad/WeirdX.git";
    /** Fixed WeirdX source revision used by the private helper and X11 setup adapter. */
    private static final String WEIRDX_REVISION = "110dea9936c65812097fa46635ef62eab7e72fe1";
    /** Path to the app checkout's Maven Wrapper jar. */
    private static final String WRAPPER_JAR = ".mvn/wrapper/maven-wrapper.jar";
    /** Maven's local repository option, shared by the snapshot and application builds. */
    private static final String REPOSITORY_OPTION = "-Dmaven.repo.local=";

    /** Restricts instantiation of the build entry point. */
    private Build() {}

    /**
     * Installs the development snapshots and invokes the ordinary app build.
     * @param args Maven options and goals for SSHAutoConnect, defaulting to clean verify
     * @throws Exception if a source checkout, build, or temporary directory operation fails
     */
    public static void main(String[] args) throws Exception {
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

        Path sources = Files.createTempDirectory(buildDirectory, "sources-");
        try {
            String weirdxSource = weirdxSource(root);
            Path weirdx;
            try {
                weirdx = checkout(sources.resolve("WeirdX"), weirdxSource, WEIRDX_REVISION);
            } catch (IOException failure) {
                throw new IOException("Could not fetch pinned WeirdX " + WEIRDX_REVISION
                        + ". Set WEIRDX_CHECKOUT to a checkout containing this commit.", failure);
            }
            Path weirdxArchive = sources.resolve("WeirdX-" + WEIRDX_REVISION + ".zip");
            run(weirdx, "git", "archive", "--format=zip", "--output=" + weirdxArchive, WEIRDX_REVISION);
            Path neitzel = checkout(sources.resolve("NeitzelLib"), NEITZEL_SOURCE, NEITZEL_REVISION);
            Path terminal = checkout(sources.resolve("JediTermFX"), JEDITERM_SOURCE, JEDITERM_REVISION);
            maven(root, repository, List.of("-f", neitzel.resolve("pom.xml").toString(),
                    "-pl", "fx-injection,fx-rdp", "-am", "-DskipTests", "install"));
            maven(root, repository, List.of("-f", terminal.resolve("pom.xml").toString(),
                    "-pl", "jeditermfx-ui", "-am", "-DskipTests", "install"));
            maven(root, repository, List.of("-f", weirdx.resolve("pom.xml").toString(),
                    "-Dmaven.multiModuleProjectDirectory=" + weirdx, "-DskipTests", "install"));
            options.add("-Dweirdx.images=" + weirdx.resolve("helper/target/app"));
            options.add("-Dweirdx.revision=" + WEIRDX_REVISION);
            options.add("-Dweirdx.source.archive=" + weirdxArchive);
            options.add("-Dneitzellib.revision=" + NEITZEL_REVISION);
            options.add("-Djeditermfx.revision=" + JEDITERM_REVISION);
            maven(root, repository, options);
        } finally {
            deleteSources(sources);
        }
    }

    /**
     * Resolves the repository supplying the immutable WeirdX pin.
     *
     * @param root application checkout
     * @return the configured local mirror, the workspace sibling, or the upstream URL
     */
    private static String weirdxSource(Path root) {
        String override = System.getenv("WEIRDX_CHECKOUT");
        if (override != null && !override.isBlank()) return root.resolve(override).normalize().toString();
        Path sibling = root.resolve("../WeirdX").normalize();
        return Files.exists(sibling.resolve(".git")) ? sibling.toString() : WEIRDX_SOURCE;
    }

    /**
     * Fetches one immutable revision into a disposable checkout.
     * @param directory destination under the build's temporary source directory
     * @param url source Git repository
     * @param revision required commit ID
     * @return the prepared checkout
     * @throws Exception if Git cannot fetch or check out the required revision
     */
    private static Path checkout(Path directory, String url, String revision) throws Exception {
        Files.createDirectory(directory);
        run(directory, "git", "init", "--quiet");
        run(directory, "git", "fetch", "--quiet", "--depth=1", url, revision);
        run(directory, "git", "-c", "core.autocrlf=false", "checkout", "--quiet", "--detach", revision);
        return directory;
    }

    /**
     * Invokes the app's Maven Wrapper with the shared build repository.
     * @param root SSHAutoConnect checkout
     * @param repository Maven cache for this invocation
     * @param args Maven arguments for the requested project
     * @throws Exception if Maven cannot start or the requested build fails
     */
    private static void maven(Path root, Path repository, List<String> args) throws Exception {
        var executable = ProcessHandle.current().info().command().orElseThrow();
        var command = new ArrayList<>(List.of(executable, "-Dmaven.multiModuleProjectDirectory=" + root,
                "-cp", root.resolve(WRAPPER_JAR).toString(),
                "org.apache.maven.wrapper.MavenWrapperMain", "-B", "-ntp",
                REPOSITORY_OPTION + repository));
        command.addAll(args);
        run(root, command.toArray(String[]::new));
    }

    /**
     * Runs a build or Git command and relays its output.
     * @param directory the process working directory
     * @param command executable and individual arguments
     * @throws Exception if the process cannot start, is interrupted, or fails
     */
    private static void run(Path directory, String... command) throws Exception {
        Process process = new ProcessBuilder(command).directory(directory.toFile()).inheritIO().start();
        if (process.waitFor() != 0)
            throw new IOException("Build step failed in " + directory + ": " + command[0]);
    }

    /**
     * Removes temporary checkouts, including read-only Git objects on Windows.
     * @param sources disposable source root created by this invocation
     * @throws IOException if a temporary file cannot be removed
     */
    private static void deleteSources(Path sources) throws IOException {
        try (var paths = Files.walk(sources)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.delete(path);
                } catch (AccessDeniedException denied) {
                    var attributes = Files.getFileAttributeView(path, DosFileAttributeView.class);
                    if (attributes == null || !attributes.readAttributes().isReadOnly()) throw denied;
                    attributes.setReadOnly(false);
                    Files.delete(path);
                }
            }
        }
    }
}
