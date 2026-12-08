package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.kneitzel.model.KeyboardSource;
import de.kneitzel.model.X11KeyboardLayout;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/** Verifies that optional launcher discovery leaves the SSH fallback available. */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class LocalX11ServerTest {
    /** A malformed explicit path is treated as an unavailable launcher. */
    @Test
    void malformedLauncherOverrideIsUnavailable() {
        String property = "sshautoconnect.weirdx.launcher";
        String previous = System.setProperty(property, "invalid\0launcher");
        try {
            assertNull(LocalX11Server.discover());
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    /**
     * Finds the server JAR in the app image and authenticates an X11 client in a child JVM.
     * @param appDirectory fixture for the app image's application directory
     * @throws IOException if the fixture or its display cannot be created
     */
    @Test
    @Timeout(20)
    @EnabledIfSystemProperty(named = "weirdx.standalone.test.jar", matches = ".+")
    void startsStandaloneJarWithHostJava(@TempDir Path appDirectory) throws IOException {
        var applicationJar = Files.createFile(appDirectory.resolve("SSHAutoConnect.jar"));
        var lib = Files.createDirectory(appDirectory.resolve("lib"));
        var serverJar = Files.copy(Path.of(System.getProperty("weirdx.standalone.test.jar")),
                lib.resolve("sshautoconnect-weirdx-standalone.jar"));
        String property = "sshautoconnect.weirdx.launcher";
        String previous = System.setProperty(property, "");
        try {
            assertEquals(serverJar, LocalX11Server.discover(applicationJar));
            System.setProperty(property, serverJar.toString());
            assertEquals(serverJar, LocalX11Server.discover());
            byte[] cookie = new byte[16];
            var keyboard = new X11Keyboard(KeyboardSource.GERMAN_APPLE, X11KeyboardLayout.GERMAN, List.of());
            Process process;
            try (var server = LocalX11Server.start(serverJar, cookie, true, true, keyboard);
                 var channel = server.connect()) {
                process = server.process();
                var host = ProcessHandle.current();
                assertNotEquals(host.pid(), process.pid());
                assertTrue(Files.isSameFile(Path.of(host.info().command().orElseThrow()),
                        Path.of(process.info().command().orElseThrow())));
                var name = LocalX11Server.AUTHENTICATION.getBytes(StandardCharsets.US_ASCII);
                var request = ByteBuffer.allocate(48).put(0, (byte) 'B').putShort(2, (short) 11)
                        .putShort(6, (short) name.length).putShort(8, (short) cookie.length);
                request.put(12, name).put(32, cookie);
                while (request.hasRemaining()) channel.write(request);
                var input = new DataInputStream(Channels.newInputStream(channel));
                assertEquals(1, input.readUnsignedByte(), "WeirdX accepted the X11 authorization");
            }
            assertFalse(process.isAlive());
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }
}
