package de.kneitzel.runtime;

import de.kneitzel.SshConfig;
import de.kneitzel.model.X11Mode;

import java.io.IOException;

/** Selects a backend from the saved policy and the outcome of an authenticated display probe. */
final class X11DisplayChoice {
    /** Outcomes that are relevant to automatic backend selection. */
    enum Availability {
        /** The local X client completed setup on the selected screen. */
        READY,
        /** Discovery found no display or the discovered endpoint is gone. */
        ABSENT
    }

    /** Resolves and authenticates a candidate system display off the FX thread. */
    @FunctionalInterface
    interface Probe {
        /** Determines availability or throws a diagnostic for an ambiguous or explicit failure. */
        Availability check(SshConfig target) throws IOException, InterruptedException;
    }

    /** Returns the effective backend, preserving the profile's forwarding trust on fallback. */
    static X11Mode select(SshConfig target, Probe probe) throws IOException, InterruptedException {
        if (target.getX11Mode() != X11Mode.AUTOMATIC) return target.getX11Mode();
        if (probe.check(target) == Availability.READY) return X11Mode.SYSTEM;
        if (!target.isAllowPrivateX11())
            throw new IOException(
                    "No system X11 display. Enable integrated fallback in this profile to use"
                        + " WeirdX.");
        return target.isTrustedX11() ? X11Mode.PRIVATE : X11Mode.PRIVATE_UNTRUSTED;
    }

    /** All selection state belongs to the captured profile. */
    private X11DisplayChoice() {}
}
