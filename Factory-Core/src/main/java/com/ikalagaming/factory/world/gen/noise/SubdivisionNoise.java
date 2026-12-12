package com.ikalagaming.factory.world.gen.noise;

import com.ikalagaming.factory.world.gen.BoxSubdivision;
import com.ikalagaming.factory.world.gen.density.Interval;

import lombok.NonNull;

import java.util.List;

/**
 * Rooms of varying sizes from {@link BoxSubdivision}, for endless halls and building interiors.
 *
 * <p>Distances are in whole blocks, counted from the room's outermost blocks, so they are 0 in the
 * block layer at each face. Two neighboring rooms' 0 layers touch, which makes walls and floors 2
 * blocks thick when both are kept solid.
 *
 * <ul>
 *   <li>{@value #WALL}: blocks to the nearest side face, along x or z;
 *   <li>{@value #FLOOR}: blocks above the room's bottom layer;
 *   <li>{@value #CEILING}: blocks below the room's top layer;
 *   <li>{@value #ROOM}: a random value per room, from -1 to 1;
 *   <li>{@value #SIZE}: the room's volume as a share of a root box's, from -1 to 1;
 *   <li>{@value #DOOR}: 1 in a doorway through a wall, -1 elsewhere. See {@link
 *       BoxSubdivision.Doors}.
 * </ul>
 */
public final class SubdivisionNoise implements Noise {

    /** The channel with the distance to the nearest side face. */
    public static final String WALL = "wall";

    /** The channel with the distance above the floor. */
    public static final String FLOOR = "floor";

    /** The channel with the distance below the ceiling. */
    public static final String CEILING = "ceiling";

    /** The channel with a random value per room. */
    public static final String ROOM = "room";

    /** The channel with the room's size. */
    public static final String SIZE = "size";

    /** The channel that is 1 in doorways. */
    public static final String DOOR = "door";

    /** The channels, in index order. */
    private static final List<String> CHANNELS = List.of(WALL, FLOOR, CEILING, ROOM, SIZE, DOOR);

    /** The index of {@link #WALL}. */
    private static final int WALL_INDEX = 0;

    /** The index of {@link #FLOOR}. */
    private static final int FLOOR_INDEX = 1;

    /** The index of {@link #CEILING}. */
    private static final int CEILING_INDEX = 2;

    /** The index of {@link #ROOM}. */
    private static final int ROOM_INDEX = 3;

    /** The index of {@link #DOOR}. */
    private static final int DOOR_INDEX = 5;

    /** The rooms. */
    private final BoxSubdivision rooms;

    /** A root box's volume, in blocks. */
    private final double rootVolume;

    /** The range of the wall channel. */
    private final Interval wallRange;

    /** The range of the floor and ceiling channels. */
    private final Interval heightRange;

    /** How many rooms each thread remembers. */
    private static final int RECENT = 8;

    /** How many numbers a remembered room's corners take. */
    private static final int BOUNDS = 6;

    /**
     * The rooms one thread found last, in primitive arrays so finding a new one allocates nothing.
     * Nearby samples are usually in one of a few rooms, such as the room a block is in and the one
     * below it, so this saves walking down from the root for most of them.
     */
    private static final class Recent {
        /** Each room's corners, as {@link BoxSubdivision#findRoom} writes them. */
        final long[] bounds = new long[RECENT * BOUNDS];

        /** Each room's hash. */
        final long[] hashes = new long[RECENT];

        /** The thread's walk state for finding rooms and doorways. */
        final BoxSubdivision.Walk walk = new BoxSubdivision.Walk();

        /** How many rooms are remembered. */
        int count;

        /** Which entry the next room found replaces. */
        int next;

        /**
         * The entry holding the room a block is in.
         *
         * @param bx The block's x.
         * @param by The block's y.
         * @param bz The block's z.
         * @return The entry, or -1 if no remembered room holds it.
         */
        int find(long bx, long by, long bz) {
            for (int i = 0; i < count; ++i) {
                final int at = i * BOUNDS;
                if (bx >= bounds[at]
                        && by >= bounds[at + 1]
                        && bz >= bounds[at + 2]
                        && bx < bounds[at + 3]
                        && by < bounds[at + 4]
                        && bz < bounds[at + 5]) {
                    return i;
                }
            }
            return -1;
        }
    }

    /** Each thread's remembered rooms. */
    private final ThreadLocal<Recent> recent = ThreadLocal.withInitial(Recent::new);

    /**
     * Set up the noise.
     *
     * @param seed The seed.
     * @param rootSize The root boxes' size along x, y and z, each at least 1.
     * @param minSize The smallest a room may be along x, y and z, each at least 1.
     * @param maxSize Boxes larger than this along an axis they may split across always split.
     * @param splitChance The chance a box that may split does, from 0 to 1.
     * @param axisWeights How likely each axis is to be split along, each at least 0.
     * @param doors The doorways.
     * @param corridors The corridors.
     */
    public SubdivisionNoise(
            long seed,
            long @NonNull [] rootSize,
            long @NonNull [] minSize,
            long @NonNull [] maxSize,
            double splitChance,
            double @NonNull [] axisWeights,
            BoxSubdivision.@NonNull Doors doors,
            BoxSubdivision.@NonNull Corridors corridors) {
        rooms =
                new BoxSubdivision(
                        seed,
                        rootSize,
                        minSize,
                        maxSize,
                        splitChance,
                        axisWeights,
                        doors,
                        corridors);
        rootVolume = (double) rootSize[0] * rootSize[1] * rootSize[2];
        wallRange = new Interval(0, Math.floor((Math.max(rootSize[0], rootSize[2]) - 1) / 2.0));
        heightRange = new Interval(0, rootSize[1] - 1.0);
    }

    @Override
    public double sample(int channel, double x, double y, double z) {
        final long bx = (long) Math.floor(x);
        final long by = (long) Math.floor(y);
        final long bz = (long) Math.floor(z);
        final Recent memory = recent.get();
        int entry = memory.find(bx, by, bz);
        if (entry < 0) {
            entry = memory.next;
            memory.hashes[entry] =
                    rooms.findRoom(x, y, z, memory.bounds, entry * BOUNDS, memory.walk);
            memory.next = (entry + 1) % RECENT;
            memory.count = Math.max(memory.count, entry + 1);
        }
        final long[] b = memory.bounds;
        final int at = entry * BOUNDS;
        final long wall =
                Math.min(
                        Math.min(bx - b[at], b[at + 3] - 1 - bx),
                        Math.min(bz - b[at + 2], b[at + 5] - 1 - bz));
        return switch (channel) {
            case WALL_INDEX -> wall;
            case FLOOR_INDEX -> by - b[at + 1];
            case CEILING_INDEX -> b[at + 4] - 1 - by;
            case ROOM_INDEX -> 2 * BoxSubdivision.unit(memory.hashes[entry]) - 1;
                // Doorways only go through rooms' outermost side blocks
            case DOOR_INDEX -> wall == 0 && rooms.inDoorway(x, y, z, memory.walk) ? 1 : -1;
            default -> {
                final double volume =
                        (double) (b[at + 3] - b[at])
                                * (b[at + 4] - b[at + 1])
                                * (b[at + 5] - b[at + 2]);
                yield 2 * volume / rootVolume - 1;
            }
        };
    }

    @Override
    public Interval range(int channel) {
        return switch (channel) {
            case WALL_INDEX -> wallRange;
            case FLOOR_INDEX, CEILING_INDEX -> heightRange;
            default -> Interval.UNIT;
        };
    }

    @Override
    public boolean is2D() {
        return false;
    }

    @Override
    public List<String> channels() {
        return CHANNELS;
    }
}
