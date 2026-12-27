package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.BuildingPlan.Furnishing;
import com.ikalagaming.factory.world.gen.BuildingPlan.MaterialSet;
import com.ikalagaming.factory.world.gen.BuildingPlan.RoomKind;

import lombok.NonNull;

import java.util.*;

/**
 * Puts buildings together from their {@link BuildingPlan}: a shell of walls, floors and a pitched
 * roof, storeys split into rooms by {@link BoxSubdivision} and joined by doorways and ladders, and
 * rooms furnished from small templates whose anchors become the building's. A pure function of the
 * plan and a seed. See the Settlements design doc.
 *
 * <p>A building stands in a template with a row of yard behind it, at the north, and three in front
 * of its door, at the south, which step up a block a row: ground higher than the floor is cut away
 * in steps, so there is always a way up to the door. Its bottom layer is its sill and ground floor,
 * sunk into the ground. Each storey is a floor and the room above it, and the roof's slopes rise
 * from the top of the walls, west and east, to a ridge running north and south, or it is a flat
 * deck inside a low wall. A raised building's ground floor stands on posts, with the ground under
 * it left as it is and steps up to its door. Rooms own the wall on their west and north sides, so
 * walls between rooms are one block thick.
 */
public final class Buildings {

    /** The anchor at the outer door: where people go in and out. */
    public static final String ANCHOR_DOOR = "door";

    /** The rows of yard behind a building, at the north. */
    private static final int BACK_YARD = 1;

    /** The rows of yard in front of a building, at the south, stepping up a block a row. */
    private static final int FRONT_YARD = 3;

    /** The state key of a door's half. */
    private static final String KEY_HALF = "half";

    /** A door's upper half. */
    private static final String HALF_UPPER = "upper";

    /** The salt of the hash that rolls the size. */
    private static final long SALT_SIZE = 1;

    /** The salt of each storey's room split; the storey is added. */
    private static final long SALT_ROOMS = 16;

    /** The salt that picks where doorways go. */
    private static final long SALT_DOORS = 2;

    /** The salt that picks the ladder. */
    private static final long SALT_LADDER = 3;

    /** The salt of each room's furnishing. */
    private static final long SALT_FURNISH = 4;

    /** How far apart the posts under a raised building are, in blocks. */
    private static final int POST_SPACING = 4;

    /** How many layers a flat roof has: its deck and the low wall around it. */
    private static final int FLAT_LAYERS = 2;

    /** The four sides, as offsets in x and z, in the order of {@link OrientKind#SIDES}. */
    private static final int[][] SIDES = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};

    /** No building from this class. */
    private Buildings() {}

    /**
     * A building's rolled size.
     *
     * @param width Its width west to east, outer walls included.
     * @param depth Its depth north to south, outer walls included.
     * @param storeys How many storeys.
     */
    public record Size(int width, int depth, int storeys) {}

    /**
     * Roll a building's size.
     *
     * @param plan The plan.
     * @param seed The building's seed.
     * @return Its size.
     */
    public static Size size(@NonNull BuildingPlan plan, long seed) {
        final Random random = new Random(WorldgenHash.combine(seed, SALT_SIZE));
        return new Size(
                roll(random, plan.width()),
                roll(random, plan.depth()),
                roll(random, plan.storeys()));
    }

    /**
     * A number in a range, both ends included.
     *
     * @param random The numbers.
     * @param range The range.
     * @return The number.
     */
    private static int roll(Random random, int[] range) {
        return range[0] + random.nextInt(range[1] - range[0] + 1);
    }

    /**
     * How many blocks a roof's slope rises over one of its columns: a steep one rises two and one
     * in turn, up to its ridge.
     *
     * @param roof The roof's shape.
     * @param width The width it is over.
     * @param column How many columns in from the wall.
     * @return The rise.
     */
    private static int rise(BuildingPlan.Roof roof, int width, int column) {
        final boolean ridge = column == width - 1 - column;
        return roof == BuildingPlan.Roof.STEEP && column % 2 == 0 && !ridge ? 2 : 1;
    }

    /**
     * How many layers a roof over a width takes.
     *
     * @param roof The roof's shape.
     * @param width The width.
     * @return Its layers.
     */
    private static int roofLayers(BuildingPlan.Roof roof, int width) {
        if (roof == BuildingPlan.Roof.FLAT) {
            return FLAT_LAYERS;
        }
        int layers = 0;
        for (int column = 0; column < (width + 1) / 2; ++column) {
            layers += rise(roof, width, column);
        }
        return layers;
    }

    /**
     * How wide the template of a building of a size is.
     *
     * @param size The size.
     * @return Its x size.
     */
    public static int sizeX(@NonNull Size size) {
        return size.width();
    }

    /**
     * How tall the template of a building is.
     *
     * @param plan The plan.
     * @param size The size.
     * @return Its y size.
     */
    public static int sizeY(@NonNull BuildingPlan plan, @NonNull Size size) {
        return plan.raise()
                + size.storeys() * plan.storeyHeight()
                + roofLayers(plan.roof(), size.width());
    }

    /**
     * How deep the template of a building is, with its yard.
     *
     * @param size The size.
     * @return Its z size.
     */
    public static int sizeZ(@NonNull Size size) {
        return size.depth() + BACK_YARD + FRONT_YARD;
    }

    /**
     * The largest template a plan can make.
     *
     * @param plan The plan.
     * @return The largest size on each axis.
     */
    public static Size largest(@NonNull BuildingPlan plan) {
        return new Size(plan.width()[1], plan.depth()[1], plan.storeys()[1]);
    }

    /**
     * Put a building together.
     *
     * @param id The template's ID.
     * @param plan The plan.
     * @param seed The building's seed.
     * @return The building, as a template sunk one layer into the ground.
     */
    public static Template make(@NonNull String id, @NonNull BuildingPlan plan, long seed) {
        return new Builder(plan, seed).build(id);
    }

    /**
     * A block with one state changed, if it has that state.
     *
     * @param block The block.
     * @param key The state.
     * @param value Its new value.
     * @return The block, changed or not.
     */
    static Block withState(@NonNull Block block, @NonNull String key, @NonNull String value) {
        final Map<String, String> values = StateList.valuesIn(block.getData());
        if (!values.containsKey(key) || value.equals(values.get(key))) {
            return block;
        }
        final Map<String, String> out = new LinkedHashMap<>(values);
        out.put(key, value);
        return new Block(block.getName(), StateList.node(out));
    }

    /**
     * One room of a storey, in the building's own blocks: it owns its west and north walls, so its
     * inside runs from one past its minimum to one before its maximum.
     *
     * @param minX The west wall's x.
     * @param minZ The north wall's z.
     * @param maxX One past its east side: the east wall's x.
     * @param maxZ The south wall's z.
     */
    private record Room(int minX, int minZ, int maxX, int maxZ) {

        /**
         * How much floor it has.
         *
         * @return Its inside's area.
         */
        int area() {
            return Math.max(0, maxX - minX - 1) * Math.max(0, maxZ - minZ - 1);
        }
    }

    /** The work of putting one building together. */
    private static final class Builder {
        /** The plan. */
        private final BuildingPlan plan;

        /** The seed. */
        private final long seed;

        /** Width, outer walls included. */
        private final int width;

        /** Depth, outer walls included. */
        private final int depth;

        /** Storeys. */
        private final int storeys;

        /** A storey's height. */
        private final int storey;

        /** The template's height. */
        private final int height;

        /** The template's cells. */
        private final Block[] cells;

        /** The anchors, in the building's blocks. */
        private final List<Template.Anchor> anchors = new ArrayList<>();

        /** The door's x in the south wall. */
        private int doorX;

        /** The ladder's x and z, or -1 for none. */
        private int ladderX = -1;

        /** The ladder's z. */
        private int ladderZ = -1;

        /** The side of the ladder its wall is on, from {@link #SIDES}. */
        private int ladderSide;

        /**
         * Start a building.
         *
         * @param plan The plan.
         * @param seed The seed.
         */
        Builder(BuildingPlan plan, long seed) {
            this.plan = plan;
            this.seed = seed;
            final Size size = size(plan, seed);
            width = size.width();
            depth = size.depth();
            storeys = size.storeys();
            storey = plan.storeyHeight();
            height = sizeY(plan, size);
            final int sizeZ = sizeZ(size);
            cells = new Block[width * height * sizeZ];
            // Open air everywhere above the ground floor, but the front yard's rows keep the ground
            // up to a block higher each, a row farther from the door
            for (int y = 1; y < height; ++y) {
                for (int z = 0; z < sizeZ; ++z) {
                    final int row = z - BACK_YARD - depth + 1;
                    // Under a raised floor the ground stays as it is
                    final boolean under = y < plan.raise() && row <= 0 && z >= BACK_YARD;
                    if (under || row > 0 && y < row) {
                        continue;
                    }
                    for (int x = 0; x < width; ++x) {
                        cells[(y * sizeZ + z) * width + x] = World.AIR;
                    }
                }
            }
        }

        /**
         * Set a block, in the building's own blocks.
         *
         * @param x The x.
         * @param y The y, 0 at the ground floor.
         * @param z The z, 0 at the north wall.
         * @param block The block.
         */
        private void set(int x, int y, int z, Block block) {
            cells[
                            ((y + plan.raise()) * (depth + BACK_YARD + FRONT_YARD) + z + BACK_YARD)
                                            * width
                                    + x] =
                    block;
        }

        /**
         * Whether a position is on the outer walls.
         *
         * @param x The x.
         * @param z The z.
         * @return True on the outer walls.
         */
        private boolean outer(int x, int z) {
            return x == 0 || z == 0 || x == width - 1 || z == depth - 1;
        }

        /**
         * Put it together.
         *
         * @param id The template's ID.
         * @return The template.
         */
        Template build(String id) {
            shell();
            if (plan.roof() == BuildingPlan.Roof.FLAT) {
                flatRoof();
            } else {
                roof();
            }
            final Storey[] each = new Storey[storeys];
            for (int s = 0; s < storeys; ++s) {
                each[s] = new Storey(s);
            }
            placeDoor(each[0]);
            raise();
            placeLadder(each);
            for (Storey level : each) {
                level.join();
            }
            windows(each);
            for (Storey level : each) {
                level.furnish();
            }
            final List<Template.Anchor> out = new ArrayList<>();
            for (Template.Anchor anchor : anchors) {
                out.add(
                        new Template.Anchor(
                                anchor.name(),
                                anchor.x(),
                                anchor.y() + plan.raise(),
                                anchor.z() + BACK_YARD));
            }
            return new Template(id, width, height, depth + BACK_YARD + FRONT_YARD, 1, cells, out);
        }

        /** The floors and outer walls. */
        private void shell() {
            final MaterialSet m = plan.materials();
            final Block wall = m.get(MaterialSet.WALL);
            final Block floor = m.get(MaterialSet.FLOOR);
            final Block frame = m.get(MaterialSet.FRAME);
            final Block sill = m.get(MaterialSet.SILL);
            final Block post = withState(frame, OrientKind.KEY_AXIS, "y");
            final Block beamX = withState(frame, OrientKind.KEY_AXIS, "x");
            final Block beamZ = withState(frame, OrientKind.KEY_AXIS, "z");
            for (int s = 0; s < storeys; ++s) {
                final int base = s * storey;
                for (int z = 0; z < depth; ++z) {
                    for (int x = 0; x < width; ++x) {
                        final boolean corner =
                                (x == 0 || x == width - 1) && (z == 0 || z == depth - 1);
                        final boolean along = z == 0 || z == depth - 1;
                        if (!outer(x, z)) {
                            set(x, base, z, floor);
                            continue;
                        }
                        if (base == 0 && plan.raise() == 0) {
                            set(x, base, z, sill);
                        } else {
                            set(x, base, z, corner ? post : along ? beamX : beamZ);
                        }
                        for (int y = base + 1; y < base + storey; ++y) {
                            set(x, y, z, corner ? post : wall);
                        }
                    }
                }
            }
        }

        /** What a raised building stands on, and the steps up to its door. */
        private void raise() {
            final int raise = plan.raise();
            if (raise == 0) {
                return;
            }
            final MaterialSet m = plan.materials();
            final Block post = withState(m.get(MaterialSet.FRAME), OrientKind.KEY_AXIS, "y");
            for (int z = 0; z < depth; ++z) {
                for (int x = 0; x < width; ++x) {
                    if ((x % POST_SPACING == 0 || x == width - 1)
                            && (z % POST_SPACING == 0 || z == depth - 1)) {
                        for (int y = -raise; y < 0; ++y) {
                            set(x, y, z, post);
                        }
                    }
                }
            }
            // A step down for each block of height, a row farther from the door each
            final Block sill = m.get(MaterialSet.SILL);
            final Block steps = m.get(MaterialSet.STEPS);
            for (int row = 1; row <= raise; ++row) {
                for (int x = Math.max(0, doorX - 1); x <= Math.min(width - 1, doorX + 1); ++x) {
                    for (int y = -raise; y < 1 - row; ++y) {
                        set(x, y, depth - 1 + row, sill);
                    }
                    set(x, 1 - row, depth - 1 + row, steps);
                }
            }
        }

        /** A flat roof: a deck over the walls with a low wall around it. */
        private void flatRoof() {
            final MaterialSet m = plan.materials();
            final Block deck = m.get(MaterialSet.ROOF);
            final Block wall = m.get(MaterialSet.WALL);
            final Block parapet = m.get(MaterialSet.PARAPET);
            final int top = storeys * storey;
            for (int z = 0; z < depth; ++z) {
                for (int x = 0; x < width; ++x) {
                    set(x, top, z, outer(x, z) ? wall : deck);
                    if (outer(x, z)) {
                        set(x, top + 1, z, parapet);
                    }
                }
            }
        }

        /** The roof: stairs up from the east and west walls to a ridge, gables at the ends. */
        private void roof() {
            final MaterialSet m = plan.materials();
            final Block west = m.get(MaterialSet.ROOF_STAIRS);
            final Block east = Template.turnBlock(west, 2);
            final Block slab = m.get(MaterialSet.ROOF_SLAB);
            final Block gable = m.get(MaterialSet.GABLE);
            final Block whole = m.get(MaterialSet.ROOF);
            final int eaves = plan.roof() == BuildingPlan.Roof.STEEP ? 1 : 0;
            int y = storeys * storey;
            for (int low = 0; low < (width + 1) / 2; ++low) {
                final int high = width - 1 - low;
                final int top = y + rise(plan.roof(), width, low) - 1;
                for (int z = -eaves; z < depth + eaves; ++z) {
                    if (low == high) {
                        set(low, top, z, slab);
                        continue;
                    }
                    for (int at = y; at < top; ++at) {
                        set(low, at, z, whole);
                        set(high, at, z, whole);
                    }
                    set(low, top, z, west);
                    set(high, top, z, east);
                    if (z == 0 || z == depth - 1) {
                        for (int at = y; at <= top; ++at) {
                            for (int x = low + 1; x < high; ++x) {
                                set(x, at, z, gable);
                            }
                        }
                    }
                }
                y = top + 1;
            }
        }

        /**
         * The door in the south wall, into a ground floor room that reaches it.
         *
         * @param ground The ground storey.
         */
        private void placeDoor(Storey ground) {
            final int middle = width / 2;
            Room into = null;
            for (Room room : ground.rooms) {
                if (room.maxZ() != depth - 1) {
                    continue;
                }
                if (into == null || (room.minX() < middle && room.maxX() > middle)) {
                    into = room;
                }
            }
            // Rooms tile the inside, so one always reaches the south wall
            Objects.requireNonNull(into);
            doorX =
                    into.minX() < middle && into.maxX() > middle
                            ? middle
                            : (into.minX() + into.maxX()) / 2;
            final Block door = plan.materials().get(MaterialSet.DOOR);
            set(doorX, 1, depth - 1, door == null ? World.AIR : door);
            set(
                    doorX,
                    2,
                    depth - 1,
                    door == null ? World.AIR : withState(door, KEY_HALF, HALF_UPPER));
            ground.keep(doorX, depth - 2);
            ground.root = ground.index(doorX, depth - 2);
            anchors.add(new Template.Anchor(ANCHOR_DOOR, doorX, 1, depth - 1));
        }

        /**
         * A ladder up through every storey, against an outer wall, in a spot that is inside a room
         * on each of them.
         *
         * @param each The storeys.
         */
        private void placeLadder(Storey[] each) {
            if (storeys < 2) {
                return;
            }
            final List<int[]> spots = new ArrayList<>();
            for (int side = 0; side < SIDES.length; ++side) {
                for (int z = 1; z < depth - 1; ++z) {
                    for (int x = 1; x < width - 1; ++x) {
                        final int wallX = x + SIDES[side][0];
                        final int wallZ = z + SIDES[side][1];
                        final int frontX = x - SIDES[side][0];
                        final int frontZ = z - SIDES[side][1];
                        if (!outer(wallX, wallZ)
                                || outer(frontX, frontZ)
                                || (x == doorX && z == depth - 2)) {
                            continue;
                        }
                        boolean open = true;
                        for (Storey level : each) {
                            open &= !level.wall[level.index(x, z)];
                            open &= !level.wall[level.index(frontX, frontZ)];
                            open &= !level.keeps(x, z) && !level.keeps(frontX, frontZ);
                        }
                        if (open) {
                            spots.add(new int[] {x, z, side});
                        }
                    }
                }
            }
            if (spots.isEmpty()) {
                return;
            }
            final int[] spot =
                    spots.get(
                            (int)
                                    Math.floorMod(
                                            WorldgenHash.combine(seed, SALT_LADDER),
                                            (long) spots.size()));
            ladderX = spot[0];
            ladderZ = spot[1];
            ladderSide = spot[2];
            final Block ladder =
                    Template.turnBlock(plan.materials().get(MaterialSet.LADDER), ladderSide);
            for (int y = 1; y <= (storeys - 1) * storey; ++y) {
                set(ladderX, y, ladderZ, ladder);
            }
            for (int s = 0; s < storeys; ++s) {
                final Storey level = each[s];
                level.keep(ladderX, ladderZ);
                level.keep(ladderX - SIDES[ladderSide][0], ladderZ - SIDES[ladderSide][1]);
                if (s > 0) {
                    level.root = level.index(ladderX, ladderZ);
                }
            }
        }

        /**
         * Windows along the outer walls, centered, every so many blocks, where nothing is against
         * the wall inside.
         *
         * @param each The storeys.
         */
        private void windows(Storey[] each) {
            final Block window = plan.materials().get(MaterialSet.WINDOW);
            final int spacing = plan.windowSpacing();
            if (window == null || spacing == 0) {
                return;
            }
            final Block turned = Template.turnBlock(window, 1);
            for (Storey level : each) {
                final int y = level.base + 2;
                for (int side = 0; side < SIDES.length; ++side) {
                    final boolean alongX = side % 2 == 0;
                    final int length = (alongX ? width : depth) - 2;
                    for (int i = 0; i < length; ++i) {
                        if (Math.floorMod(i - (length - 1) / 2, spacing) != 0) {
                            continue;
                        }
                        final int x = alongX ? i + 1 : side == 1 ? width - 1 : 0;
                        final int z = alongX ? (side == 0 ? 0 : depth - 1) : i + 1;
                        final int inX = x - SIDES[side][0];
                        final int inZ = z - SIDES[side][1];
                        if (level.wall[level.index(inX, inZ)]
                                || (level.base == 0 && side == 2 && x == doorX)
                                || (inX == ladderX && inZ == ladderZ)) {
                            continue;
                        }
                        set(x, y, z, alongX ? window : turned);
                    }
                }
            }
        }

        /** One storey: its rooms, walls, doorways and what is free to furnish. */
        private final class Storey {
            /** Which storey, from 0 at the ground. */
            private final int number;

            /** The y of its floor. */
            private final int base;

            /** Its rooms. */
            private final List<Room> rooms = new ArrayList<>();

            /** Each position's room, by index; -1 on the outer walls. */
            private final int[] roomOf;

            /** Where walls are, outer and inner, doorways included. */
            private final boolean[] wall;

            /** Where doorways are. */
            private final boolean[] doorway;

            /** Where furniture stands. */
            private final boolean[] taken;

            /** What must stay clear: in front of doorways, the ladder and the door. */
            private final boolean[] kept;

            /** Whether each room is reached from the door or the ladder. */
            private boolean[] reached;

            /** Where its walks start: inside the door or at the ladder. */
            private int root = -1;

            /** Each piece of furniture's positions, to check people can reach it. */
            private final List<int[]> pieces = new ArrayList<>();

            /**
             * Split a storey into rooms and build its inner walls.
             *
             * @param number Which storey.
             */
            Storey(int number) {
                this.number = number;
                base = number * storey;
                final int size = width * depth;
                roomOf = new int[size];
                wall = new boolean[size];
                doorway = new boolean[size];
                taken = new boolean[size];
                kept = new boolean[size];
                Arrays.fill(roomOf, -1);
                final BoxSubdivision split =
                        new BoxSubdivision(
                                WorldgenHash.combine(seed, SALT_ROOMS + number),
                                new long[] {width - 1L, 1, depth - 1L},
                                new long[] {plan.minRoom(), 1, plan.minRoom()},
                                new long[] {plan.maxRoom(), 1, plan.maxRoom()},
                                plan.splitChance(),
                                new double[] {1, 0, 1},
                                BoxSubdivision.Doors.NONE,
                                BoxSubdivision.Corridors.NONE);
                final Map<Room, Integer> found = new HashMap<>();
                for (int z = 0; z < depth - 1; ++z) {
                    for (int x = 0; x < width - 1; ++x) {
                        final BoxSubdivision.Room box = split.roomAt(x + 0.5, 0.5, z + 0.5);
                        final Room room =
                                new Room(
                                        (int) box.minX(),
                                        (int) box.minZ(),
                                        (int) box.maxX(),
                                        (int) box.maxZ());
                        final Integer at = found.get(room);
                        final int index;
                        if (at == null) {
                            index = rooms.size();
                            rooms.add(room);
                            found.put(room, index);
                        } else {
                            index = at;
                        }
                        if (x == room.minX() || z == room.minZ()) {
                            wall[index(x, z)] = true;
                        } else {
                            roomOf[index(x, z)] = index;
                        }
                    }
                }
                final Block inner = plan.materials().get(MaterialSet.INNER_WALL);
                for (int z = 0; z < depth; ++z) {
                    for (int x = 0; x < width; ++x) {
                        if (outer(x, z)) {
                            wall[index(x, z)] = true;
                        } else if (wall[index(x, z)]) {
                            for (int y = base + 1; y < base + storey; ++y) {
                                set(x, y, z, inner);
                            }
                        }
                    }
                }
            }

            /**
             * A position's index.
             *
             * @param x The x.
             * @param z The z.
             * @return Its index.
             */
            int index(int x, int z) {
                return z * width + x;
            }

            /**
             * Keep a position clear.
             *
             * @param x The x.
             * @param z The z.
             */
            void keep(int x, int z) {
                kept[index(x, z)] = true;
            }

            /**
             * Whether a position is kept clear.
             *
             * @param x The x.
             * @param z The z.
             * @return True if kept.
             */
            boolean keeps(int x, int z) {
                return kept[index(x, z)];
            }

            /**
             * Whether people can walk through a position: a room's inside or a doorway, without
             * furniture.
             *
             * @param index The position.
             * @return True if open.
             */
            private boolean open(int index) {
                return (!wall[index] || doorway[index]) && !taken[index];
            }

            /**
             * Doorways through inner walls, along a tree of rooms grown from the root's room, so
             * every room is reached once.
             */
            void join() {
                reached = new boolean[rooms.size()];
                if (root < 0) {
                    return;
                }
                // Each pair of rooms' shared wall positions, in a fixed order
                final Map<Long, List<Integer>> between = new TreeMap<>();
                for (int z = 1; z < depth - 1; ++z) {
                    for (int x = 1; x < width - 1; ++x) {
                        final int here = index(x, z);
                        if (!wall[here] || kept[here]) {
                            continue;
                        }
                        pair(between, here, index(x - 1, z), index(x + 1, z));
                        pair(between, here, index(x, z - 1), index(x, z + 1));
                    }
                }
                final Deque<Integer> queue = new ArrayDeque<>();
                final int first = roomOf[root];
                reached[first] = true;
                queue.add(first);
                while (!queue.isEmpty()) {
                    final int room = queue.poll();
                    for (Map.Entry<Long, List<Integer>> entry : between.entrySet()) {
                        final int a = (int) (entry.getKey() >> Integer.SIZE);
                        final int b = (int) (long) entry.getKey();
                        final int other = a == room ? b : b == room ? a : -1;
                        if (other < 0 || reached[other]) {
                            continue;
                        }
                        final List<Integer> walls = entry.getValue();
                        final long hash =
                                WorldgenHash.combine(
                                        WorldgenHash.combine(seed, SALT_DOORS + number),
                                        entry.getKey());
                        final int at = walls.get((int) Math.floorMod(hash, (long) walls.size()));
                        openDoorway(at);
                        reached[other] = true;
                        queue.add(other);
                    }
                }
            }

            /**
             * Note a wall position between two rooms, if both sides are rooms' insides.
             *
             * @param between The pairs found so far.
             * @param here The wall position.
             * @param one One side.
             * @param two The other side.
             */
            private void pair(Map<Long, List<Integer>> between, int here, int one, int two) {
                final int a = roomOf[one];
                final int b = roomOf[two];
                if (a < 0 || b < 0 || a == b) {
                    return;
                }
                final long key = ((long) Math.min(a, b) << Integer.SIZE) | Math.max(a, b);
                between.computeIfAbsent(key, k -> new ArrayList<>()).add(here);
            }

            /**
             * Open a doorway through an inner wall, two blocks tall, and keep both sides clear.
             *
             * @param at The wall position.
             */
            private void openDoorway(int at) {
                final int x = at % width;
                final int z = at / width;
                doorway[at] = true;
                set(x, base + 1, z, World.AIR);
                set(x, base + 2, z, World.AIR);
                for (int[] side : SIDES) {
                    final int nearX = x + side[0];
                    final int nearZ = z + side[1];
                    if (!wall[index(nearX, nearZ)]) {
                        keep(nearX, nearZ);
                    }
                }
            }

            /** Furnish every room that was reached. */
            void furnish() {
                for (int r = 0; r < rooms.size(); ++r) {
                    if (!reached[r]) {
                        continue;
                    }
                    final Random random =
                            new Random(
                                    WorldgenHash.combine(
                                            WorldgenHash.combine(seed, SALT_FURNISH + number), r));
                    final RoomKind kind = pick(r, random);
                    if (kind == null) {
                        continue;
                    }
                    if (kind.open()) {
                        openRoof(rooms.get(r));
                    }
                    for (Furnishing item : kind.items()) {
                        final int count =
                                item.minCount()
                                        + random.nextInt(item.maxCount() - item.minCount() + 1);
                        for (int n = 0; n < count; ++n) {
                            place(r, item, random);
                        }
                    }
                }
            }

            /**
             * Open the flat roof over a room to the sky, but for a beam across every other row.
             *
             * @param room The room.
             */
            private void openRoof(Room room) {
                final Block beam =
                        withState(
                                plan.materials().get(MaterialSet.FRAME), OrientKind.KEY_AXIS, "x");
                for (int z = room.minZ() + 1; z < room.maxZ(); ++z) {
                    final boolean open = (z - room.minZ()) % 2 == 1;
                    for (int x = room.minX() + 1; x < room.maxX(); ++x) {
                        set(x, base + storey, z, open ? World.AIR : beam);
                    }
                }
            }

            /**
             * Pick what a room is.
             *
             * @param r The room.
             * @param random The room's numbers.
             * @return Its kind, or null for an empty room.
             */
            private RoomKind pick(int r, Random random) {
                if (number == 0 && r == roomOf[root]) {
                    return plan.first();
                }
                final int area = rooms.get(r).area();
                double total = 0;
                final List<RoomKind> kinds = plan.kinds();
                final double[] weights = number == 0 ? plan.weights() : plan.upperWeights();
                for (int k = 0; k < kinds.size(); ++k) {
                    if (fits(kinds.get(k), area)) {
                        total += weights[k];
                    }
                }
                double roll = random.nextDouble() * total;
                for (int k = 0; k < kinds.size(); ++k) {
                    if (!fits(kinds.get(k), area)) {
                        continue;
                    }
                    roll -= weights[k];
                    if (roll < 0) {
                        return kinds.get(k);
                    }
                }
                return null;
            }

            /**
             * Whether a room kind fits a room.
             *
             * @param kind The kind.
             * @param area The room's floor area.
             * @return True if it fits.
             */
            private boolean fits(RoomKind kind, int area) {
                if (kind.open()
                        && (plan.roof() != BuildingPlan.Roof.FLAT || number != storeys - 1)) {
                    return false;
                }
                return area >= kind.minArea() && area <= kind.maxArea();
            }

            /**
             * Place one piece of furniture in a room, where it fits and leaves everything
             * reachable, or nowhere.
             *
             * @param r The room.
             * @param item The furniture.
             * @param random The room's numbers.
             */
            private void place(int r, Furnishing item, Random random) {
                if (item.template().sizeY() > storey - 1) {
                    return;
                }
                final List<int[]> spots = new ArrayList<>();
                final Room room = rooms.get(r);
                for (int z = room.minZ() + 1; z < room.maxZ(); ++z) {
                    for (int x = room.minX() + 1; x < room.maxX(); ++x) {
                        final boolean[] against = new boolean[SIDES.length];
                        int walls = 0;
                        for (int side = 0; side < SIDES.length; ++side) {
                            final int near = index(x + SIDES[side][0], z + SIDES[side][1]);
                            against[side] = wall[near] && !doorway[near];
                            walls += against[side] || doorway[near] ? 1 : 0;
                        }
                        for (int side = 0; side < SIDES.length; ++side) {
                            final boolean corner =
                                    against[side]
                                            && (against[(side + 1) % SIDES.length]
                                                    || against[(side + 3) % SIDES.length]);
                            final boolean fits =
                                    switch (item.place()) {
                                        case WALL -> against[side];
                                        case CORNER -> corner;
                                        case MIDDLE -> walls == 0 && side == 0;
                                    };
                            if (fits) {
                                spots.add(new int[] {x, z, side});
                            }
                        }
                    }
                }
                // Shuffle, with an order of numbers that never changes
                for (int i = spots.size() - 1; i > 0; --i) {
                    Collections.swap(spots, i, random.nextInt(i + 1));
                }
                for (int[] spot : spots) {
                    final int turns =
                            item.place() == BuildingPlan.Place.MIDDLE
                                    ? random.nextInt(Template.TURNS)
                                    : spot[2];
                    if (tryPlace(r, item.template().turned(turns), spot[0], spot[1], turns)) {
                        return;
                    }
                }
            }

            /**
             * Try one piece of furniture at one spot.
             *
             * @param r The room.
             * @param piece The furniture, turned.
             * @param x The spot's x.
             * @param z The spot's z.
             * @param turns How it was turned, which says where its back is.
             * @return True if it was placed.
             */
            private boolean tryPlace(int r, Template piece, int x, int z, int turns) {
                // Its back row goes against the wall: north, east, south or west of the spot
                final int minX = turns == 1 || turns == 2 ? x - piece.sizeX() + 1 : x;
                final int minZ = turns == 2 || turns == 3 ? z - piece.sizeZ() + 1 : z;
                final int[] used = new int[piece.sizeX() * piece.sizeZ()];
                int n = 0;
                for (int tz = 0; tz < piece.sizeZ(); ++tz) {
                    for (int tx = 0; tx < piece.sizeX(); ++tx) {
                        final int px = minX + tx;
                        final int pz = minZ + tz;
                        if (px < 0 || pz < 0 || px >= width || pz >= depth) {
                            return false;
                        }
                        final int at = index(px, pz);
                        if (roomOf[at] != r || taken[at] || kept[at]) {
                            return false;
                        }
                        used[n++] = at;
                    }
                }
                for (int at : used) {
                    taken[at] = true;
                }
                pieces.add(used);
                if (!reachable()) {
                    for (int at : used) {
                        taken[at] = false;
                    }
                    pieces.removeLast();
                    return false;
                }
                for (int ty = 0; ty < piece.sizeY(); ++ty) {
                    for (int tz = 0; tz < piece.sizeZ(); ++tz) {
                        for (int tx = 0; tx < piece.sizeX(); ++tx) {
                            final Block block = piece.at(tx, ty, tz);
                            if (block != null) {
                                set(minX + tx, base + 1 + ty, minZ + tz, block);
                            }
                        }
                    }
                }
                for (Template.Anchor anchor : piece.anchors()) {
                    anchors.add(
                            new Template.Anchor(
                                    anchor.name(),
                                    minX + anchor.x(),
                                    base + 1 + anchor.y(),
                                    minZ + anchor.z()));
                }
                return true;
            }

            /**
             * Whether, with the furniture as it stands, people can still walk from the root to
             * everything kept clear and to a side of every piece of furniture.
             *
             * @return True if so.
             */
            private boolean reachable() {
                final boolean[] seen = new boolean[width * depth];
                final Deque<Integer> queue = new ArrayDeque<>();
                seen[root] = true;
                queue.add(root);
                while (!queue.isEmpty()) {
                    final int at = queue.poll();
                    final int x = at % width;
                    final int z = at / width;
                    for (int[] side : SIDES) {
                        final int nx = x + side[0];
                        final int nz = z + side[1];
                        if (nx < 0 || nz < 0 || nx >= width || nz >= depth) {
                            continue;
                        }
                        final int near = index(nx, nz);
                        if (!seen[near] && open(near)) {
                            seen[near] = true;
                            queue.add(near);
                        }
                    }
                }
                for (int at = 0; at < kept.length; ++at) {
                    if (kept[at] && !seen[at]) {
                        return false;
                    }
                }
                for (int[] used : pieces) {
                    if (!beside(used, seen)) {
                        return false;
                    }
                }
                return true;
            }

            /**
             * Whether people can stand beside a piece of furniture.
             *
             * @param used Its positions.
             * @param seen Where people can walk.
             * @return True if a walkable position touches it.
             */
            private boolean beside(int[] used, boolean[] seen) {
                for (int at : used) {
                    final int x = at % width;
                    final int z = at / width;
                    for (int[] side : SIDES) {
                        final int nx = x + side[0];
                        final int nz = z + side[1];
                        if (nx >= 0
                                && nz >= 0
                                && nx < width
                                && nz < depth
                                && seen[index(nx, nz)]
                                && !doorway[index(nx, nz)]) {
                            return true;
                        }
                    }
                }
                return false;
            }
        }
    }
}
