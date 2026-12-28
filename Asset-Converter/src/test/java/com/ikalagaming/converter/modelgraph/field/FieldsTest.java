package com.ikalagaming.converter.modelgraph.field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.noise.Noise;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;

/** Tests the distance fields: exact distances where they are exact, and every one a bound. */
class FieldsTest {
    /** Slot names used across tests. */
    private static final String FUR = "fur";

    /** A second slot. */
    private static final String CLAW = "claw";

    /** Allowed error for exact distances. */
    private static final double EPSILON = 1e-9;

    /** A sphere at the origin. */
    private static final Sdf BALL = new Primitives.Sphere(new double[3], 0.1, FUR);

    /** A capsule along y. */
    private static final Sdf ROD =
            new Primitives.Capsule(
                    new double[] {0, 0, 0}, new double[] {0, 0.3, 0}, 0.03, 0.03, FUR);

    /** A cone curled toward +z. */
    private static final Sdf HOOK =
            Primitives.cone(
                    new double[] {0, 0, 0},
                    new double[] {0, 1, 0},
                    0.05,
                    0.008,
                    0.0005,
                    90,
                    new double[] {0, 0, 1},
                    CLAW);

    /** Exact shapes give the exact distance. */
    @Test
    void testExactDistances() {
        assertEquals(-0.1, BALL.distance(0, 0, 0), EPSILON);
        assertEquals(0.2, BALL.distance(0.3, 0, 0), EPSILON);
        final Sdf box =
                new Primitives.RoundedBox(new double[3], new double[] {0.2, 0.4, 0.6}, 0, FUR);
        assertEquals(0.05, box.distance(0.15, 0, 0), EPSILON);
        assertEquals(-0.1, box.distance(0, 0, 0), EPSILON);
        assertEquals(Math.sqrt(0.02), box.distance(0.2, 0.3, 0), EPSILON);
        final Sdf rounded =
                new Primitives.RoundedBox(new double[3], new double[] {0.2, 0.2, 0.2}, 0.05, FUR);
        // The corner is cut back to a ball of the rounding radius
        final double corner = 0.05 * Math.sqrt(3) - 0.05;
        assertEquals(corner, rounded.distance(0.1, 0.1, 0.1), EPSILON);
        assertEquals(0.07, ROD.distance(0.1, 0.15, 0), EPSILON);
        assertEquals(0.07, ROD.distance(0, 0.4, 0), EPSILON);
        assertEquals(0.07, ROD.distance(0, -0.1, 0), EPSILON);
        // A tapered capsule along x: radius 0.1 at 0, 0.05 at 1; beside its middle the surface's
        // slope tilts the nearest point, so compare with a cone's exact distance
        final Sdf taper =
                new Primitives.Capsule(new double[3], new double[] {1, 0, 0}, 0.1, 0.05, FUR);
        final double slope = Math.asin(0.05 / 1.0);
        final double expected = (0.5 - 0.075 / Math.cos(slope)) * Math.cos(slope);
        assertEquals(expected, taper.distance(0.5, 0.5, 0), 1e-3);
        // One ball holding the other is that ball
        final Sdf held =
                new Primitives.Capsule(new double[3], new double[] {0.01, 0, 0}, 0.1, 0.02, FUR);
        assertEquals(0.1, held.distance(0, 0.2, 0), EPSILON);
    }

    /** An ellipsoid's distance is a bound, and exact along its smallest radius. */
    @Test
    void testEllipsoid() {
        final Sdf egg = new Primitives.Ellipsoid(new double[3], new double[] {0.1, 0.2, 0.3}, FUR);
        assertEquals(0.05, egg.distance(0.15, 0, 0), EPSILON);
        assertTrue(egg.distance(0, 0.25, 0) <= 0.05 + EPSILON);
        assertEquals(0, egg.distance(0, 0, 0.3), EPSILON);
    }

    /** A sweep's tube passes through its control points with their radii. */
    @Test
    void testSweep() {
        final Primitives.Sweep sweep =
                Primitives.Sweep.through(
                        List.of(
                                new double[] {0, 0, 0},
                                new double[] {0.1, 0.1, 0},
                                new double[] {0.2, 0, 0}),
                        new double[] {0.02, 0.01, 0.02},
                        FUR);
        assertEquals(-0.02, sweep.distance(0, 0, 0), EPSILON);
        assertEquals(-0.01, sweep.distance(0.1, 0.1, 0), 1e-6);
        assertEquals(-0.02, sweep.distance(0.2, 0, 0), EPSILON);
        assertTrue(sweep.distance(0.1, 0, 0) > 0, "the curve arcs up between its ends");
        assertEquals(2 * Primitives.PIECES_PER_SPAN + 1, sweep.points().size());
    }

    /** A curled cone's tip ends a quarter turn round, toward its curl. */
    @Test
    void testHook() {
        final Primitives.Sweep hook = (Primitives.Sweep) HOOK;
        final double[] tip = hook.points().getLast();
        final double bend = 0.05 / (Math.PI / 2);
        assertEquals(bend, tip[1], 1e-9);
        assertEquals(bend, tip[2], 1e-9);
        assertEquals(0, tip[0], 1e-12);
        assertTrue(HOOK.distance(0, 0, 0) < 0);
        // Straight, it reaches its length along its direction
        final Primitives.Sweep straight =
                Primitives.cone(
                        new double[3],
                        new double[] {2, 0, 0},
                        0.05,
                        0.01,
                        0,
                        0,
                        new double[3],
                        CLAW);
        assertEquals(0.05, straight.points().getLast()[0], EPSILON);
        assertEquals(0, straight.distance(0.05, 0, 0), EPSILON);
    }

    /** An ellipsoid far longer than it is wide, whose field is far less than the distance. */
    private static final Primitives.Ellipsoid LONG_EGG =
            new Primitives.Ellipsoid(new double[3], new double[] {0.03, 0.3, 0.03}, FUR);

    /** Every field changes by at most a meter per meter, so its distance is a bound. */
    @Test
    void testBounds() {
        final Map<String, Sdf> fields =
                Map.ofEntries(
                        Map.entry("ball", BALL),
                        Map.entry("rod", ROD),
                        Map.entry("hook", HOOK),
                        Map.entry(
                                "egg",
                                new Primitives.Ellipsoid(
                                        new double[3], new double[] {0.05, 0.2, 0.1}, FUR)),
                        Map.entry(
                                "box",
                                new Primitives.RoundedBox(
                                        new double[] {0.1, 0, 0},
                                        new double[] {0.1, 0.2, 0.3},
                                        0.02,
                                        FUR)),
                        Map.entry(
                                "union",
                                new Operations.Combined(Operations.Blend.UNION, BALL, ROD, 0.05)),
                        Map.entry(
                                "subtract",
                                new Operations.Combined(
                                        Operations.Blend.SUBTRACT, BALL, ROD, 0.05)),
                        Map.entry(
                                "intersect",
                                new Operations.Combined(
                                        Operations.Blend.INTERSECT, BALL, ROD, 0.05)),
                        Map.entry(
                                "turn",
                                Operations.Placed.turned(
                                        ROD, new double[] {30, 45, 60}, new double[] {0, 0.1, 0})),
                        Map.entry("move", Operations.Placed.moved(ROD, new double[] {0.1, 0, 0})),
                        Map.entry(
                                "scale",
                                new Operations.Scaled(
                                        ROD, new double[] {2, 0.5, 1}, new double[3])),
                        Map.entry(
                                "mirror",
                                new Operations.Mirrored(
                                        Operations.Placed.moved(BALL, new double[] {0.15, 0, 0}),
                                        new boolean[] {true, false, false},
                                        new double[3])),
                        Map.entry(
                                "repeat",
                                new Operations.Repeated(BALL, 3, new double[] {0.15, 0, 0})),
                        Map.entry("bend", Operations.Warped.bend(ROD, 1, 0, new double[3], 200)),
                        Map.entry(
                                "twist",
                                Operations.Warped.twist(
                                        new Primitives.RoundedBox(
                                                new double[] {0, 0.15, 0},
                                                new double[] {0.1, 0.3, 0.04},
                                                0,
                                                FUR),
                                        1,
                                        new double[3],
                                        300)),
                        Map.entry(
                                "taper",
                                Operations.Warped.taper(ROD, 1, new double[3], 0, 0.3, 0.2)),
                        Map.entry(
                                "widen", Operations.Warped.taper(ROD, 1, new double[3], 0, 0.3, 3)),
                        Map.entry("displace", new Operations.Displaced(BALL, 0.01, 0.03, 3, 7)),
                        Map.entry(
                                "long egg blended",
                                new Operations.Combined(
                                        Operations.Blend.UNION,
                                        LONG_EGG,
                                        new Primitives.Ellipsoid(
                                                new double[] {0.02, 0, 0},
                                                new double[] {0.03, 0.3, 0.03},
                                                FUR),
                                        0.04)),
                        Map.entry(
                                "long egg displaced",
                                new Operations.Displaced(
                                        new Operations.Scaled(
                                                LONG_EGG, new double[] {1, 1.5, 1}, new double[3]),
                                        0.01,
                                        0.1,
                                        1,
                                        7)));
        final Random random = new Random(42);
        for (Map.Entry<String, Sdf> entry : fields.entrySet()) {
            final Sdf field = entry.getValue();
            final Aabb box = field.bounds();
            assertFalse(box.isEmpty(), entry.getKey());
            final Aabb near = box.grow(0.02);
            double steepest = 0;
            for (int i = 0; i < 4000; ++i) {
                final double[] a = inside(near, random);
                final double[] b = new double[3];
                final double reach = random.nextBoolean() ? 0.001 : 0.05;
                for (int axis = 0; axis < 3; ++axis) {
                    b[axis] = a[axis] + (random.nextDouble() - 0.5) * reach;
                }
                final double apart = Primitives.length(a[0] - b[0], a[1] - b[1], a[2] - b[2]);
                final double change =
                        Math.abs(
                                field.distance(a[0], a[1], a[2])
                                        - field.distance(b[0], b[1], b[2]));
                steepest = Math.max(steepest, change / apart);
            }
            assertTrue(steepest <= 1 + 1e-6, entry.getKey() + " changes " + steepest + " a meter");
            // Anywhere past the box for an amount, the field is more than the amount
            final Aabb within = field.within(0.01);
            for (int i = 0; i < 2000; ++i) {
                final double[] p = inside(within.grow(0.05), random);
                if (within.distance(p[0], p[1], p[2]) > 0) {
                    assertTrue(
                            field.distance(p[0], p[1], p[2]) > 0.01,
                            entry.getKey() + " outside its box for an amount");
                }
            }
            // Outside its box the field is outside the shape
            for (int i = 0; i < 500; ++i) {
                final double[] p = inside(box.grow(0.05), random);
                if (box.distance(p[0], p[1], p[2]) > 0) {
                    assertTrue(
                            field.distance(p[0], p[1], p[2]) > 0,
                            entry.getKey() + " outside its box");
                }
            }
        }
    }

    /** The noise kernel's slope is within what displacement divides by. */
    @Test
    void testNoiseSlope() {
        final Random random = new Random(3);
        final double h = 1e-4;
        double steepest = 0;
        for (int i = 0; i < 20_000; ++i) {
            final double x = random.nextDouble() * 20;
            final double y = random.nextDouble() * 20;
            final double z = random.nextDouble() * 20;
            final double here = Noise.fractal(Noise.Kind.GRADIENT, x, y, z, 1, 0.5f, 11);
            final double dx = Noise.fractal(Noise.Kind.GRADIENT, x + h, y, z, 1, 0.5f, 11) - here;
            final double dy = Noise.fractal(Noise.Kind.GRADIENT, x, y + h, z, 1, 0.5f, 11) - here;
            final double dz = Noise.fractal(Noise.Kind.GRADIENT, x, y, z + h, 1, 0.5f, 11) - here;
            steepest = Math.max(steepest, Primitives.length(dx, dy, dz) / h);
        }
        assertTrue(steepest < Operations.NOISE_SLOPE, "noise slope " + steepest);
    }

    /** A bend curls toward its side, and a twist turns cross sections. */
    @Test
    void testWarpDirections() {
        final Sdf bent = Operations.Warped.bend(ROD, 1, 0, new double[3], 300);
        // The rod's top curls over toward +x
        final double angle = Math.toRadians(300) * 0.3;
        final double radius = 1 / Math.toRadians(300);
        final double[] top = {radius * (1 - Math.cos(angle)), radius * Math.sin(angle), 0};
        assertTrue(bent.distance(top[0], top[1], top[2]) < 0, "the top is round toward +x");
        assertTrue(bent.distance(-top[0], top[1], top[2]) > 0);
        final Sdf flat =
                new Primitives.RoundedBox(
                        new double[] {0, 0.15, 0}, new double[] {0.1, 0.3, 0.01}, 0, FUR);
        final Sdf twisted = Operations.Warped.twist(flat, 1, new double[3], 600);
        // A quarter turn up, halfway, the flat slab lies along z
        final double quarter = 90 / 600.0;
        assertTrue(twisted.distance(0, quarter, 0.04) < 0);
        assertTrue(twisted.distance(0.04, quarter, 0) > 0);
        final Sdf tapered = Operations.Warped.taper(ROD, 1, new double[3], 0, 0.3, 0.5);
        assertTrue(tapered.distance(0.02, 0.29, 0) > 0, "the top is half as wide");
        assertTrue(tapered.distance(0.02, 0.01, 0) < 0);
    }

    /** Blends and copies give the slot of the shape that decides the surface there. */
    @Test
    void testSlots() {
        final Sdf claw =
                Operations.Placed.moved(
                        new Primitives.Sphere(new double[3], 0.05, CLAW), new double[] {0, 0.3, 0});
        final Sdf joined = new Operations.Combined(Operations.Blend.UNION, ROD, claw, 0.01);
        assertEquals(FUR, joined.slot(0.03, 0.1, 0));
        assertEquals(CLAW, joined.slot(0, 0.35, 0));
        final Sdf cut = new Operations.Combined(Operations.Blend.SUBTRACT, BALL, claw, 0);
        assertEquals(FUR, cut.slot(0.1, 0, 0));
        final Sdf painted =
                new Operations.Painted(ROD, p -> p[1] < 0.1 ? 2 : 0, List.of(FUR, "pad"));
        assertEquals("pad", painted.slot(0, 0.05, 0.03));
        assertEquals(FUR, painted.slot(0, 0.2, 0.03));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Operations.Painted(ROD, p -> 5, List.of(FUR)).slot(0, 0, 0));
    }

    /** Shapes refuse settings that make no shape. */
    @Test
    void testRefused() {
        assertThrows(
                IllegalArgumentException.class, () -> new Primitives.Sphere(new double[3], 0, FUR));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new Primitives.RoundedBox(
                                new double[3], new double[] {0.1, 0.1, 0.1}, 0.06, FUR));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Primitives.Capsule(new double[3], new double[3], 0, 0, FUR));
        assertThrows(
                IllegalArgumentException.class,
                () -> Operations.Warped.bend(ROD, 1, 1, new double[3], 10));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Operations.Scaled(ROD, new double[] {1, 0, 1}, new double[3]));
        assertThrows(
                IllegalArgumentException.class,
                () -> new Primitives.Sphere(new double[] {Double.NaN, 0, 0}, 1, FUR));
    }

    /**
     * A random point in a box.
     *
     * @param box The box.
     * @param random The random numbers.
     * @return The point.
     */
    private static double[] inside(Aabb box, Random random) {
        final double[] p = new double[3];
        for (int axis = 0; axis < 3; ++axis) {
            p[axis] = box.min(axis) + random.nextDouble() * (box.max(axis) - box.min(axis));
        }
        return p;
    }
}
