package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Covers Windows display discovery, authorization requirements and Win32 argument encoding. */
class WindowsX11Test {
    /** Contains executable probes and synthetic Xauthority files. */
    @TempDir Path temp;

    /** Creates the Windows X11 fixture. */
    WindowsX11Test() {}

    /** Verifies default discovery and explicit override of inherited display and screen. */
    @Test
    void normalizesLocalDisplay() throws IOException {
        assertEquals("127.0.0.1:0", WindowsX11.display(null, Map.of()));
        assertEquals("127.0.0.1:3.1", WindowsX11.display("", Map.of("Display", "localhost:3.1")));
        assertEquals("127.0.0.1:2.4", WindowsX11.display(":2.4", Map.of("DISPLAY", "localhost:0")));
        assertThrows(IOException.class, () -> WindowsX11.display("external:0", Map.of()));
        assertThrows(IOException.class, () -> WindowsX11.display("127.0.0.1:59536", Map.of()));
    }

    /** Keeps one canonical variable for Xlib and preserves spaces in the authority file. */
    @Test
    void preservesAuthorityContext() {
        var environment = new HashMap<>(Map.of("Display", "localhost:2", "Xauthority", "C:\\User Files\\Xauthority"));
        WindowsX11.configureDisplay(environment, "127.0.0.1:2");
        assertEquals(Map.of("DISPLAY", "127.0.0.1:2", "XAUTHORITY", "C:\\User Files\\Xauthority"), environment);
    }

    /** Protects nested OpenSSH config quotes and preserves identity paths and trailing backslashes. */
    @Test
    void encodesWin32CommandLine() throws IOException {
        String option = WindowsX11.xauthOption("C:\\Program Files\\VcXsrv\\xauth.exe");
        assertEquals("XAuthLocation=\"C:/Program Files/VcXsrv/xauth.exe\"", option);
        assertEquals("\"C:\\Open SSH\\ssh.exe\" \"-X\" \"-o\" "
                        + "\"XAuthLocation=\\\"C:/Program Files/VcXsrv/xauth.exe\\\"\" \"-i\" \"C:\\identity with spaces\\\\\"",
                WindowsX11.commandLine(List.of("C:\\Open SSH\\ssh.exe", "-X", "-o", option, "-i",
                        "C:\\identity with spaces\\")));
        assertThrows(IOException.class, () -> WindowsX11.xauthOption("C:\\%UnexpectedExpansion%\\xauth.exe"));
        assertThrows(IOException.class, () -> WindowsX11.xauthOption("C:\\foo & bar\\xauth.exe"));
    }

    /** Requires a real cookie, a rejected anonymous query, and untrusted authorization when requested. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void requiresMatchingAuthorizationForBothTrustModes() throws IOException {
        Path authority = Files.writeString(temp.resolve("authority with spaces"), "fixture");
        Path xauth = tool("xauth", """
                if [ "$1" = -f ]; then
                  [ "$3" != generate ] || [ "$ALLOW_UNTRUSTED" = yes ] || exit 1
                  [ "$3" != generate ] || { printf 'fixture' > "$2"; exit; }
                  [ -s "$2" ] || exit 1
                else
                  [ -s "$XAUTHORITY" ] || exit 1
                fi
                printf 'fixture:0 MIT-MAGIC-COOKIE-1 0123456789abcdef0123456789abcdef\n'
                """);
        Path xdpyinfo = tool("xdpyinfo", """
                [ "$DISPLAY" = 127.0.0.1:0 ] && [ "$2" = "$DISPLAY" ] &&
                { [ "$ALLOW_ANONYMOUS" = yes ] || [ -s "$XAUTHORITY" ]; }
                """);
        var environment = new HashMap<>(Map.of("Xauthority", authority.toString()));
        var display = "127.0.0.1:0";
        assertDoesNotThrow(() -> WindowsX11.verifyAuthorization(xauth, xdpyinfo, display, environment, true));
        assertTrue(assertThrows(IOException.class,
                () -> WindowsX11.verifyAuthorization(xauth, xdpyinfo, display, environment, false))
                .getMessage().contains("untrusted X SECURITY"));
        environment.put("ALLOW_UNTRUSTED", "yes");
        assertDoesNotThrow(() -> WindowsX11.verifyAuthorization(xauth, xdpyinfo, display, environment, false));
        environment.put("ALLOW_ANONYMOUS", "yes");
        assertTrue(assertThrows(IOException.class,
                () -> WindowsX11.verifyAuthorization(xauth, xdpyinfo, display, environment, true))
                .getMessage().contains("without Xauthority"));
    }

    /**
     * Builds a disposable process fixture for the authorization tests.
     * @param name utility name
     * @param script shell fixture implementation
     * @return executable test fixture
     * @throws IOException if the fixture cannot be written
     */
    private Path tool(String name, String script) throws IOException {
        Path executable = Files.writeString(temp.resolve(name), "#!/bin/sh\n" + script);
        assertTrue(executable.toFile().setExecutable(true));
        return executable;
    }
}
