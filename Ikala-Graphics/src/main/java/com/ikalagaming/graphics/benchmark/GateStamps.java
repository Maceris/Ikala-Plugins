package com.ikalagaming.graphics.benchmark;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.SurfaceStamp;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * The gate's prints in its soft surfaces. The {@code .stampTest=x,y,z} option, several points
 * separated by semicolons, presses every shape stamps take around each point: a walker's feet in
 * turn around a circle of {@link #WALK_RADIUS} meters, a sled's track swept around a wider circle,
 * and a crate pressed in the middle. A point's height is where its prints meet the surface. The
 * {@code .walkFeet=true} option presses feet under a walking camera ({@code .walk}) on the surface
 * top below it. {@code .refill=meters per second} sets how fast the surface fills back in, and
 * {@code .roofTest=x,y,z} lays a roof to press, see {@link #addRoof}. Render thread.
 */
@Slf4j
final class GateStamps {

    /** The walker's circle's radius, its speed and its stride, in meters and seconds. */
    private static final double WALK_RADIUS = 4;

    private static final double WALK_SPEED = 1.4;

    private static final double STRIDE = 0.7;

    /** How far each foot is from the walker's middle line, in meters. */
    private static final double FOOT_SPACING = 0.12;

    /** A foot's half length and half width, how deep it presses, and its rim. */
    private static final float FOOT_LENGTH = 0.14f;

    private static final float FOOT_WIDTH = 0.06f;

    private static final float FOOT_DEPTH = 0.12f;

    private static final float FOOT_RIM_WIDTH = 0.04f;

    private static final float FOOT_RIM_HEIGHT = 0.015f;

    /** The sled's circle's radius, its speed, and its runner's radius and depth. */
    private static final double SLED_RADIUS = 7;

    private static final double SLED_SPEED = 3;

    private static final float SLED_WIDTH = 0.25f;

    private static final float SLED_DEPTH = 0.08f;

    /** The crate's half size and how deep it presses. */
    private static final float CRATE_HALF = 0.4f;

    private static final float CRATE_DEPTH = 0.2f;

    /** How fast the surface fills back in, by default, in meters a second. */
    private static final String DEFAULT_REFILL = "0.002";

    /** The option with the points prints are pressed around. */
    static final String STAMP_TEST = "stampTest";

    /** The option that presses feet under a walking camera. */
    static final String WALK_FEET = "walkFeet";

    /** The option that lays a roof. */
    static final String ROOF_TEST = "roofTest";

    /** Values in each point of the {@code .stampTest} option: x, y and z. */
    private static final int POINT_VALUES = 3;

    /** How many blocks the roof reaches from its middle each way along x and z. */
    static final int ROOF_HALF = 6;

    /** The context the stamps go through. */
    private final GraphicsContext graphics;

    /** The run's options. */
    private final GateOptions options;

    /** The world's surfaces, for their material's refill rate. */
    private final Supplier<GateSurfaces> surfaces;

    /** When stamping started, from {@link System#nanoTime()}, or 0 before. */
    private long start;

    /** The points prints are pressed around, x, y and z each, read once; empty without any. */
    private double[] points;

    /** Where each point's sled was last frame, x and z each; NaN before. */
    private double[] sleds;

    /** Whether the walking camera presses feet, read once, or null before. */
    private Boolean walkFeet;

    /** Where the walking camera was last frame, or NaN before it walked. */
    private double walkX = Double.NaN;

    private double walkZ;

    /** How far the camera has walked, in meters, and which way it last went, in radians. */
    private double walked;

    private double walkHeading;

    /** Which step the planted foot is, -1 before any. */
    private long footStep = -1;

    /** Where the planted foot is and which way it faces. */
    private double footX;

    private double footY;

    private double footZ;

    private float footHeading;

    /**
     * Make the stamps.
     *
     * @param graphics The context the stamps go through.
     * @param options The run's options.
     * @param surfaces The world's surfaces, or null before there are any.
     */
    GateStamps(
            @NonNull GraphicsContext graphics,
            @NonNull GateOptions options,
            @NonNull Supplier<GateSurfaces> surfaces) {
        this.graphics = graphics;
        this.options = options;
        this.surfaces = surfaces;
    }

    /**
     * Lay the {@code .roofTest=x,y,z} option's roof, if it is set: a plank floor {@link #ROOF_HALF}
     * blocks each way from x and z at block y, on plank pillars at its corners down to the ground.
     * Its snow belongs to a section above the ground's under it wherever y is in a higher section,
     * so prints show which surface they pressed. Before any blocks are read.
     *
     * @param options The run's options.
     * @param world The world.
     */
    static void addRoof(@NonNull GateOptions options, @NonNull SyntheticTerrain world) {
        final var at = options.point(ROOF_TEST);
        if (at == null) {
            return;
        }
        world.addRoof(
                (int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z), ROOF_HALF);
    }

    /**
     * Read the {@code .stampTest} option's points.
     *
     * @param value The option, or null.
     * @return The points, x, y and z each, empty if there are none or they don't read.
     */
    static double[] parsePoints(String value) {
        if (value == null || value.isBlank()) {
            return new double[0];
        }
        final String[] each = value.split(";");
        final double[] read = new double[each.length * POINT_VALUES];
        try {
            for (int i = 0; i < each.length; ++i) {
                final String[] parts = each[i].split(",");
                if (parts.length != POINT_VALUES) {
                    throw new NumberFormatException(each[i]);
                }
                for (int j = 0; j < POINT_VALUES; ++j) {
                    read[POINT_VALUES * i + j] = Double.parseDouble(parts[j].trim());
                }
            }
        } catch (NumberFormatException e) {
            log.warn("The benchmark's {} must be x,y,z;x,y,z;..., not {}", STAMP_TEST, value);
            return new double[0];
        }
        return read;
    }

    /** Press this frame's prints around the test points, if the option asks for them. */
    void step() {
        if (points == null) {
            points = parsePoints(options.get(STAMP_TEST));
            sleds = new double[points.length / POINT_VALUES * 2];
            Arrays.fill(sleds, Double.NaN);
        }
        if (points.length == 0) {
            return;
        }
        final long now = System.nanoTime();
        if (start == 0) {
            start = now;
            setRefill();
        }
        final double seconds = (now - start) / 1e9;
        for (int i = 0; i < points.length / POINT_VALUES; ++i) {
            press(
                    i,
                    points[POINT_VALUES * i],
                    points[POINT_VALUES * i + 1],
                    points[POINT_VALUES * i + 2],
                    seconds);
        }
    }

    /** Set the surface's refill rate from the option, once its surfaces exist. */
    private void setRefill() {
        final GateSurfaces world = surfaces.get();
        if (world != null) {
            graphics.surfaces()
                    .setRefillRate(
                            world.material(),
                            Float.parseFloat(options.get("refill", DEFAULT_REFILL).trim()));
        }
    }

    /**
     * Press one test point's prints this frame.
     *
     * @param index Which point.
     * @param atX The point's x.
     * @param atY The point's height, where the prints meet the surface.
     * @param atZ The point's z.
     * @param seconds How long stamping has gone on.
     */
    private void press(int index, double atX, double atY, double atZ, double seconds) {
        // The foot planted now: steps alternate sides along the circle
        final long step = (long) Math.floor(seconds * WALK_SPEED / STRIDE);
        final double angle = step * STRIDE / WALK_RADIUS;
        final double side = (step & 1) == 0 ? FOOT_SPACING : -FOOT_SPACING;
        final double radius = WALK_RADIUS + side;
        // Walking round counter-clockwise seen from above: along the tangent
        foot(
                atX + radius * Math.cos(angle),
                atY,
                atZ + radius * Math.sin(angle),
                (float) (angle + Math.PI / 2));
        // The sled sweeps from where it was to where it is
        final double sledAngle = seconds * SLED_SPEED / SLED_RADIUS;
        final double x = atX + SLED_RADIUS * Math.cos(sledAngle);
        final double z = atZ + SLED_RADIUS * Math.sin(sledAngle);
        final double lastX = sleds[2 * index];
        final double lastZ = sleds[2 * index + 1];
        graphics.surfaces()
                .stamp(
                        SurfaceStamp.capsule(
                                Double.isNaN(lastX) ? x : lastX,
                                atY,
                                Double.isNaN(lastX) ? z : lastZ,
                                x,
                                z,
                                SLED_WIDTH,
                                SLED_DEPTH));
        sleds[2 * index] = x;
        sleds[2 * index + 1] = z;
        graphics.surfaces()
                .stamp(SurfaceStamp.box(atX, atY, atZ, CRATE_HALF, CRATE_HALF, 0.4f, CRATE_DEPTH));
    }

    /**
     * Press a foot.
     *
     * @param x Its middle's x.
     * @param y Where it meets the surface.
     * @param z Its middle's z.
     * @param heading Which way it points, in radians from +x toward +z.
     */
    private void foot(double x, double y, double z, float heading) {
        graphics.surfaces()
                .stamp(
                        SurfaceStamp.ellipse(x, y, z, FOOT_LENGTH, FOOT_WIDTH, heading, FOOT_DEPTH)
                                .withRim(FOOT_RIM_WIDTH, FOOT_RIM_HEIGHT));
    }

    /**
     * Press the walking camera's feet, if the {@code .walkFeet} option asks for them: a foot
     * planted every stride, alternating sides of the way it walks, on the surface top under it.
     *
     * @param x The camera's x.
     * @param z The camera's z.
     * @param ground The y of the cell over the highest block under the camera, the surface's
     *     bottom.
     */
    void walk(double x, double z, int ground) {
        if (walkFeet == null) {
            walkFeet = options.flag(WALK_FEET);
        }
        final GateSurfaces world = surfaces.get();
        if (!walkFeet || world == null) {
            return;
        }
        if (start == 0) {
            start = System.nanoTime();
            setRefill();
        }
        if (Double.isNaN(walkX)) {
            walkX = x;
            walkZ = z;
        }
        final double dx = x - walkX;
        final double dz = z - walkZ;
        final double moved = Math.hypot(dx, dz);
        if (moved > 0) {
            walkHeading = Math.atan2(dz, dx);
            walked += moved;
            walkX = x;
            walkZ = z;
        }
        final long step = (long) Math.floor(walked / STRIDE);
        if (step != footStep) {
            // Plant the next foot beside the way the camera goes, left then right
            footStep = step;
            final double side = (step & 1) == 0 ? FOOT_SPACING : -FOOT_SPACING;
            footX = x - side * Math.sin(walkHeading);
            footZ = z + side * Math.cos(walkHeading);
            footY = ground + world.depthMeters();
            footHeading = (float) walkHeading;
        }
        foot(footX, footY, footZ, footHeading);
    }
}
