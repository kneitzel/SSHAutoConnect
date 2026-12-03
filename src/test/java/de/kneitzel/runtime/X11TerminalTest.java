package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.SshConfig;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Checks X11 profile options and local preflight diagnostics. */
class X11TerminalTest {
    /** Temporary directory used to represent missing executables and display sockets. */
    @TempDir Path temp;

    /** Creates the X11 terminal configuration fixture. */
    X11TerminalTest() {}

    /** Verifies that each tab requests a private OpenSSH client and trust stays opt-in. */
    @Test
    void passesProfileSettingsAsArgumentsWithUntrustedForwardingByDefault() {
        var target = new SshConfig();
        target.setHostname("debian");
        target.setUsername("fixture");
        target.setPort(2222);
        target.setPrivateKeyPath("/path with spaces/test identity");
        Path ssh = Path.of("/usr/bin/ssh");
        Path xauth = Path.of("/opt/X11/bin/xauth");
        List<String> untrusted = X11Terminal.arguments(target, ssh, xauth);
        assertTrue(
                untrusted.containsAll(
                        List.of(
                                "-tt",
                                "-X",
                                "ForwardX11Trusted=no",
                                "XAuthLocation=" + xauth,
                                "ControlMaster=no",
                                "ControlPersist=no",
                                "ForkAfterAuthentication=no",
                                "BatchMode=no")));
        assertFalse(untrusted.contains("-Y"));
        assertTrue(untrusted.contains("/path with spaces/test identity"));
        assertEquals(
                List.of(
                        "-p",
                        "2222",
                        "-l",
                        "fixture",
                        "-i",
                        "/path with spaces/test identity",
                        "--",
                        "debian"),
                untrusted.subList(untrusted.size() - 8, untrusted.size()));

        target.setTrustedX11(true);
        var trusted = X11Terminal.arguments(target, ssh, xauth);
        assertTrue(trusted.containsAll(List.of("-Y", "ForwardX11Trusted=yes")));
        assertFalse(trusted.contains("-X"));
    }

    /**
     * Verifies that missing or unusable display and xauth values identify the failed prerequisite.
     */
    @Test
    void reportsMissingDisplaySocketAndXauth() {
        assertTrue(
                assertThrows(IOException.class, () -> X11Terminal.validateDisplay(""))
                        .getMessage()
                        .contains("No local X11 display"));
        assertTrue(
                assertThrows(IOException.class, () -> X11Terminal.validateDisplay("bad display"))
                        .getMessage()
                        .contains("Invalid local X11 DISPLAY"));
        if (File.separatorChar == '/') {
            assertTrue(
                    assertThrows(
                                    IOException.class,
                                    () ->
                                            X11Terminal.validateDisplay(
                                                    temp.resolve("missing-xsocket:0").toString()))
                            .getMessage()
                            .contains("display socket is unavailable"));
        } else {
            assertTrue(
                    assertThrows(IOException.class, () -> X11Terminal.open(new SshConfig(), 80, 24))
                            .getMessage()
                            .contains("requires Unix OpenSSH"));
        }
        assertTrue(
                assertThrows(
                                IOException.class,
                                () ->
                                        X11Terminal.xauthExecutable(
                                                temp.resolve("missing-xauth").toString(),
                                                false,
                                                Map.of()))
                        .getMessage()
                        .contains("executable file"));
        assertTrue(
                assertThrows(
                                IOException.class,
                                () -> X11Terminal.xauthExecutable("", false, Map.of()))
                        .getMessage()
                        .contains("Local xauth not found"));
        assertDoesNotThrow(() -> X11Terminal.validateDisplay(":0"));
    }
    /** Checks a real authenticated X server and the existing OpenSSH path in the disposable fixture. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.tabs", matches = "true")
    @org.junit.jupiter.api.Timeout(value = 20, threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    void authenticatedSystemDisplayAndOpenSsh() throws Exception {
        var target = new SshConfig();
        target.setHostname("127.0.0.1");
        target.setUsername("alice");
        target.setPrivateKeyPath(System.getProperty("x11.tabs.key"));
        target.setX11Display(":78");
        var environment = new java.util.HashMap<>(System.getenv());
        assertEquals(X11DisplayChoice.Availability.READY, X11Terminal.probe(target, ":78", false, environment));
        environment.put("XAUTHORITY", "/tmp/empty.auth");
        assertTrue(assertThrows(IOException.class, () -> X11Terminal.probe(target, ":78", false, environment))
                .getMessage().contains("rejected setup"));
        target.setXauthPath("/fixture/invalid-xauth");
        assertTrue(assertThrows(IOException.class, () -> X11Terminal.probe(target, ":78", false, environment))
                .getMessage().contains("executable"));
        target.setXauthPath("");
        target.setX11Mode(de.kneitzel.model.X11Mode.AUTOMATIC);
        try (var shell = X11Terminal.openSelected(target, 80, 24, null)) {
            shell.input().write("display-probe \"$DISPLAY\"; exit\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            shell.input().flush();
            String output = new String(shell.output().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(output.contains("VENDOR=The X.Org Foundation"), output);
        }
    }

    /** Leaves the ordinary private SSH shell available when sshd refuses the X11 request. */
    @Test
    @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named = "x11.tabs", matches = "true")
    @org.junit.jupiter.api.Timeout(value = 20, threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    void privateForwardingRefusedKeepsShell() throws Exception {
        var target = new SshConfig();
        target.setHostname("127.0.0.1");
        target.setUsername("denied");
        target.setPrivateKeyPath(System.getProperty("x11.tabs.key"));
        target.setX11Mode(de.kneitzel.model.X11Mode.PRIVATE);
        try (var shell = X11Terminal.openSelected(target, 80, 24, new PrivateX11Shell.Login() {
            @Override public de.kneitzel.security.Credentials credentials(boolean prompt) {
                assertFalse(prompt);
                return null;
            }
            @Override public void cancelWith(Runnable action) {}
        })) {
            var reported = new java.util.concurrent.atomic.AtomicReference<String>();
            shell.watchStatus(reported::set);
            assertTrue(reported.get().contains("server refused X11 forwarding"));
            shell.input().write("test -z \"$DISPLAY\" && printf '\\nNO-DISPLAY\\n'; exit\n"
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            shell.input().flush();
            String output = new String(shell.output().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(output.lines().anyMatch("NO-DISPLAY"::equals), output);
        }
    }
}
