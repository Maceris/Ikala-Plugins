package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * How a building is made: the ranges its size is rolled from, what it is built of, and how its
 * rooms are split and furnished. Everything here is data; {@link Buildings} puts it together. See
 * the Settlements design doc.
 *
 * @param width The range of its width west to east, outer walls included, in blocks.
 * @param depth The range of its depth north to south, outer walls included, in blocks.
 * @param storeys The range of how many storeys it has.
 * @param storeyHeight Each storey's height, its floor above included, in blocks.
 * @param materials What it is built of.
 * @param minRoom The least a room may be across, its wall on one side included, in blocks.
 * @param maxRoom The most a room may be across before it must split, in blocks.
 * @param splitChance The chance a room that may split does.
 * @param first The kind of the room the door opens into.
 * @param kinds The kinds the other rooms are chosen from.
 * @param weights How likely each of {@code kinds} is.
 * @param windowSpacing How far apart windows are along an outer wall, in blocks; 0 for none.
 * @param households How many households live in the whole building; 0 when nobody lives there, as
 *     in a barn or an inn.
 * @param householdsPerStorey How many more households live on each storey, as lodgers above a shop
 *     or a family to each floor of a town house.
 */
public record BuildingPlan(
        int @NonNull [] width,
        int @NonNull [] depth,
        int @NonNull [] storeys,
        int storeyHeight,
        @NonNull MaterialSet materials,
        int minRoom,
        int maxRoom,
        double splitChance,
        @NonNull RoomKind first,
        @NonNull List<RoomKind> kinds,
        double @NonNull [] weights,
        int windowSpacing,
        int households,
        int householdsPerStorey) {

    /** The smallest a building may be across, so it has a room inside its walls. */
    public static final int MIN_ACROSS = 4;

    /** The largest a building may be across, in blocks. */
    public static final int MAX_ACROSS = 64;

    /** The most storeys a building may have. */
    public static final int MAX_STOREYS = 8;

    /** The lowest a storey may be: a floor and two blocks of room above it. */
    public static final int MIN_STOREY_HEIGHT = 3;

    /** The least a room may be across: its wall and a block of floor. */
    public static final int MIN_ROOM = 2;

    /**
     * Check the ranges.
     *
     * @param width Its width range.
     * @param depth Its depth range.
     * @param storeys Its storeys range.
     * @param storeyHeight Each storey's height.
     * @param materials What it is built of.
     * @param minRoom The least room.
     * @param maxRoom The most room.
     * @param splitChance The chance to split.
     * @param first The door's room.
     * @param kinds The other rooms' kinds.
     * @param weights Their weights.
     * @param windowSpacing Window spacing.
     * @param households Households in the whole building.
     * @param householdsPerStorey Households on each storey.
     */
    public BuildingPlan {
        kinds = List.copyOf(kinds);
        checkRange(width, MIN_ACROSS, MAX_ACROSS, "width");
        checkRange(depth, MIN_ACROSS, MAX_ACROSS, "depth");
        checkRange(storeys, 1, MAX_STOREYS, "storeys");
        if (storeyHeight < MIN_STOREY_HEIGHT) {
            throw new IllegalArgumentException(
                    "storey_height must be at least " + MIN_STOREY_HEIGHT);
        }
        if (minRoom < MIN_ROOM || maxRoom < minRoom) {
            throw new IllegalArgumentException(
                    "rooms need min_size at least " + MIN_ROOM + " and max_size at least min_size");
        }
        if (!(splitChance >= 0 && splitChance <= 1)) {
            throw new IllegalArgumentException("split_chance must be from 0 to 1");
        }
        if (kinds.size() != weights.length) {
            throw new IllegalArgumentException("Each room kind needs a weight");
        }
        if (windowSpacing < 0) {
            throw new IllegalArgumentException("window_spacing can't be below 0");
        }
        if (households < 0 || householdsPerStorey < 0) {
            throw new IllegalArgumentException("households can't be below 0");
        }
        if (storeys[1] > 1 && materials.get(MaterialSet.LADDER) == null) {
            throw new IllegalArgumentException("A building of more than one storey needs a ladder");
        }
    }

    /**
     * How many households live in a building of this plan.
     *
     * @param storeys How many storeys it was rolled.
     * @return The households.
     */
    public int householdsIn(int storeys) {
        return households + householdsPerStorey * storeys;
    }

    /**
     * Check a range of whole numbers.
     *
     * @param range The range, lowest first.
     * @param least The least it may hold.
     * @param most The most it may hold.
     * @param name What it is, for the message.
     */
    private static void checkRange(int[] range, int least, int most, String name) {
        if (range.length != 2 || range[0] > range[1] || range[0] < least || range[1] > most) {
            throw new IllegalArgumentException(
                    name + " must be a range from " + least + " to " + most + ", lowest first");
        }
    }

    /**
     * What a building is made of, by the role each block plays.
     *
     * @param id The data ID.
     * @param blocks The blocks by role, from {@link #ROLES}.
     */
    public record MaterialSet(@NonNull String id, @NonNull Map<String, Block> blocks) {

        /** Outer walls. */
        public static final String WALL = "wall";

        /** Outer wall corners, and the beams along each upper floor: a timber frame. */
        public static final String FRAME = "frame";

        /** Floors. */
        public static final String FLOOR = "floor";

        /** The sill under the outer walls. */
        public static final String SILL = "sill";

        /** Inner walls between rooms. */
        public static final String INNER_WALL = "inner_wall";

        /** The triangles of wall under the roof's ends. */
        public static final String GABLE = "gable";

        /** The roof's slopes: stairs, written for the west slope, rising to the east. */
        public static final String ROOF_STAIRS = "roof_stairs";

        /** The roof's ridge, where its slopes meet over an odd width: a slab. */
        public static final String ROOF_SLAB = "roof_slab";

        /** Windows in the outer walls, written for the north and south walls. */
        public static final String WINDOW = "window";

        /**
         * The outer door's lower half, written for a door in the south wall; its {@code half} state
         * is set to {@code upper} above it. None leaves an open doorway.
         */
        public static final String DOOR = "door";

        /** Ladders between storeys, written for a ladder against a wall to its north. */
        public static final String LADDER = "ladder";

        /**
         * Every role. A wall and a floor are needed; the others fall back to another role, except
         * windows, the door and ladders, which are left out when not given.
         */
        public static final List<String> ROLES =
                List.of(
                        WALL,
                        FLOOR,
                        FRAME,
                        SILL,
                        INNER_WALL,
                        GABLE,
                        ROOF_STAIRS,
                        ROOF_SLAB,
                        WINDOW,
                        DOOR,
                        LADDER);

        /** What each role falls back to when a set leaves it out. */
        private static final Map<String, String> FALLBACKS =
                Map.of(
                        FRAME, WALL,
                        SILL, WALL,
                        INNER_WALL, WALL,
                        GABLE, WALL,
                        ROOF_STAIRS, WALL,
                        ROOF_SLAB, ROOF_STAIRS);

        /**
         * Check the set.
         *
         * @param id The data ID.
         * @param blocks The blocks by role.
         */
        public MaterialSet {
            blocks = Map.copyOf(blocks);
            if (!blocks.containsKey(WALL) || !blocks.containsKey(FLOOR)) {
                throw new IllegalArgumentException("A material set needs a wall and a floor");
            }
        }

        /**
         * The block for a role.
         *
         * @param role The role.
         * @return The block, or a fallback, or null for a role with none, such as no windows.
         */
        public Block get(@NonNull String role) {
            String at = role;
            while (at != null) {
                final Block block = blocks.get(at);
                if (block != null) {
                    return block;
                }
                at = FALLBACKS.get(at);
            }
            return null;
        }
    }

    /**
     * Where in a room an item goes.
     *
     * @see Furnishing
     */
    public enum Place {
        /** Its back against a wall, facing into the room. */
        WALL,
        /** Its back against a wall, in a corner. */
        CORNER,
        /** Away from the walls. */
        MIDDLE
    }

    /**
     * One kind of thing in a room.
     *
     * @param template What it is, written with its back to the north: one block, or a few, such as
     *     a bed's two halves. Its anchors, such as {@code sleep}, become the building's.
     * @param place Where it goes.
     * @param minCount The fewest of it.
     * @param maxCount The most of it.
     */
    public record Furnishing(
            @NonNull Template template, @NonNull Place place, int minCount, int maxCount) {

        /**
         * Check the counts.
         *
         * @param template What it is.
         * @param place Where it goes.
         * @param minCount The fewest.
         * @param maxCount The most.
         */
        public Furnishing {
            if (minCount < 0 || maxCount < minCount) {
                throw new IllegalArgumentException("count must be a range from 0, lowest first");
            }
        }
    }

    /**
     * A kind of room: how big it may be and what is in it.
     *
     * @param id The data ID.
     * @param minArea The least floor it needs, in blocks.
     * @param maxArea The most floor it may have.
     * @param items What goes in it, in order: earlier items get the first pick of the room.
     */
    public record RoomKind(
            @NonNull String id, int minArea, int maxArea, @NonNull List<Furnishing> items) {

        /**
         * Check the area.
         *
         * @param id The data ID.
         * @param minArea The least floor.
         * @param maxArea The most floor.
         * @param items What goes in it.
         */
        public RoomKind {
            items = List.copyOf(items);
            if (minArea < 0 || maxArea < minArea) {
                throw new IllegalArgumentException("area must be a range from 0, lowest first");
            }
        }
    }
}
