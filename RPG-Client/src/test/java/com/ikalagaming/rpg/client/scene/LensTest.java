package com.ikalagaming.rpg.client.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector2f;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Tests finding what is where on the screen. */
class LensTest {

    private final MapCamera camera = new MapCamera();
    private final Lens lens = new Lens();

    private void look(double yaw) {
        camera.set(new Vector3d(5, 0, 3), yaw, 40, 14);
        lens.set(camera, 100, 50, 1600, 900);
    }

    @Test
    void theFocusIsInTheMiddle() {
        look(30);
        final Vector2f at = new Vector2f();
        assertTrue(lens.project(camera.getFocus(), at));
        assertEquals(900, at.x, 0.01);
        assertEquals(500, at.y, 0.01);
        // To the right of someone looking north is east, and up is up
        look(0);
        lens.project(new Vector3d(camera.getFocus()).add(1, 0, 0), at);
        assertTrue(at.x > 900);
        lens.project(new Vector3d(camera.getFocus()).add(0, 1, 0), at);
        assertTrue(at.y < 500);
        assertFalse(lens.project(new Vector3d(camera.getEye()).add(0, 1, 5), at));
    }

    @Test
    void waysLeadBackToWhereTheyAreFrom() {
        for (double yaw : new double[] {0, 75, 200, 310}) {
            look(yaw);
            final Vector3d way = lens.way(400, 700, new Vector3d());
            assertEquals(1, way.length(), 1e-9);
            final Vector2f at = new Vector2f();
            assertTrue(lens.project(new Vector3d(lens.getEye()).fma(9, way), at));
            assertEquals(400, at.x, 0.01);
            assertEquals(700, at.y, 0.01);
        }
    }

    @Test
    void turnedBoxesAreHitWhereTheyAre() {
        final Bounds bounds = new Bounds(2, 0.4, 1);
        final Vector3d down = new Vector3d(0, -1, 0);
        bounds.move(new Vector3d(5, 0, 3), 0);
        assertEquals(9, bounds.hit(new Vector3d(5.9, 10, 3), down), 1e-9);
        assertEquals(Double.POSITIVE_INFINITY, bounds.hit(new Vector3d(5, 10, 3.9), down));
        // Counterclockwise from above, what was east is north
        bounds.move(new Vector3d(5, 0, 3), Math.toRadians(60));
        final double x = 5 + 0.9 * Math.cos(Math.toRadians(60));
        final double z = 3 - 0.9 * Math.sin(Math.toRadians(60));
        assertEquals(9, bounds.hit(new Vector3d(x, 10, z), down), 1e-9);
        assertEquals(Double.POSITIVE_INFINITY, bounds.hit(new Vector3d(x, 10, 6 - z), down));
        // Behind is not in the way
        assertEquals(
                Double.POSITIVE_INFINITY,
                bounds.hit(new Vector3d(5, 10, 3), new Vector3d(0, 1, 0)));
    }

    @Test
    void outlinesGoAroundEveryCorner() {
        look(25);
        final Bounds bounds = new Bounds(1, 1, 1);
        bounds.move(new Vector3d(5, 0, 3), 0.4);
        final Outline outline = new Outline();
        assertTrue(outline.around(bounds, lens));
        // A cube seen from above and the side shows six of its corners around it
        assertEquals(6, outline.getSize());
        final Vector2f at = new Vector2f();
        for (int i = 0; i < Bounds.CORNERS; ++i) {
            lens.project(bounds.corner(i, new Vector3d()), at);
            for (int j = 0; j < outline.getSize(); ++j) {
                final Vector2f one = outline.getPoints()[j];
                final Vector2f other = outline.getPoints()[(j + 1) % outline.getSize()];
                assertTrue(
                        (other.x - one.x) * (at.y - one.y) - (other.y - one.y) * (at.x - one.x)
                                > -1,
                        "Corner " + i + " is outside");
            }
        }
    }
}
