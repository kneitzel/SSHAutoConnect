import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.xml.sax.SAXException;

/** Builds SSHAutoConnect with the Maven Wrapper and an isolated local repository. */
final class Build {
    /** Path to the app checkout's Maven Wrapper jar. */
    private static final String WRAPPER_JAR = ".mvn/wrapper/maven-wrapper.jar";
    /** Maven's local repository option. */
    private static final String REPOSITORY_OPTION = "-Dmaven.repo.local=";
    /** Source of the NeitzelLib snapshot used by preview builds. */
    private static final String NEITZELLIB_URL = "https://github.com/kneitzel/NeitzelLib.git";

    /** Restricts instantiation of the build entry point. */
    private Build() {}

    /**
     * Installs the pinned development dependency, then invokes the ordinary app build.
     * @param args Maven options and goals for SSHAutoConnect, defaulting to clean verify
     * @throws IOException if the cache cannot be created or a build fails
     * @throws InterruptedException if a build process is interrupted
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

        Path lockFile = buildDirectory.resolve("neitzellib-build.lock");
        try (var lockChannel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var ignored = lockChannel.lock()) {
            installSnapshot(root, buildDirectory, repository);
        }
        maven(root, repository, options);
    }

    /**
     * Installs the exact snapshot for the modules used by the app. A successful install is
     * recorded alongside the Maven cache, where it stays associated with the cached artifacts.
     * @param root application checkout containing the pinned revision
     * @param buildDirectory directory for downloaded source
     * @param repository local Maven dependency cache
     * @throws IOException if the snapshot cannot be fetched or built
     * @throws InterruptedException if a subprocess is interrupted
     */
    private static void installSnapshot(Path root, Path buildDirectory, Path repository)
            throws IOException, InterruptedException {
        String version = pomProperty(root, "neitzellib.version");
        if (!version.endsWith("-SNAPSHOT")) return;
        String revision = pomProperty(root, "neitzellib.revision");
        if (!revision.matches("[0-9a-f]{40}")) throw new IOException("Set a full NeitzelLib source revision.");
        Path marker = repository.resolve("de/neitzel/lib/.sshautoconnect-revision");
        var libraryDirectory = marker.getParent();
        boolean cached = List.of("core", "fx", "fx-injection", "rdp-h264", "fx-rdp").stream()
                .allMatch(module -> Files.isRegularFile(libraryDirectory.resolve(module).resolve(version)
                        .resolve(module + "-" + version + ".jar")));
        if (cached && Files.isRegularFile(marker) && Files.readString(marker).equals(revision)) return;

        Path source = Files.createDirectories(buildDirectory.resolve("neitzellib-" + revision));
        if (!Files.isRegularFile(source.resolve("pom.xml"))) {
            run(source, List.of("git", "init", "--quiet"));
            run(source, List.of("git", "fetch", "--quiet", "--depth=1", NEITZELLIB_URL, revision));
            run(source, List.of("git", "checkout", "--quiet", "--detach", revision));
        }
        maven(source, repository, List.of("-pl", "fx-rdp,rdp-h264,fx-injection,fx,core", "-am",
                "-Dmaven.test.skip=true", "-Dspotbugs.skip=true", "-Dpmd.skip=true",
                "-Dmaven.javadoc.skip=true", "clean", "install"));
        Files.writeString(marker, revision);
    }

    /**
     * Reads an explicit property from the checked-in Maven model.
     * @param root checkout containing pom.xml
     * @param property Maven property name
     * @return configured text
     * @throws IOException if the POM cannot be parsed or the property is missing
     */
    private static String pomProperty(Path root, String property) throws IOException {
        try {
            var parser = DocumentBuilderFactory.newInstance();
            parser.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            var dom = parser.newDocumentBuilder().parse(root.resolve("pom.xml").toFile());
            var value = dom.getElementsByTagName(property).item(0);
            if (value == null) throw new IOException("Missing Maven property " + property);
            return value.getTextContent().strip();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Could not read the app POM", e);
        }
    }

    /**
     * Invokes a checkout's Maven Wrapper without assuming a particular shell.
     * @param root checkout with a Maven Wrapper jar
     * @param repository isolated Maven cache
     * @param options Maven options and goals
     * @throws IOException if Maven cannot start or the build fails
     * @throws InterruptedException if Maven is interrupted
     */
    private static void maven(Path root, Path repository, List<String> options)
            throws IOException, InterruptedException {
        var executable = ProcessHandle.current().info().command().orElseThrow();
        var command = new ArrayList<>(List.of(executable, "-Dmaven.multiModuleProjectDirectory=" + root,
                "-cp", root.resolve(WRAPPER_JAR).toString(),
                "org.apache.maven.wrapper.MavenWrapperMain", "-B", "-ntp",
                REPOSITORY_OPTION + repository));
        command.addAll(options);
        run(root, command);
    }

    /**
     * Runs a build command and attaches its output to this build.
     * @param root subprocess working directory
     * @param command executable and arguments
     * @throws IOException if the command fails
     * @throws InterruptedException if the subprocess is interrupted
     */
    private static void run(Path root, List<String> command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).directory(root.toFile()).inheritIO().start();
        if (process.waitFor() != 0)
            throw new IOException(command.getFirst() + " failed in " + root);
    }
}
