package de.kneitzel.runtime;

import de.kneitzel.SshConfig;
import de.kneitzel.model.X11ForwardingMode;
import de.kneitzel.security.Credentials;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Tests profile-owned backend selection and terminal cleanup with local fixtures. */
class ProfileX11Test {
    /** Unused host-key pathname for tests that do not start a SSHJ login. */
    @TempDir Path temp;

    /** Creates the profile forwarding fixture. */
    ProfileX11Test() { }

    /**
     * Disabled profiles skip both display discovery and preparation.
     * @throws Exception if a fixture operation fails
     */
    @Test
    void disabledProfileDoesNotProbeOrLaunch() throws Exception {
        var shell = new ProbeShell();
        try (var forwarding = new ProfileX11(new SshConfig(), temp, X11Keyboard.LEGACY,
                () -> fail("disabled profile must not discover WeirdX"),
                target -> fail("disabled profile must not probe a system display"))) {
            forwarding.prepare(Credentials.EMPTY);
            assertEquals("", forwarding.status());
            try (var actual = forwarding.openShell(80, 24, (columns, rows) -> shell)) {
                assertEquals(-1, actual.output().read());
            }
        }
        assertEquals(1, shell.closes.get());
    }

    /**
     * The running system display is used when the helper is missing, with the selected trust.
     * @param mode explicitly selected forwarding policy
     * @throws Exception if a fixture operation fails
     */
    @ParameterizedTest
    @EnumSource(value = X11ForwardingMode.class, names = {"UNTRUSTED", "TRUSTED"})
    void choosesSystemDisplayWithRequestedTrust(X11ForwardingMode mode) throws Exception {
        // Independent legacy X11 Terminal retains its original trust choice.
        var target = new SshConfig();
        target.setTrustedX11(mode == X11ForwardingMode.UNTRUSTED);
        target.setX11Forwarding(mode);
        var delegated = new ProbeShell();
        try (var forwarding = new ProfileX11(target, temp, X11Keyboard.LEGACY, () -> null, settings -> {
            assertEquals(mode == X11ForwardingMode.TRUSTED, settings.isTrustedX11());
            return (columns, rows) -> {
                assertEquals(92, columns);
                assertEquals(35, rows);
                return delegated;
            };
        })) {
            forwarding.prepare(Credentials.EMPTY);
            assertTrue(forwarding.status().contains("system display via OpenSSH"));
            try (var shell = forwarding.openShell(92, 35, (columns, rows) -> fail("must use system backend"))) {
                var status = new AtomicReference<String>();
                shell.watchStatus(status::set);
                assertEquals("system fixture", status.get());
            }
        }
        assertEquals(mode == X11ForwardingMode.UNTRUSTED, target.isTrustedX11());
        assertEquals(1, delegated.closes.get());
    }

    /**
     * A launcher that exits at startup falls back and retains untrusted forwarding.
     * @throws Exception if a fixture operation fails
     */
    @Test
    void brokenHelperUsesSystemFallback() throws Exception {
        // The JVM launcher rejects the WeirdX options and exits before creating a socket.
        Path launcher = Path.of(System.getProperty("java.home"), "bin", File.separatorChar == '/' ? "java" : "java.exe");
        var checked = new AtomicInteger();
        try (var forwarding = new ProfileX11(target(), temp, X11Keyboard.LEGACY, () -> launcher, settings -> {
            assertFalse(settings.isTrustedX11());
            checked.incrementAndGet();
            return (columns, rows) -> new ProbeShell();
        })) {
            forwarding.prepare(Credentials.EMPTY);
            assertTrue(forwarding.status().contains("system display via OpenSSH"));
            assertEquals(1, checked.get());
        }
    }

    /** Checks local WeirdX availability before requesting credentials for a preferred standalone tab. */
    @Test
    void preferredStandaloneChecksForHelperBeforeOpeningSsh() {
        String property = "sshautoconnect.weirdx.launcher";
        String previous = System.getProperty(property);
        System.setProperty(property, temp.resolve("missing-weirdx").toAbsolutePath().toString());
        try {
            var login = new PrivateX11Shell.Login() {
                /** {@inheritDoc} */
                @Override public Credentials credentials(boolean prompt) { return fail("must not request credentials"); }
                /** {@inheritDoc} */
                @Override public void cancelWith(Runnable action) { fail("must not start an SSH transport"); }
            };
            assertThrows(PrivateX11Shell.Unavailable.class,
                    () -> PrivateX11Shell.openPreferred(target(), 80, 24, login, true, X11Keyboard.LEGACY));
        } finally {
            if (previous == null) System.clearProperty(property);
            else System.setProperty(property, previous);
        }
    }

    /**
     * A missing helper and unavailable system display leave ordinary shells available.
     * @throws Exception if a fixture operation fails
     */
    @Test
    void missingBackendsKeepNormalShellUsable() throws Exception {
        try (var forwarding = new ProfileX11(target(), temp, X11Keyboard.LEGACY, () -> null, settings -> {
            throw new IOException("No running system X11 display was found.");
        })) {
            forwarding.prepare(Credentials.EMPTY);
            try (var shell = forwarding.openShell(80, 24, (columns, rows) -> new ProbeShell())) {
                var status = new AtomicReference<String>();
                shell.watchStatus(status::set);
                assertTrue(status.get().contains("No running system X11 display"));
                assertTrue(shell.connected());
            }
        }
    }

    /**
     * Disconnect closes one profile's terminals, leaving another connection and reconnect isolated.
     * @throws Exception if a fixture operation fails
     */
    @Test
    void disconnectReleasesOnlyTheMatchingConnection() throws Exception {
        var firstShell = new ProbeShell();
        var secondShell = new ProbeShell();
        var reopened = new ProbeShell();
        try (var first = fallback(firstShell); var second = fallback(secondShell)) {
            first.prepare(Credentials.EMPTY);
            second.prepare(Credentials.EMPTY);
            var firstTab = first.openShell(80, 24, (columns, rows) -> fail("must use system backend"));
            try (var secondTab = second.openShell(80, 24, (columns, rows) -> fail("must use system backend"))) {
                first.close();
                firstTab.close();
                assertEquals(1, firstShell.closes.get());
                assertTrue(secondTab.connected());
                assertThrows(InterruptedException.class,
                        () -> first.openShell(80, 24, (columns, rows) -> fail("disconnected")));
                try (var reconnect = fallback(reopened)) {
                    reconnect.prepare(Credentials.EMPTY);
                    try (var tab = reconnect.openShell(80, 24, (columns, rows) -> fail("must use system backend"))) {
                        assertTrue(tab.connected());
                    }
                }
                assertEquals(1, reopened.closes.get());
                assertTrue(secondTab.connected());
            }
        }
        assertEquals(1, secondShell.closes.get());
    }

    /**
     * Builds a connection using an independent fake display and PTY.
     * @param shell shell owned by this connection
     * @return prepared-backend fixture
     */
    private ProfileX11 fallback(ProbeShell shell) {
        return new ProfileX11(target(), temp, X11Keyboard.LEGACY, () -> null,
                settings -> (columns, rows) -> shell);
    }

    /**
     * Provides a profile with explicitly enabled untrusted forwarding.
     * @return profile with the user's trust selection
     */
    private static SshConfig target() {
        var target = new SshConfig();
        target.setX11Forwarding(X11ForwardingMode.UNTRUSTED);
        return target;
    }

    /** Tracks the lifetime of a synthetic shell without connecting to a remote host. */
    private static final class ProbeShell implements SshShell {
        /** Close operations received by the underlying shell. */
        private final AtomicInteger closes = new AtomicInteger();

        /** Creates an unused shell for one forwarding connection. */
        private ProbeShell() {}

        /** {@inheritDoc} */
        @Override public InputStream output() { return InputStream.nullInputStream(); }
        /** {@inheritDoc} */
        @Override public OutputStream input() { return OutputStream.nullOutputStream(); }
        /** {@inheritDoc} */
        @Override public boolean connected() { return closes.get() == 0; }
        /** {@inheritDoc} */
        @Override public boolean transportConnected() { return connected(); }
        /** {@inheritDoc} */
        @Override public int exitStatus() { return 0; }
        /** {@inheritDoc} */
        @Override public void resize(int columns, int rows) { }
        /** {@inheritDoc} */
        @Override public void watchStatus(java.util.function.Consumer<String> status) { status.accept("system fixture"); }
        /** {@inheritDoc} */
        @Override public void close() { closes.incrementAndGet(); }
    }
}
