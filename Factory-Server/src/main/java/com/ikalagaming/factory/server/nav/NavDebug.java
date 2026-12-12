package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.networking.request.clientbound.DebugLines;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;

/** Lines that show what navigation knows, for {@code /nav}. */
public final class NavDebug {

    /** The channel paths are drawn on. */
    public static final String PATH_CHANNEL = "nav.path";

    /** The channel places are drawn on. */
    public static final String PLACES_CHANNEL = "nav.places";

    /** How far above the floor lines are drawn, in meters, so the floor doesn't hide them. */
    private static final double LIFT = 0.08;

    /** Half the width of the cross drawn at a place, in meters. */
    private static final double CROSS = 0.2;

    /** How tall the tick drawn at a place is, per size class it fits, in meters. */
    private static final double TICK_PER_CLASS = 0.15;

    /** Walks: green. */
    static final int WALK_COLOR = 0x40E040FF;

    /** Jumps up: yellow. */
    static final int JUMP_COLOR = 0xFFE020FF;

    /** Gaps: magenta. */
    static final int GAP_COLOR = 0xFF40FFFF;

    /** Drops: blue. */
    static final int DROP_COLOR = 0x4080FFFF;

    /** Climbs up, down and on: orange. */
    static final int CLIMB_COLOR = 0xFF9020FF;

    /** Take-offs, flights and landings: sky blue. */
    static final int FLY_COLOR = 0x40B0FFFF;

    /** Swimming in, across and out: deep blue. */
    static final int SWIM_COLOR = 0x2040FFFF;

    /** Leaps: lime. */
    static final int LEAP_COLOR = 0xB0FF20FF;

    /** Glides: white. */
    static final int GLIDE_COLOR = 0xF0F0F0FF;

    /** Blinks: purple. */
    static final int BLINK_COLOR = 0x9040FFFF;

    /** From the end of a path that stops short to the goal: red. */
    static final int SHORT_COLOR = 0xFF3030FF;

    /** Places the size class fits: cyan. */
    static final int FITS_COLOR = 0x40E0E0FF;

    /** Places too small for the size class: grey. */
    static final int TOO_SMALL_COLOR = 0x808080FF;

    /** Not made. */
    private NavDebug() {}

    /**
     * A move's color.
     *
     * @param kind The kind of move.
     * @return The color, as 0xRRGGBBAA.
     */
    static int color(@NonNull Move.Kind kind) {
        return switch (kind) {
            case JUMP_UP -> JUMP_COLOR;
            case GAP -> GAP_COLOR;
            case DROP -> DROP_COLOR;
            case CLIMB_UP, CLIMB_DOWN, CLIMB_ON, WALL_UP, WALL_DOWN -> CLIMB_COLOR;
            case TAKE_OFF, FLY, LAND -> FLY_COLOR;
            case SWIM_IN, SWIM, SWIM_OUT -> SWIM_COLOR;
            case LEAP -> LEAP_COLOR;
            case GLIDE -> GLIDE_COLOR;
            case BLINK -> BLINK_COLOR;
            default -> WALK_COLOR;
        };
    }

    /**
     * A path's moves, from the middle of each place to the next, colored by kind, and a line on to
     * the goal if it stops short of it with no way on.
     *
     * @param path The path.
     * @param goalX The goal cell's x.
     * @param goalY The goal cell's y.
     * @param goalZ The goal cell's z.
     * @return The lines, on {@link #PATH_CHANNEL}.
     */
    public static DebugLines path(@NonNull NavPath path, int goalX, int goalY, int goalZ) {
        final DebugLines lines = new DebugLines(PATH_CHANNEL);
        for (int i = 1; i < path.moves().size(); ++i) {
            final Move from = path.moves().get(i - 1);
            final Move move = path.moves().get(i);
            lines.add(
                    from.x() + 0.5,
                    height(from.feet()),
                    from.z() + 0.5,
                    move.x() + 0.5,
                    height(move.feet()),
                    move.z() + 0.5,
                    color(move.kind()));
        }
        if (!path.reached() && !path.onTheWay() && !path.moves().isEmpty()) {
            final Move last = path.moves().getLast();
            lines.add(
                    last.x() + 0.5,
                    height(last.feet()),
                    last.z() + 0.5,
                    goalX + 0.5,
                    goalY + LIFT,
                    goalZ + 0.5,
                    SHORT_COLOR);
        }
        return lines;
    }

    /**
     * A cross at every place within a box around a cell, cyan where a size class fits and grey
     * where it doesn't, with a tick as tall as the largest class that fits.
     *
     * @param view The world.
     * @param size The size class.
     * @param x The middle cell's x.
     * @param y The middle cell's y.
     * @param z The middle cell's z.
     * @param radius How many cells out from the middle along each axis.
     * @return The lines, on {@link #PLACES_CHANNEL}.
     */
    public static DebugLines places(
            @NonNull NavView view, @NonNull SizeClass size, int x, int y, int z, int radius) {
        final DebugLines lines = new DebugLines(PLACES_CHANNEL);
        for (int py = y - radius; py <= y + radius; ++py) {
            for (int pz = z - radius; pz <= z + radius; ++pz) {
                for (int px = x - radius; px <= x + radius; ++px) {
                    final int feet = view.feet(px, py, pz);
                    if (feet == NavView.NO_PLACE) {
                        continue;
                    }
                    final int color = view.fits(size, px, py, pz) ? FITS_COLOR : TOO_SMALL_COLOR;
                    final double mx = px + 0.5;
                    final double my = height(feet);
                    final double mz = pz + 0.5;
                    lines.add(mx - CROSS, my, mz, mx + CROSS, my, mz, color);
                    lines.add(mx, my, mz - CROSS, mx, my, mz + CROSS, color);
                    final int fits = largest(view, px, py, pz);
                    if (fits > 0) {
                        lines.add(mx, my, mz, mx, my + fits * TICK_PER_CLASS, mz, color);
                    }
                }
            }
        }
        return lines;
    }

    /**
     * How many size classes fit at a place.
     *
     * @param view The world.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The count, 0 if none does.
     */
    private static int largest(NavView view, int x, int y, int z) {
        int count = 0;
        for (SizeClass size : SizeClass.values()) {
            if (view.fits(size, x, y, z)) {
                ++count;
            }
        }
        return count;
    }

    /**
     * The height lines are drawn at over a floor.
     *
     * @param feet The floor, in grid steps.
     * @return The height, in meters.
     */
    private static double height(int feet) {
        return (double) feet / BlockShape.CELL + LIFT;
    }
}
