package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests dragging a node's points in the 3D view. */
class PointHandlesTest {
    /** Points read as nodes write them, and write back to a tenth of a millimeter. */
    @Test
    void testParseAndFormat() {
        final List<double[]> points = PointHandles.parse("0, 0.5, -0.02; 0.1,0.2,0.3;");
        assertEquals(2, points.size());
        assertEquals(-0.02, points.get(0)[2], 1e-12);
        assertEquals("0, 0.5, -0.02; 0.1, 0.2, 0.3", PointHandles.format(points));
        assertEquals("0.1235", PointHandles.number(0.123_456_78));
        assertEquals("0", PointHandles.number(-0.000_01));
        // Expressions and parameters can't be dragged
        assertNull(PointHandles.parse("0, $height, 0; 0, 1, 0"));
        assertNull(PointHandles.parse("0, 1"));
    }

    /** A drag moves its point as it goes and sets the text once, when let go. */
    @Test
    void testDrag() {
        final List<String> edits = new ArrayList<>();
        final PointHandles handles =
                new PointHandles(PointHandles.parse("0, 0, 0; 1, 1, 1"), edits::add);
        assertEquals(2, handles.count());
        handles.moved(1, new Vector3d(1, 2, 1), false);
        final Vector3d at = new Vector3d();
        handles.position(1, at);
        assertEquals(2, at.y, 1e-12);
        assertEquals(List.of(), edits);
        handles.moved(1, new Vector3d(1, 2.5, 1), true);
        assertEquals(List.of("0, 0, 0; 1, 2.5, 1"), edits);
    }
}
