package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.scene.MediumRegistry;
import com.ikalagaming.graphics.scene.MediumVolume;
import com.ikalagaming.graphics.scene.lights.LightRegistry;
import com.ikalagaming.graphics.scene.lights.LightType;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

/** Glowing media's stand-in lights, against integrals worked out the long way. */
class MediumLightsTest {

    /** The owner the test's volumes are added under. */
    private static final String OWNER = "test";

    /**
     * A uniform volume: no soft edge, no noise.
     *
     * @param shape Its shape.
     * @param halfSize Its half size.
     * @param density Its extinction.
     * @param emission Its glow.
     * @return The volume.
     */
    private static MediumVolume uniform(
            MediumVolume.Shape shape, Vector3f halfSize, float density, Vector3f emission) {
        return new MediumVolume(
                shape,
                new Vector3d(),
                new Quaternionf(),
                halfSize,
                density,
                new Vector3f(0.5f),
                emission,
                0,
                1,
                0,
                new Vector3f(),
                0);
    }

    /**
     * The intensity a uniform glowing ball sends out, summed over its face: each ring of it sends
     * back {@code e (1 - exp(-s chord))}.
     *
     * @param radius The ball's radius.
     * @param density Its extinction.
     * @param emission Its glow per unit of density.
     * @return The intensity.
     */
    private static double ballIntensity(double radius, double density, double emission) {
        final int rings = 20_000;
        double sum = 0;
        for (int i = 0; i < rings; ++i) {
            final double b = (i + 0.5) / rings * radius;
            final double chord = 2 * Math.sqrt(radius * radius - b * b);
            sum += -Math.expm1(-density * chord) * 2 * Math.PI * b * (radius / rings);
        }
        return emission * sum;
    }

    /** A thin glowing volume sends out all of its glow, density times glow times its volume. */
    @Test
    void testThinVolumeSendsAllOfItsGlow() {
        for (MediumVolume.Shape shape : MediumVolume.Shape.values()) {
            final MediumVolume volume =
                    uniform(shape, new Vector3f(1.5f, 2, 0.75f), 1e-4f, new Vector3f(3));
            final double all = 3 * 1e-4 * MediumLights.solidVolume(volume);
            assertEquals(all, MediumLights.intensity(volume, 3), all * 1e-3, shape.name());
        }
    }

    /** A thick ball sends out its glowing face: its glow times its projected area. */
    @Test
    void testThickBallSendsItsFace() {
        final MediumVolume volume =
                uniform(MediumVolume.Shape.SPHERE, new Vector3f(2), 50, new Vector3f(1));
        assertEquals(Math.PI * 4, MediumLights.intensity(volume, 1), 1e-6);
        assertEquals(2, MediumLights.radius(volume), 1e-9);
    }

    /** Between thin and thick, the mean chord's estimate stays within 5% of the ball's integral. */
    @Test
    void testBallIsCloseToItsIntegral() {
        for (double density : new double[] {0.1, 0.5, 1, 2, 5}) {
            final MediumVolume volume =
                    uniform(
                            MediumVolume.Shape.SPHERE,
                            new Vector3f(1),
                            (float) density,
                            new Vector3f(2));
            final double exact = ballIntensity(1, density, 2);
            final double estimate = MediumLights.intensity(volume, 2);
            assertEquals(exact, estimate, exact * 0.05, "density " + density);
        }
    }

    /**
     * A box's mean projected area is a quarter of its surface, as the area it covers averaged over
     * evenly spread ways of looking at it.
     */
    @Test
    void testBoxAreaIsItsAverageOverWays() {
        final Vector3f half = new Vector3f(0.5f, 1, 2);
        final MediumVolume volume = uniform(MediumVolume.Shape.BOX, half, 1, new Vector3f(1));
        // Facing a way n, a box covers |n.x| 4 hy hz + |n.y| 4 hx hz + |n.z| 4 hx hy
        final int steps = 400;
        double sum = 0;
        double weights = 0;
        for (int i = 0; i < steps; ++i) {
            final double z = -1 + (i + 0.5) * 2.0 / steps;
            final double across = Math.sqrt(1 - z * z);
            for (int j = 0; j < steps; ++j) {
                final double phi = (j + 0.5) * 2 * Math.PI / steps;
                final double x = across * Math.cos(phi);
                final double y = across * Math.sin(phi);
                sum +=
                        Math.abs(x) * 4 * half.y * half.z
                                + Math.abs(y) * 4 * half.x * half.z
                                + Math.abs(z) * 4 * half.x * half.y;
                weights += 1;
            }
        }
        assertEquals(sum / weights, MediumLights.meanProjectedArea(volume), 1e-3);
    }

    /** A soft edge counts as half its width of medium, and noise as half its strength. */
    @Test
    void testEdgeAndNoiseTakeTheirMeans() {
        final MediumVolume soft =
                new MediumVolume(
                        MediumVolume.Shape.SPHERE,
                        new Vector3d(),
                        new Quaternionf(),
                        new Vector3f(3),
                        2,
                        new Vector3f(0.5f),
                        new Vector3f(1),
                        2,
                        1,
                        1,
                        new Vector3f(),
                        0);
        final MediumVolume solid =
                uniform(MediumVolume.Shape.SPHERE, new Vector3f(2), 1, new Vector3f(1));
        assertEquals(MediumLights.solidVolume(solid), MediumLights.solidVolume(soft), 1e-9);
        assertEquals(1, MediumLights.meanDensity(soft), 1e-9);
        assertEquals(MediumLights.intensity(solid, 1), MediumLights.intensity(soft, 1), 1e-9);
    }

    /**
     * Only glowing volumes get a light, at their middle, colored by their glow, as bright as their
     * brightest channel's glow sends out, and reaching past their ball.
     */
    @Test
    void testGatherMakesLightsForGlowingVolumes() {
        final MediumRegistry registry = new MediumRegistry();
        final MediumVolume glowing =
                uniform(MediumVolume.Shape.SPHERE, new Vector3f(1), 1, new Vector3f(4, 2, 0))
                        .withCenter(new Vector3d(10, 5, -3));
        registry.add(OWNER, glowing);
        registry.add(
                OWNER, uniform(MediumVolume.Shape.BOX, new Vector3f(1), 1, new Vector3f(0, 0, 0)));
        final MediumLights lights = new MediumLights();
        lights.gather(registry, new Vector3d(), 1000);
        assertEquals(1, lights.getCount());
        final LightRegistry.View light = lights.get(0);
        assertEquals(LightType.POINT, light.type());
        assertEquals(new Vector3d(10, 5, -3), light.position());
        assertEquals(new Vector3f(1, 0.5f, 0), light.color());
        assertEquals(MediumLights.intensity(glowing, 4), light.intensity(), 1e-4);
        assertEquals(1, light.radius(), 1e-6);
        assertEquals(MediumLights.NO_SLOT, light.slot());
        assertTrue(light.range() > light.radius());

        // Out of view, none
        lights.gather(registry, new Vector3d(), 1);
        assertEquals(0, lights.getCount());
    }
}
