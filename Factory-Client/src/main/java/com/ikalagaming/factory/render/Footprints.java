package com.ikalagaming.factory.render;

import com.ikalagaming.factory.client.EntityList;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.SurfaceStamp;

import lombok.NonNull;

/**
 * Presses footprints into lying snow where players walk: a foot planted every stride, alternating
 * sides of the way they go. Footprints are the client's own, never sent or saved (see the Snow
 * design doc); the renderer fills them back in as snow falls. Main thread only.
 */
public final class Footprints {

    /** How far a walker goes between one foot and the next, in meters. */
    static final double STRIDE = 0.75;

    /** How far each foot is from the middle of the way, in meters. */
    static final double FOOT_SPACING = 0.12;

    /** A foot's half length, in meters. */
    static final float FOOT_LENGTH = 0.14f;

    /** A foot's half width, in meters. */
    static final float FOOT_WIDTH = 0.06f;

    /**
     * The least a foot presses, in meters. Snow has no collision, so a walker's feet sink to the
     * ground under it: a foot presses the snow's whole depth, and at least this much.
     */
    static final float FOOT_DEPTH = 0.12f;

    /** The width of the snow pushed up around a print, in meters. */
    static final float RIM_WIDTH = 0.04f;

    /** How high that snow stands, in meters. */
    static final float RIM_HEIGHT = 0.015f;

    /** A walk longer than this between frames is a jump in place, not steps, in meters. */
    static final double TELEPORT = 8;

    /**
     * Where snow lies.
     *
     * @see com.ikalagaming.factory.client.ClientWorld#snow
     */
    @FunctionalInterface
    public interface SnowAt {
        /**
         * How much snow lies in a position.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The level, 0 for none.
         */
        int level(long x, long y, long z);
    }

    /** One walker's last planted foot. */
    private static final class Walker implements EntityList.Entry {
        /** The walker. */
        final long id;

        /** Where the last foot went down, along x. */
        double x;

        /** And along z. */
        double z;

        /** Whether the next foot is the left one. */
        boolean left;

        /** Whether it was followed since the ones gone were last forgotten. */
        boolean present;

        /**
         * A walker standing somewhere.
         *
         * @param id The walker.
         * @param x Where, along x.
         * @param z And along z.
         */
        Walker(long id, double x, double z) {
            this.id = id;
            this.x = x;
            this.z = z;
        }

        @Override
        public long id() {
            return id;
        }
    }

    /** The plugin's graphics. */
    private final GraphicsContext graphics;

    /** Where snow lies. */
    private final SnowAt snow;

    /** Each walker, by entity. */
    private final EntityList<Walker> walkers = new EntityList<>();

    /** How many feet have been pressed into snow. */
    private long pressed;

    /**
     * Footprints.
     *
     * @param graphics The plugin's graphics.
     * @param snow Where snow lies.
     */
    public Footprints(@NonNull GraphicsContext graphics, @NonNull SnowAt snow) {
        this.graphics = graphics;
        this.snow = snow;
    }

    /**
     * Follow a walker, planting a foot when it has gone a stride.
     *
     * @param entity The walker.
     * @param x Its feet's x.
     * @param y Its feet's y, the top of what it stands on.
     * @param z Its feet's z.
     * @param onGround Whether it stands on the ground.
     */
    public void walk(long entity, double x, double y, double z, boolean onGround) {
        Walker walker = walkers.find(entity);
        if (walker == null) {
            walker = new Walker(entity, x, z);
            walkers.put(walker);
        }
        walker.present = true;
        final double dx = x - walker.x;
        final double dz = z - walker.z;
        final double distance = Math.hypot(dx, dz);
        if (distance > TELEPORT || !onGround) {
            walker.x = x;
            walker.z = z;
            return;
        }
        if (distance < STRIDE) {
            return;
        }
        walker.x = x;
        walker.z = z;
        walker.left = !walker.left;
        final long cellY = (long) Math.floor(y + 1e-3);
        final int level = snow.level((long) Math.floor(x), cellY, (long) Math.floor(z));
        if (level <= 0 || graphics.isClosed()) {
            return;
        }
        final float depth = Math.max(FOOT_DEPTH, level / (float) Chunk.SNOW_STEPS);
        final double heading = Math.atan2(dz, dx);
        // To the left of the way is a quarter turn counter-clockwise seen from above, toward -z
        final double side = walker.left ? FOOT_SPACING : -FOOT_SPACING;
        final double footX = x + side * Math.sin(heading);
        final double footZ = z - side * Math.cos(heading);
        graphics.surfaces()
                .stamp(
                        SurfaceStamp.ellipse(
                                        footX,
                                        y,
                                        footZ,
                                        FOOT_LENGTH,
                                        FOOT_WIDTH,
                                        (float) heading,
                                        depth)
                                .withRim(RIM_WIDTH, RIM_HEIGHT));
        ++pressed;
    }

    /**
     * How many feet have been pressed into snow, for checks.
     *
     * @return The count.
     */
    public long pressed() {
        return pressed;
    }

    /** Forget the walkers not followed since this was last done. */
    public void forgetGone() {
        for (int i = walkers.size() - 1; i >= 0; --i) {
            if (walkers.get(i).present) {
                walkers.get(i).present = false;
            } else {
                walkers.remove(i);
            }
        }
    }

    /** Forget every walker. */
    public void clear() {
        walkers.clear();
    }
}
