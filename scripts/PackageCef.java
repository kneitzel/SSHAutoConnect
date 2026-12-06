import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipInputStream;

/** Adds the pinned Chromium runtime and CEFFX helpers to a packaged app image. */
final class PackageCef {
    /** CEF API and Chromium engine shipped with the native CEFFX bridge. */
    private static final String CEF_VERSION = "146.0.10+g8219561+chromium-146.0.7680.179";

    /** CEFFX Java bridge built with the pinned native implementation. */
    private static final String CORE_VERSION = "1.0.0-20261112.230452-99";

    /** Checksum of the CEFFX Java bridge resolved by Maven. */
    private static final String CORE_SHA256 = "a18819ef23cd6ca8f6b66d0ac1df99af1d7e587d584c590b2d0d1d2cbc894392";

    /** Native classifier deployment from the CEFFX upstream build. */
    private static final String NATIVE_VERSION = "1.0.0-20261112.230452-98";

    /** Official CEF archive host. */
    private static final String CEF_DOWNLOADS = "https://cef-builds.spotifycdn.com/";

    /** Upstream CEFFX Maven artifact directory. */
    private static final String CEFFX_DOWNLOADS = "https://repo.repsy.io/mvn/techsenger/snapshots/"
            + "com/techsenger/ceffx/ceffx-natives/1.0.0-SNAPSHOT/";

    /**
     * Platform-specific artifact and checksum information.
     * @param cefPlatform platform segment of the official CEF archive name
     * @param cefSha256 checksum of the official minimal CEF archive
     * @param classifier CEFFX artifact classifier
     * @param bridgeSha256 checksum of that CEFFX artifact
     */
    private record Platform(String cefPlatform, String cefSha256, String classifier, String bridgeSha256) {
        /** macOS on Apple Silicon. */
        static final Platform MAC = new Platform("macosarm64",
                "7ac8e9ba2980bfa607c64f3e4d67feb630ebb9ba2d680f8945212b79d30da2ae", "mac-aarch64",
                "b9cbcaa2b57080a71fad084e5239b4e9be35038560c682d73c875979eb63ca71");
        /** Windows on x64. */
        static final Platform WINDOWS = new Platform("windows64",
                "f5b0a6fcd3c6d4abd7486e849db2640c27bb4d94d7b792691be348dec8063ff6", "win",
                "d4fa93ff866fdf40bc1bad647e6db156347f751e5fa75b9ca16a47b2419e67d7");
        /** Linux on x64. */
        static final Platform LINUX = new Platform("linux64",
                "c49e2dc586648df4194846e7df5b1b0cc2a4bd97cf3063c30fab0d154bcbcc1c", "linux",
                "2a25e36a7d87081865697abccc1a603d1c16df4ab1f02fb0726c6056c366ad39");
    }

    /** Source-file entry point only. */
    private PackageCef() {}

    /**
     * Stages native components in the app image, preserving CEF framework symlinks.
     * @param args image root directory, build cache directory and CEFFX license file
     * @throws IOException if a runtime component cannot be fetched, verified or installed
     * @throws InterruptedException if a fetch or native command is interrupted
     */
    public static void main(String[] args) throws IOException, InterruptedException {
        if (args.length != 3) throw new IllegalArgumentException("Expected image directory, cache and CEFFX license.");
        Platform platform = platform();
        Path image = Path.of(args[0]).toAbsolutePath();
        Path cache = Files.createDirectories(Path.of(args[1]).toAbsolutePath());
        Path cefLicense = Path.of(args[2]);
        Path bundle = image.resolve(platform == Platform.MAC ? "SSHAutoConnect.app" : "SSHAutoConnect");
        Path app = bundle.resolve(platform == Platform.MAC ? "Contents/app" : platform == Platform.WINDOWS ? "app" : "lib/app");
        if (!Files.isDirectory(app)) throw new IOException("Cannot locate the packaged application: " + app);
        Path core = app.resolve("lib/ceffx-core-" + CORE_VERSION + ".jar");
        if (!Files.isRegularFile(core) || !CORE_SHA256.equals(sha256(core))) {
            throw new IOException("The packaged CEFFX Java bridge does not match the pinned build: " + core);
        }

        String archive = "cef_binary_" + CEF_VERSION + "_" + platform.cefPlatform() + "_minimal.tar.bz2";
        String jar = "ceffx-natives-" + NATIVE_VERSION + "-" + platform.classifier() + ".jar";
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        Path distribution = fetch(http, CEF_DOWNLOADS + archive.replace("+", "%2B"), cache.resolve(archive),
                platform.cefSha256());
        Path bridge = fetch(http, CEFFX_DOWNLOADS + jar, cache.resolve(jar), platform.bridgeSha256());

        Path work = Files.createTempDirectory(image.getParent(), "cef-");
        try {
            run(List.of(platform == Platform.WINDOWS ? "tar.exe" : "tar", "-xjf", distribution.toString(),
                    "-C", work.toString(), "--strip-components", "1"));
            Path runtime = app.resolve("cef");
            Path macBridge = work.resolve("libceffx-patched.dylib");
            if (platform == Platform.MAC) {
                Path buildScript = cefLicense.resolveSibling("build-macos-bridge.sh").toAbsolutePath();
                Path patch = cefLicense.resolveSibling("macos-shutdown.patch").toAbsolutePath();
                run(List.of("/bin/sh", buildScript.toString(), work.toString(), CEF_VERSION,
                        patch.toString(), macBridge.toString()));
            }
            installRuntime(platform, work, bridge, runtime);
            Path notices = Files.createDirectories(app.resolve("notices/cef"));
            Files.copy(work.resolve("LICENSE.txt"), notices.resolve("CEF-LICENSE.txt"));
            Files.copy(work.resolve("CREDITS.html"), notices.resolve("Chromium-CREDITS.html"));
            Files.copy(cefLicense, notices.resolve("CEFFX-LICENSE.txt"));
            Files.writeString(notices.resolve("versions.properties"), """
                    cef.version=%s
                    cef.archive.sha256=%s
                    ceffx.core=%s
                    ceffx.core.sha256=%s
                    ceffx.natives=%s
                    ceffx.natives.sha256=%s
                    """.formatted(CEF_VERSION, platform.cefSha256(), CORE_VERSION, CORE_SHA256,
                            NATIVE_VERSION, platform.bridgeSha256()));
            if (platform == Platform.MAC) {
                Path installedBridge = runtime.resolve("Lib/libceffx.dylib");
                Files.copy(macBridge, installedBridge, StandardCopyOption.REPLACE_EXISTING);
                try (var versions = Files.newBufferedWriter(notices.resolve("versions.properties"),
                        java.nio.file.StandardOpenOption.APPEND)) {
                    versions.write("ceffx.macos.bridge.sha256=" + sha256(installedBridge) + "\n");
                }
                run(List.of("codesign", "--force", "--sign", "-", "--timestamp=none", bundle.toString()));
                run(List.of("codesign", "--verify", bundle.toString()));
            }
        } finally {
            try (var files = Files.walk(work)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    /**
     * Maps the build host to the supported native image.
     * @return pinned platform assets for the current host
     */
    private static Platform platform() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        if (os.startsWith("mac") && arch.equals("aarch64")) return Platform.MAC;
        if (arch.equals("amd64") || arch.equals("x86_64")) {
            if (os.startsWith("windows")) return Platform.WINDOWS;
            if (os.startsWith("linux")) return Platform.LINUX;
        }
        throw new UnsupportedOperationException("No CEF runtime for " + os + " " + arch);
    }

    /**
     * Fetches or verifies a checksum-pinned binary cache entry.
     * @param http client for upstream downloads
     * @param url archive location
     * @param target file in the local build cache
     * @param expectedSha256 expected content fingerprint
     * @return verified archive in the cache
     * @throws IOException if the archive cannot be fetched or validated
     * @throws InterruptedException if the fetch is interrupted
     */
    private static Path fetch(HttpClient http, String url, Path target, String expectedSha256)
            throws IOException, InterruptedException {
        if (Files.isRegularFile(target) && expectedSha256.equals(sha256(target))) return target;
        Path partial = Files.createTempFile(target.getParent(), "cef-", ".download");
        try {
            System.out.println("Fetching " + target.getFileName());
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) throw new IOException("Download failed: HTTP " + response.statusCode());
                Files.copy(body, partial, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!expectedSha256.equals(sha256(partial))) throw new IOException("Checksum mismatch for " + url);
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    /**
     * Calculates a SHA-256 digest without loading the complete archive into memory.
     * @param archive artifact to verify
     * @return lower-case SHA-256 digest
     * @throws IOException if the archive cannot be read
     */
    private static String sha256(Path archive) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = new DigestInputStream(Files.newInputStream(archive), digest)) {
                input.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Installs CEF and the CEFFX native bridge in the layout expected by the app.
     * @param platform architecture and operating system
     * @param distribution extracted CEF distribution
     * @param bridge verified CEFFX native jar
     * @param target native runtime directory in the app image
     * @throws IOException if the runtime files are incomplete or cannot be installed
     */
    private static void installRuntime(Platform platform, Path distribution, Path bridge, Path target)
            throws IOException {
        Files.createDirectory(target);
        if (platform == Platform.MAC) {
            Path frameworks = Files.createDirectory(target.resolve("Frameworks"));
            Path library = Files.createDirectory(target.resolve("Lib"));
            String name = "Chromium Embedded Framework.framework";
            Files.move(distribution.resolve("Release").resolve(name), frameworks.resolve(name));
            extractBridge(bridge, frameworks, library);
        } else {
            for (String folder : List.of("Release", "Resources")) {
                try (var entries = Files.list(distribution.resolve(folder))) {
                    for (Path source : entries.toList()) {
                        String filename = source.getFileName().toString();
                        if (!filename.endsWith(".lib") && !filename.startsWith("bootstrap")) {
                            Files.move(source, target.resolve(filename));
                        }
                    }
                }
            }
            extractBridge(bridge, target, target);
        }
    }

    /**
     * Extracts the native bridge and helper executables from the verified artifact.
     * @param jar native classifier jar
     * @param helpers destination of CEFFX helpers
     * @param library destination of macOS libceffx.dylib
     * @throws IOException if the payload is malformed or an executable cannot be prepared
     */
    private static void extractBridge(Path jar, Path helpers, Path library) throws IOException {
        String prefix = "native/libs/";
        try (var input = new ZipInputStream(Files.newInputStream(jar))) {
            for (var entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                if (entry.isDirectory() || !entry.getName().startsWith(prefix)) continue;
                String name = entry.getName().substring(prefix.length());
                Path parent = name.equals("libceffx.dylib") ? library : helpers;
                Path file = parent.resolve(name).normalize();
                if (!file.startsWith(parent)) throw new IOException("Invalid CEFFX artifact path: " + name);
                Files.createDirectories(file.getParent());
                Files.copy(input, file);
                if ((name.equals("ceffx_helper") || name.contains("/Contents/MacOS/"))
                        && !file.toFile().setExecutable(true, false)) {
                    throw new IOException("Could not make CEFFX helper executable: " + file);
                }
            }
        }
    }

    /**
     * Runs the host archive or signing tool.
     * @param command executable and arguments
     * @throws IOException if the tool fails
     * @throws InterruptedException if the process is interrupted
     */
    private static void run(List<String> command) throws IOException, InterruptedException {
        var process = new ProcessBuilder(command).inheritIO().start();
        if (process.waitFor() != 0) throw new IOException(command.getFirst() + " failed while packaging CEF");
    }
}
