package de.kneitzel.runtime;

import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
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
}
