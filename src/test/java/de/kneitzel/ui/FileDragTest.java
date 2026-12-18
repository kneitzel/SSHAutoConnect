package de.kneitzel.ui;

import org.junit.jupiter.api.Test;
import static de.kneitzel.runtime.FileOperations.Action.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks platform gestures independently of the test host. */
class FileDragTest {
    /** Creates the drag-policy fixture. */
    FileDragTest() {}

    /** Locality applies only without an explicit action. */
    @Test void platformOverrides() {
        for (boolean mac : new boolean[]{true, false}) {
            assertEquals(MOVE, FileDrag.effect(true, mac, false, false, false, false));
            assertEquals(COPY, FileDrag.effect(false, mac, false, false, false, false));
            assertEquals(COPY, FileDrag.effect(true, mac, mac, false, !mac, false));
            assertEquals(MOVE, FileDrag.effect(false, mac, false, mac, false, !mac));
        }
    }
}
