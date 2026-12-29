package com.ikalagaming.graphics.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests for turning a camera around a point. */
class OrbitCameraTest {
    /** The closest the camera gets. */
    private static final double CLOSEST = 0.5;

    /** The farthest the camera gets. */
    private static final double FARTHEST = 100;

    /** How far apart points may be after the camera's angles were rounded to floats. */
    private static final double CLOSE = 1e-4;

    /** A camera frame at 60 frames a second. */
    private static final double FRAME = 1.0 / 60;

    /** The camera moved. */
    private Camera camera;

    /** What moves it. */
    private OrbitCamera orbit;

    /** Start each test with a camera at the origin. */
    @BeforeEach
    void setUp() {
        camera = new Camera();
        orbit = new OrbitCamera(CLOSEST, FARTHEST, 10);
    }

    /**
     * Check that the camera looks at a point from the orbit's distance.
     *
     * @param point The point.
     */
    private void assertLooksAt(Vector3d point) {
        final Vector3d seen =
                OrbitCamera.forward(camera.getRotation().x, camera.getRotation().y, new Vector3d())
                        .mul(orbit.getDistance())
                        .add(camera.getPosition());
        assertEquals(0, seen.distance(point), CLOSE);
    }

    /**
     * How much of the view's height a sphere in its middle fills.
     *
     * @param radius The sphere's radius.
     * @param distance How far away its center is.
     * @return The fraction, over 1 if it doesn't fit.
     */
    private static double viewFilled(double radius, double distance) {
        return 2 * Math.asin(radius / distance) / OrbitCamera.FIELD_OF_VIEW;
    }

    /** No rotation looks down -z, and a positive pitch looks down. */
    @Test
    void testForward() {
        assertEquals(-1, OrbitCamera.forward(0, 0, new Vector3d()).z, 1e-9);
        assertTrue(OrbitCamera.forward(0.5, 0, new Vector3d()).y < 0);
        final Vector3d turned = OrbitCamera.orientation(0.2, 0.3).transform(new Vector3d(0, 0, -1));
        assertEquals(0, turned.distance(OrbitCamera.forward(0.2, 0.3, new Vector3d())), 1e-9);
    }

    /** Framing keeps the direction and stands back far enough, with the margin asked for. */
    @Test
    void testFrame() {
        camera.setRotation(0.4f, 1.0f);
        final Vector3d center = new Vector3d(10, 2, -3);
        orbit.frame(camera, center, 5);
        assertEquals(0.4f, camera.getRotation().x);
        assertEquals(1.0f, camera.getRotation().y);
        assertLooksAt(center);
        final double filled = viewFilled(5, orbit.getDistance());
        assertTrue(filled > 0.85 && filled < 1, "The sphere fills " + filled + " of the view");
        orbit.setFrameMargin(1.15);
        assertTrue(viewFilled(5, orbit.frameDistance(5)) < filled, "A wider margin");
    }

    /** Turning and zooming keep looking at the point. */
    @Test
    void testTurnAndZoom() {
        final Vector3d center = new Vector3d(1, 2, 3);
        orbit.frame(camera, center, 2);
        final double before = orbit.getDistance();
        orbit.turn(camera, 120, 40);
        assertEquals(before, orbit.getDistance());
        assertLooksAt(center);
        orbit.zoom(camera, 2);
        assertEquals(
                before * OrbitCamera.ZOOM_STEP * OrbitCamera.ZOOM_STEP, orbit.getDistance(), 1e-9);
        assertLooksAt(center);
    }

    /** The camera doesn't turn past straight up or down, or leave its distances. */
    @Test
    void testLimits() {
        orbit.turn(camera, 0, 1e6);
        assertEquals((float) OrbitCamera.MAX_PITCH, camera.getRotation().x);
        orbit.zoom(camera, 1000);
        assertEquals(CLOSEST, orbit.getDistance());
        orbit.zoom(camera, -1000);
        assertEquals(FARTHEST, orbit.getDistance());
        assertEquals(FARTHEST, orbit.frameDistance(1e6));
        // No farthest distance
        final OrbitCamera free = new OrbitCamera(CLOSEST, Double.POSITIVE_INFINITY, 10);
        free.look(camera, new Vector3d(), 0, 0, 1e6);
        assertEquals(1e6, free.getDistance());
    }

    /** Turning around a pivot off to the side leaves it where it is on screen. */
    @Test
    void testTurnAroundAPivot() {
        camera.setPosition(0, 2, 10);
        camera.setRotation(0.2f, 0.3f);
        final Vector3d pivot = new Vector3d(-4, 0, 0);
        final double before = camera.getPosition().distance(pivot);
        final Vector3d seen = seenFromCamera(pivot);
        orbit.turn(camera, pivot, 150, -60);
        assertEquals(before, camera.getPosition().distance(pivot), CLOSE);
        assertEquals(before, orbit.getDistance(), CLOSE);
        assertEquals(0, seenFromCamera(pivot).distance(seen), CLOSE);
    }

    /**
     * Where a point is from the camera, turned the way it looks.
     *
     * @param point The point.
     * @return It, in the camera's frame.
     */
    private Vector3d seenFromCamera(Vector3d point) {
        return OrbitCamera.orientation(camera.getRotation().x, camera.getRotation().y)
                .transpose()
                .transform(new Vector3d(point).sub(camera.getPosition()));
    }

    /** Panning by the view's height moves the point as far as is seen at its distance. */
    @Test
    void testPan() {
        orbit.look(camera, new Vector3d(), 0, 0, 10);
        orbit.pan(camera, 0, 500, 500);
        final double seen = 2 * 10 * Math.tan(OrbitCamera.FIELD_OF_VIEW / 2);
        assertEquals(0, orbit.getTarget().distance(0, seen, 0), CLOSE);
        assertLooksAt(new Vector3d(0, seen, 0));
    }

    /** The point goes with a camera that was flown, the same distance in front. */
    @Test
    void testFollow() {
        orbit.frame(camera, new Vector3d(), 1);
        final double before = orbit.getDistance();
        camera.setPosition(50, 0, 0);
        orbit.follow(camera);
        assertEquals(before, orbit.getDistance());
        assertLooksAt(orbit.getTarget());
        assertEquals(0, orbit.getTarget().distance(50, 0, -before), CLOSE);
    }

    /** A glide gets there over some frames, keeping the direction. */
    @Test
    void testGlide() {
        orbit.look(camera, new Vector3d(), 0.3, 0.6, 10);
        final Vector3d goal = new Vector3d(3, 1, -2);
        orbit.glideTo(goal, 4);
        orbit.glide(camera, FRAME);
        assertTrue(orbit.getTarget().distance(goal) > 1);
        for (int i = 0; i < 300; ++i) {
            orbit.glide(camera, FRAME);
        }
        assertEquals(goal, orbit.getTarget());
        assertEquals(4, orbit.getDistance());
        assertEquals(0.3f, camera.getRotation().x);
        assertLooksAt(goal);
    }

    /** Taking hold of the camera stops a glide; turning it doesn't. */
    @Test
    void testStoppingAGlide() {
        orbit.look(camera, new Vector3d(), 0, 0, 10);
        orbit.glideTo(new Vector3d(5, 0, 0), 10);
        orbit.turn(camera, 10, 0);
        orbit.glide(camera, FRAME);
        assertTrue(orbit.getTarget().x > 0);
        orbit.zoom(camera, 1);
        final Vector3d stopped = new Vector3d(orbit.getTarget());
        orbit.glide(camera, FRAME);
        assertEquals(stopped, orbit.getTarget());
    }
}
