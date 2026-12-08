package de.kneitzel.ui;

import com.techsenger.ceffx.core.CefApp;
import com.techsenger.ceffx.core.CefSettings;
import com.techsenger.ceffx.core.SystemBootstrap;
import com.techsenger.ceffx.core.callback.CefCommandLine;
import com.techsenger.ceffx.core.handler.CefAppHandlerAdapter;
import javafx.application.Platform;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Owns the process-wide CEFFX startup, application context and shutdown. */
final class CefRuntime {
    /** Package-relative CEF directory override for development. */
    private static final String RUNTIME_PATH = "sshautoconnect.cef.path";
    /** Length of time to wait for Chromium to release its helpers after disposal. */
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(10);
    /** Time for terminating Chromium processes to relinquish private cache files. */
    private static final Duration CACHE_CLEANUP_TIMEOUT = Duration.ofSeconds(5);
    /** Whether CEFFX needs the Apple framework and bundle paths. */
    private static final boolean MAC = System.getProperty("os.name").startsWith("Mac");
    /** Whether Xlib must be prepared before the JavaFX toolkit starts. */
    private static final boolean LINUX = System.getProperty("os.name").startsWith("Linux");
    /** Validated root of the local distribution. */
    private static Path root;
    /** CEF instance created on first use and shared by all browser tabs. */
    private static CefApp current;
    /** Private cache root for the current process. Web sessions use in-memory request contexts. */
    private static Path temporaryCache;
    /** Startup failure, if the installed runtime could not be loaded. */
    private static IllegalStateException startupFailure;
    /** Idempotent asynchronous runtime cleanup once the app quits. */
    private static CompletableFuture<Void> shutdown;
    /** Application quit handler for a macOS termination request intercepted by CEF. */
    private static volatile Runnable quitAction;

    /**
     * Initializes native Xlib threading before JavaFX on Linux when the runtime is present.
     * Missing or unusable CEF is reported when opening a KVM tab.
     */
    static void prepareLinux() {
        if (LINUX) {
            try {
                prepare();
            } catch (IllegalStateException unavailable) {
                startupFailure = unavailable;
            }
        }
    }

    /**
     * Returns the existing initialized Java-side CEF context, or prepares it on first use.
     * @return process-wide CEF instance
     * @throws IOException if a private cache directory cannot be created
     */
    static CefApp application() throws IOException {
        if (shutdown != null) {
            throw new IllegalStateException("The browser is closing.");
        }
        if (current == null) {
            prepare();
            temporaryCache = Files.createTempDirectory("sshautoconnect-cef-");
            try {
                current = CefApp.getInstance(settings());
            } catch (RuntimeException | LinkageError failure) {
                try {
                    deleteCache(temporaryCache);
                } catch (IOException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                } finally {
                    temporaryCache = null;
                }
                throw failure;
            }
        }
        return current;
    }

    /**
     * Registers the application action that closes all sessions and the JavaFX toolkit.
     * @param action receiver of native macOS quit requests
     */
    static void setQuitAction(Runnable action) {
        quitAction = action;
    }

    /** Configures and loads the locally installed native runtime once. */
    private static void prepare() {
        if (startupFailure != null) {
            throw startupFailure;
        }
        if (root != null) {
            return;
        }
        Path install = runtimeDirectory();
        Path libraries = MAC ? install.resolve("Lib") : install;
        if (!Files.isRegularFile(libraries.resolve(System.mapLibraryName("ceffx")))) {
            throw new IllegalStateException("This application image is missing the KVM browser runtime.");
        }
        var frameworks = install.resolve("Frameworks");
        var framework = frameworks.resolve("Chromium Embedded Framework.framework");
        SystemBootstrap.setLoader(name -> System.load(libraries.resolve(System.mapLibraryName(name)).toString()));
        try {
            String[] arguments = MAC ? new String[] {"--framework-dir-path=" + framework} : new String[0];
            if (!CefApp.startup(arguments)) {
                throw new IllegalStateException("Could not start the installed Chromium browser runtime.");
            }
            CefApp.addAppHandler(new CefAppHandlerAdapter(null) {
                /** {@inheritDoc} */
                @Override
                public void onBeforeCommandLineProcessing(String processType, CefCommandLine commandLine) {
                    if (processType.isEmpty()) {
                        String disabled = commandLine.getSwitchValue("disable-features");
                        String metrics = "SegmentationPlatformUkmEngine";
                        if (MAC) {
                            // CEF's self-measurement assumes a Chromium host bundle, not a Java launcher.
                            metrics += ",GatherProcessRequirementMetrics";
                        }
                        commandLine.appendSwitchWithValue("disable-features",
                                disabled == null || disabled.isEmpty() ? metrics : disabled + "," + metrics);
                    }
                    if (MAC) {
                        commandLine.appendSwitchWithValue("framework-dir-path", framework.toString());
                        commandLine.appendSwitchWithValue("main-bundle-path",
                                frameworks.resolve("ceffx Helper.app").toString());
                    }
                }

                /** {@inheritDoc} */
                @Override
                public boolean onBeforeTerminate() {
                    var action = quitAction;
                    if (action == null) return false;
                    Platform.runLater(action);
                    return true;
                }
            });
        } catch (LinkageError unavailable) {
            throw new IllegalStateException("Could not load the installed Chromium browser runtime.", unavailable);
        }
        root = install;
    }

    /**
     * Chooses the distribution alongside the app JAR, or a development override.
     * @return absolute CEF root directory
     */
    private static Path runtimeDirectory() {
        String override = System.getProperty(RUNTIME_PATH);
        if (override != null && !override.isBlank()) {
            return Path.of(override).toAbsolutePath().normalize();
        }
        try {
            var application = Path.of(CefRuntime.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return application.resolveSibling("cef").toAbsolutePath();
        } catch (URISyntaxException invalid) {
            throw new IllegalStateException("Could not locate the KVM browser runtime.", invalid);
        }
    }

    /**
     * Configures a windowless renderer and platform-specific helper paths.
     * @return settings used for the single process-wide CEF context
     */
    private static CefSettings settings() {
        var settings = new CefSettings();
        settings.windowless_rendering_enabled = true;
        settings.multi_threaded_message_loop = !MAC;
        settings.external_message_pump = MAC;
        settings.root_cache_path = temporaryCache.toString();
        settings.log_file = temporaryCache.resolve("chromium.log").toString();
        if (MAC) {
            settings.browser_subprocess_path =
                    root.resolve("Frameworks/ceffx Helper.app/Contents/MacOS/ceffx Helper").toString();
        } else {
            settings.browser_subprocess_path = root.resolve(LINUX ? "ceffx_helper" : "ceffx_helper.exe").toString();
            settings.resources_dir_path = root.toString();
            settings.locales_dir_path = root.resolve("locales").toString();
        }
        return settings;
    }

    /**
     * Disposes CEF after all application browsers have been asked to close.
     * @return asynchronous result of the browser shutdown
     */
    static CompletableFuture<Void> shutdown() {
        if (shutdown != null) {
            return shutdown;
        }
        if (current == null) {
            return CompletableFuture.completedFuture(null);
        }
        shutdown = new CompletableFuture<>();
        var helpers = ProcessHandle.current().descendants()
                .filter(process -> process.info().command()
                        .map(command -> Path.of(command).toAbsolutePath().normalize().startsWith(root))
                        .orElse(false))
                .toList();
        CefApp.runLater(current::dispose);
        Thread.startVirtualThread(() -> awaitShutdown(helpers));
        return shutdown;
    }

    /**
     * Observes the CEF terminal state before ending lingering helpers and removing its cache.
     * @param helpers descendants launched from the owned browser runtime
     */
    private static void awaitShutdown(List<ProcessHandle> helpers) {
        long deadline = System.nanoTime() + SHUTDOWN_TIMEOUT.toNanos();
        try {
            while (CefApp.getState() != CefApp.CefAppState.TERMINATED) {
                if (System.nanoTime() >= deadline) {
                    throw new IllegalStateException("The browser did not stop in time.");
                }
                Thread.sleep(Duration.ofMillis(50));
            }
            stopRemainingHelpers(helpers);
            try {
                deleteCacheAfterShutdown(temporaryCache);
            } catch (IOException locked) {
                scheduleCacheDeletion(temporaryCache, locked);
            }
            shutdown.complete(null);
        } catch (InterruptedException | RuntimeException error) {
            shutdown.completeExceptionally(error);
        }
    }

    /**
     * Stops helper processes that outlive their already terminated browser runtime.
     * @param helpers exact process handles captured before native shutdown
     * @throws InterruptedException if waiting for a helper is interrupted
     */
    private static void stopRemainingHelpers(List<ProcessHandle> helpers) throws InterruptedException {
        var running = helpers.stream().filter(CefRuntime::isRunningHelper).toList();
        running.forEach(ProcessHandle::destroy);
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (running.stream().anyMatch(CefRuntime::isRunningHelper) && System.nanoTime() < deadline) {
            Thread.sleep(Duration.ofMillis(100));
        }
        running.stream().filter(CefRuntime::isRunningHelper).forEach(ProcessHandle::destroyForcibly);
    }

    /**
     * Checks that an owned process is still executing rather than awaiting PID collection.
     * @param helper tracked process launched from the runtime directory
     * @return whether the process still has an executable image
     */
    private static boolean isRunningHelper(ProcessHandle helper) {
        return helper.isAlive() && helper.info().command().isPresent();
    }

    /**
     * Retries deletion while closing browser processes or Windows file scanning hold temporary files.
     * @param directory private cache owned by this invocation
     * @throws IOException if the cache cannot be deleted before the retry deadline
     * @throws InterruptedException if shutdown cleanup is interrupted
     */
    private static void deleteCacheAfterShutdown(Path directory) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + CACHE_CLEANUP_TIMEOUT.toNanos();
        while (true) {
            try {
                deleteCache(directory);
                return;
            } catch (IOException pending) {
                if (System.nanoTime() >= deadline) throw pending;
                Thread.sleep(Duration.ofMillis(100));
            }
        }
    }

    /**
     * Requests JVM-exit deletion when the browser has stopped and files are still locked.
     * @param directory private cache owned by this invocation
     * @param failure final immediate deletion failure
     */
    private static void scheduleCacheDeletion(Path directory, IOException failure) {
        try (var files = Files.walk(directory)) {
            files.forEach(file -> file.toFile().deleteOnExit());
        } catch (IOException | RuntimeException error) {
            failure.addSuppressed(error);
        }
        System.getLogger(CefRuntime.class.getName()).log(System.Logger.Level.WARNING,
                "The browser stopped while its temporary cache still had locked files.", failure);
    }

    /**
     * Removes the installed browser's private cache without following symbolic links.
     * @param cache process-local cache directory
     * @throws IOException if a cache entry cannot be removed
     */
    private static void deleteCache(Path cache) throws IOException {
        try (var files = Files.walk(cache)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(file);
            }
        }
    }

    /** Prevents construction of the process-wide browser service. */
    private CefRuntime() {}
}
