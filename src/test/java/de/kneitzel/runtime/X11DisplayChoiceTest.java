package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.*;

import de.kneitzel.SshConfig;
import de.kneitzel.model.X11Mode;

import org.junit.jupiter.api.Test;

import java.io.IOException;

/** Exercises explicit backends, automatic fallback and probe failure policy. */
class X11DisplayChoiceTest {
    /** Explicit policies bypass probing, including an unconfigured environment. */
    @Test
    void explicitModes() throws Exception {
        var target = new SshConfig();
        for (var mode : new X11Mode[] {X11Mode.SYSTEM, X11Mode.PRIVATE, X11Mode.PRIVATE_UNTRUSTED}) {
            target.setX11Mode(mode);
            assertEquals(mode, X11DisplayChoice.select(target, t -> fail("Explicit mode probed")));
        }
    }

    /** Only proved absence permits an opted-in automatic fallback. */
    @Test
    void automaticMode() throws Exception {
        var target = new SshConfig();
        target.setX11Mode(X11Mode.AUTOMATIC);
        assertEquals(
                X11Mode.SYSTEM,
                X11DisplayChoice.select(target, t -> X11DisplayChoice.Availability.READY));
        assertThrows(
                IOException.class,
                () -> X11DisplayChoice.select(target, t -> X11DisplayChoice.Availability.ABSENT));
        target.setAllowPrivateX11(true);
        assertEquals(
                X11Mode.PRIVATE_UNTRUSTED,
                X11DisplayChoice.select(target, t -> X11DisplayChoice.Availability.ABSENT));
        target.setTrustedX11(true);
        assertEquals(
                X11Mode.PRIVATE,
                X11DisplayChoice.select(target, t -> X11DisplayChoice.Availability.ABSENT));
        for (String message :
                new String[] {
                    "Explicit display unavailable",
                    "Authorization rejected",
                    "xauth missing",
                    "Probe timed out"
                }) {
            var failure = new IOException(message);
            assertSame(
                    failure,
                    assertThrows(
                            IOException.class,
                            () ->
                                    X11DisplayChoice.select(
                                            target,
                                            t -> {
                                                throw failure;
                                            })));
        }
        assertThrows(
                InterruptedException.class,
                () ->
                        X11DisplayChoice.select(
                                target,
                                t -> {
                                    throw new InterruptedException();
                                }));
    }
}
