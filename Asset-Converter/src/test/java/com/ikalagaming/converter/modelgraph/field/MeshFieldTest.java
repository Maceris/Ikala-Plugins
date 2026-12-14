package com.ikalagaming.converter.modelgraph.field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Random;

/** Tests fields of closed meshes. */
class MeshFieldTest {
    /** A unit cube's corners, from 0 to 1. */
    private static final double[] CUBE = {
        0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0, 0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1
    };

    /** The cube's faces, wound outward. */
    private static final int[] CUBE_FACES = {
        0, 2, 1, 0, 3, 2, 4, 5, 6, 4, 6, 7, 0, 1, 5, 0, 5, 4, 3, 7, 6, 3, 6, 2, 0, 4, 7, 0, 7, 3, 1,
        2, 6, 1, 6, 5
    };

    /**
     * A tube along y from 0 to 1, open at both ends.
     *
     * @param sides How many sides.
     * @param radius Its radius.
     * @return Its mesh.
     */
    static MeshField.Triangles tube(int sides, double radius) {
        final double[] positions = new double[sides * 2 * 3];
        final int[] triangles = new int[sides * 6];
        for (int i = 0; i < sides; ++i) {
            final double angle = 2 * Math.PI * i / sides;
            for (int end = 0; end < 2; ++end) {
                final int v = i * 2 + end;
                positions[v * 3] = radius * Math.cos(angle);
                positions[v * 3 + 1] = end;
                positions[v * 3 + 2] = -radius * Math.sin(angle);
            }
            final int a = i * 2;
            final int b = ((i + 1) % sides) * 2;
            // Outward: counter-clockwise seen from outside
            triangles[i * 6] = a;
            triangles[i * 6 + 1] = b;
            triangles[i * 6 + 2] = b + 1;
            triangles[i * 6 + 3] = a;
            triangles[i * 6 + 4] = b + 1;
            triangles[i * 6 + 5] = a + 1;
        }
        return new MeshField.Triangles(positions, triangles);
    }

    /** A cube's distances are exact inside and out, near faces, edges and corners. */
    @Test
    void testCube() {
        final Sdf cube = new MeshField(MeshField.surface(CUBE, CUBE_FACES), "skin");
        assertEquals(-0.5, cube.distance(0.5, 0.5, 0.5), 1e-9);
        assertEquals(-0.1, cube.distance(0.1, 0.5, 0.5), 1e-9);
        assertEquals(0.3, cube.distance(1.3, 0.5, 0.5), 1e-9);
        assertEquals(Math.sqrt(0.08), cube.distance(1.2, 1.2, 0.5), 1e-9);
        assertEquals(Math.sqrt(0.12), cube.distance(-0.2, -0.2, -0.2), 1e-9);
        assertEquals("skin", cube.slot(0, 0, 0));
        assertEquals(0, cube.bounds().min(0), 1e-12);
        assertEquals(1, cube.bounds().max(2), 1e-12);
        // Exact, so it changes by no more than a meter a meter
        final Random random = new Random(7);
        for (int i = 0; i < 2000; ++i) {
            final double[] p = {
                random.nextDouble() * 2 - 0.5,
                random.nextDouble() * 2 - 0.5,
                random.nextDouble() * 2 - 0.5
            };
            final double[] q = {
                p[0] + random.nextGaussian() * 0.05,
                p[1] + random.nextGaussian() * 0.05,
                p[2] + random.nextGaussian() * 0.05
            };
            final double change =
                    Math.abs(cube.distance(p[0], p[1], p[2]) - cube.distance(q[0], q[1], q[2]));
            final double apart =
                    Math.sqrt(
                            (p[0] - q[0]) * (p[0] - q[0])
                                    + (p[1] - q[1]) * (p[1] - q[1])
                                    + (p[2] - q[2]) * (p[2] - q[2]));
            assertTrue(change <= apart + 1e-9, change + " over " + apart);
        }
    }

    /** An open tube is capped at its ends into a closed one, inside where it should be. */
    @Test
    void testCapped() {
        final MeshField.Triangles open = tube(16, 0.2);
        assertThrows(
                IllegalArgumentException.class,
                () -> MeshField.surface(open.positions(), open.triangles()));
        final MeshField.Triangles closed = MeshField.capped(open.positions(), open.triangles());
        assertEquals(open.triangles().length + 16 * 3 * 2, closed.triangles().length);
        final Sdf tube =
                new MeshField(MeshField.surface(closed.positions(), closed.triangles()), "");
        assertTrue(tube.distance(0, 0.5, 0) < -0.19);
        assertEquals(0.1, tube.distance(0, 1.1, 0), 1e-9);
        assertEquals(0.1, tube.distance(0, -0.1, 0), 1e-9);
        assertTrue(tube.distance(0.3, 0.5, 0) > 0.09);
        // Split vertices, as exporters write them, weld back together
        final double[] split = new double[open.triangles().length * 3];
        final int[] corners = new int[open.triangles().length];
        for (int i = 0; i < corners.length; ++i) {
            System.arraycopy(open.positions(), open.triangles()[i] * 3, split, i * 3, 3);
            corners[i] = i;
        }
        final MeshField.Triangles welded = MeshField.capped(split, corners);
        assertEquals(closed.positions().length, welded.positions().length);
    }
}
