package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.debug.DebugLine;
import com.ikalagaming.graphics.scene.debug.DebugShape;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The edges drawn around a block model's whole cells. */
class SceneOverlaysCellsTest {

    /**
     * The lines for a footprint, each as its two ends.
     *
     * @param size The footprint.
     * @return The lines.
     */
    private static List<DebugLine> lines(int... size) {
        final List<DebugShape> out = new ArrayList<>();
        SceneOverlays.cellLines(size, out);
        final List<DebugLine> lines = new ArrayList<>();
        for (DebugShape shape : out) {
            lines.add((DebugLine) shape);
        }
        return lines;
    }

    /** One cell is the 12 edges of a 1 m cube. */
    @Test
    void oneCellIsACube() {
        final List<DebugLine> lines = lines(1, 1, 1);
        assertEquals(12, lines.size());
        for (DebugLine line : lines) {
            assertEquals(1.0, line.from().distance(line.to()), 1e-9);
        }
    }

    /**
     * A door's 1 x 2 x 1 shares the middle square: 4 upright edges 2 m tall and three squares of 4
     * edges, each drawn once.
     */
    @Test
    void tallModelSharesItsMiddleSquare() {
        final List<DebugLine> lines = lines(1, 2, 1);
        assertEquals(4 + 3 * 4, lines.size());
        final Set<String> seen = new HashSet<>();
        int upright = 0;
        for (DebugLine line : lines) {
            assertTrue(seen.add(line.from() + ">" + line.to()), "drawn twice: " + line);
            if (line.from().y() != line.to().y()) {
                ++upright;
                assertEquals(2.0, line.to().y() - line.from().y(), 1e-9);
            }
        }
        assertEquals(4, upright);
        assertTrue(
                lines.stream()
                        .anyMatch(
                                line ->
                                        line.from().equals(new Vector3d(0, 1, 0))
                                                && line.to().equals(new Vector3d(1, 1, 0))));
    }
}
