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
        assertEquals(MOVE, new DragModifiers(false, false).effect(true));
        assertEquals(COPY, new DragModifiers(false, false).effect(false));
        assertEquals(COPY, new DragModifiers(true, false).effect(true));
        assertEquals(MOVE, new DragModifiers(false, true).effect(false));
        assertEquals(COPY, new DragModifiers(true, true).effect(true));
    }
}
