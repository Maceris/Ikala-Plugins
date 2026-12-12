package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.Interval;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.SplittableRandom;

/** Tests for {@link BoxSubdivision} and the subdivision noise built on it. */
class TestSubdivision {

    /** The seed the tests use. */
    private static final long SEED = 12_345;

    /** The root size the tests use. */
    private static final long[] ROOT = {64, 12, 48};

    /** The smallest room the tests allow. */
    private static final long[] MIN = {5, 3, 4};

    /**
     * A subdivision with the test sizes.
     *
     * @param seed The seed.
     * @return The subdivision.
     */
    private static BoxSubdivision rooms(long seed) {
        return new BoxSubdivision(seed, ROOT, MIN, 0.8, new double[] {1, 1, 1});
    }

    /** Every block is in exactly the room found for it, and rooms keep within their sizes. */
    @Test
    void testRoomsTileSpace() {
        BoxSubdivision rooms = rooms(SEED);
        Set<BoxSubdivision.Room> seen = new HashSet<>();
        for (int x = -70; x < 70; x += 3) {
            for (int y = -13; y < 13; ++y) {
                for (int z = -50; z < 50; z += 3) {
                    BoxSubdivision.Room room = rooms.roomAt(x + 0.5, y + 0.25, z);
                    assertTrue(room.contains(x, y, z), "Room " + room + " misses " + x + "," + y);
                    assertTrue(room.maxX() - room.minX() >= MIN[0]);
                    assertTrue(room.maxY() - room.minY() >= MIN[1]);
                    assertTrue(room.maxZ() - room.minZ() >= MIN[2]);
                    assertTrue(room.maxX() - room.minX() <= ROOT[0]);
                    assertTrue(room.maxY() - room.minY() <= ROOT[1]);
                    assertTrue(room.maxZ() - room.minZ() <= ROOT[2]);
                    assertEquals(
                            Math.floorDiv(x, ROOT[0]),
                            Math.floorDiv(room.minX(), ROOT[0]),
                            "Rooms stay inside their root");
                    // Any other block of the room finds the same room
                    assertEquals(room, rooms.roomAt(room.maxX() - 1, room.minY(), room.maxZ() - 1));
                    seen.add(room);
                }
            }
        }
        assertTrue(seen.size() > 20, "Roots split into many rooms, found " + seen.size());
    }

    /** The same seed always gives the same rooms, and another seed different ones. */
    @Test
    void testDeterministic() {
        BoxSubdivision first = rooms(SEED);
        BoxSubdivision second = rooms(SEED);
        BoxSubdivision other = rooms(SEED + 1);
        int differences = 0;
        SplittableRandom random = new SplittableRandom(3);
        for (int i = 0; i < 200; ++i) {
            final double x = random.nextDouble(-1000, 1000);
            final double y = random.nextDouble(-100, 100);
            final double z = random.nextDouble(-1000, 1000);
            assertEquals(first.roomAt(x, y, z), second.roomAt(x, y, z));
            if (!first.roomAt(x, y, z).equals(other.roomAt(x, y, z))) {
                ++differences;
            }
        }
        assertTrue(differences > 100, "Another seed changes most rooms");
    }

    /** An axis with weight 0 is never split, and a split chance of 0 keeps whole roots. */
    @Test
    void testWeightsAndChance() {
        BoxSubdivision flat = new BoxSubdivision(SEED, ROOT, MIN, 1, new double[] {1, 0, 1});
        BoxSubdivision whole = new BoxSubdivision(SEED, ROOT, MIN, 0, new double[] {1, 1, 1});
        for (int x = 0; x < 64; x += 7) {
            BoxSubdivision.Room room = flat.roomAt(x, 5, 9);
            assertEquals(0, room.minY());
            assertEquals(ROOT[1], room.maxY());
            assertEquals(
                    new BoxSubdivision.Room(0, 0, 0, 64, 12, 48, room.hash()).volume(),
                    whole.roomAt(x, 5, 9).volume());
        }
    }

    /**
     * Compile a density from text, failing on errors.
     *
     * @param text The density.
     * @return The node.
     */
    private static DensityNode compile(String text) {
        WorldgenCompiler compiler =
                new WorldgenFixtures.Text().add(Kind.DENSITY, "t:d", text).compileAll();
        assertFalse(compiler.hasErrors(), compiler.getDiagnostics().toString());
        return compiler.density("t:d", null).orElseThrow();
    }

    /**
     * A density that reads one channel of a subdivision noise.
     *
     * @param channel The channel.
     * @return The density text.
     */
    private static String channel(String channel) {
        return "{type:\"noise\", channel:\""
                + channel
                + "\", noise:{type:\"subdivision\", root_size:[I;32,8,32], min_size:[I;6,8,6],"
                + " split_chance:0.9, axis_weights:[D;1.0,0.0,1.0]}}";
    }

    /** The distance channels count from each room's outermost blocks and keep in their bounds. */
    @Test
    void testChannels() {
        DensityNode wall = compile(channel("wall"));
        DensityNode floor = compile(channel("floor"));
        DensityNode ceiling = compile(channel("ceiling"));
        DensityNode room = compile(channel("room"));
        DensityNode size = compile(channel("size"));
        final Box box = new Box(-100, -20, -100, 100, 20, 100);
        Interval wallBounds = wall.bounds(box);
        Interval floorBounds = floor.bounds(box);
        assertEquals(new Interval(0, 15), wallBounds);
        assertEquals(new Interval(0, 7), floorBounds);
        boolean sawWall = false;
        for (int x = -40; x < 40; ++x) {
            for (int y = -8; y < 8; ++y) {
                final double w = wall.value(x, y, 3, null);
                final double f = floor.value(x, y, 3, null);
                final double c = ceiling.value(x, y, 3, null);
                assertTrue(w >= wallBounds.min() && w <= wallBounds.max());
                assertEquals(Math.floorMod(y, 8), f, 0);
                assertEquals(7 - Math.floorMod(y, 8), c, 0);
                assertTrue(Math.abs(room.value(x, y, 3, null)) <= 1);
                assertTrue(Math.abs(size.value(x, y, 3, null)) <= 1);
                sawWall |= w == 0;
            }
        }
        assertTrue(sawWall, "Walls are 0");
        // Blocks either side of a root boundary are both walls of their own rooms
        assertEquals(0, wall.value(31, 0, 5, null), 0);
        assertEquals(0, wall.value(32, 0, 5, null), 0);
        assertNotEquals(room.value(31, 0, 5, null), room.value(32, 0, 5, null));
    }

    /** Room sizes must be whole numbers of at least 1. */
    @Test
    void testBadSizes() {
        WorldgenCompiler compiler =
                new WorldgenFixtures.Text()
                        .add(
                                Kind.NOISE,
                                "t:n",
                                "{type:\"subdivision\", root_size:[D;8.5,8.0,8.0], min_size:0.0}")
                        .compileAll();
        assertTrue(compiler.hasErrors());
    }

    /**
     * Halls-like rooms: one storey per root box, with doorways and corridors.
     *
     * @param seed The seed.
     * @param corridorChance The chance of a corridor at each split.
     * @return The subdivision.
     */
    private static BoxSubdivision halls(long seed, double corridorChance) {
        return new BoxSubdivision(
                seed,
                new long[] {48, 6, 48},
                new long[] {7, 6, 7},
                new long[] {48, 6, 48},
                0.9,
                new double[] {1, 0, 1},
                new BoxSubdivision.Doors(3, 3, 14, 0, 0.2),
                new BoxSubdivision.Corridors(corridorChance, 5));
    }

    /**
     * Whether a block is open: inside a room, not in its outer side layer, or in a doorway.
     *
     * @param rooms The rooms.
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @return True if a player could stand there.
     */
    private static boolean open(BoxSubdivision rooms, int x, int y, int z) {
        BoxSubdivision.Room room = rooms.roomAt(x, y, z);
        final boolean inside =
                x > room.minX() && x < room.maxX() - 1 && z > room.minZ() && z < room.maxZ() - 1;
        return inside || rooms.inDoorway(x, y, z);
    }

    /** Every room in a block of root boxes can be walked to from every other, through doorways. */
    @Test
    void testDoorwaysConnectEveryRoom() {
        final int size = 96;
        final int y = 1;
        for (long seed = 1; seed <= 6; ++seed) {
            BoxSubdivision rooms = halls(seed, seed % 2 == 0 ? 0.4 : 0);
            boolean[][] open = new boolean[size][size];
            int total = 0;
            for (int x = 0; x < size; ++x) {
                for (int z = 0; z < size; ++z) {
                    open[x][z] = open(rooms, x, y, z);
                    total += open[x][z] ? 1 : 0;
                }
            }
            // Flood from the first open block, staying inside the block of roots
            boolean[][] seen = new boolean[size][size];
            java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
            outer:
            for (int x = 0; x < size; ++x) {
                for (int z = 0; z < size; ++z) {
                    if (open[x][z]) {
                        seen[x][z] = true;
                        queue.add(new int[] {x, z});
                        break outer;
                    }
                }
            }
            int reached = 0;
            final int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            while (!queue.isEmpty()) {
                final int[] at = queue.poll();
                ++reached;
                for (int[] step : steps) {
                    final int nx = at[0] + step[0];
                    final int nz = at[1] + step[1];
                    if (nx >= 0
                            && nz >= 0
                            && nx < size
                            && nz < size
                            && open[nx][nz]
                            && !seen[nx][nz]) {
                        seen[nx][nz] = true;
                        queue.add(new int[] {nx, nz});
                    }
                }
            }
            assertEquals(total, reached, "Seed " + seed + " leaves rooms closed off");
        }
    }

    /** Doorways are only on walls, never in floors or the middle of a room. */
    @Test
    void testDoorwaysOnlyInWalls() {
        BoxSubdivision rooms = halls(SEED, 0.3);
        int doorways = 0;
        for (int x = 0; x < 96; ++x) {
            for (int y = 0; y < 6; ++y) {
                for (int z = 0; z < 96; ++z) {
                    if (!rooms.inDoorway(x, y, z)) {
                        continue;
                    }
                    ++doorways;
                    assertTrue(y >= 1 && y <= 3, "Doorways are 3 tall above the floor");
                    BoxSubdivision.Room room = rooms.roomAt(x, y, z);
                    final boolean side =
                            x == room.minX()
                                    || x == room.maxX() - 1
                                    || z == room.minZ()
                                    || z == room.maxZ() - 1;
                    assertTrue(side, "Doorway at " + x + "," + y + "," + z + " isn't in a wall");
                }
            }
        }
        assertTrue(doorways > 50, "There are doorways, found " + doorways);
    }

    /** Corridors are rooms as narrow as their width that run the length of what they split. */
    @Test
    void testCorridors() {
        BoxSubdivision rooms = halls(SEED, 1);
        Set<BoxSubdivision.Room> corridors = new HashSet<>();
        for (int x = 0; x < 192; x += 2) {
            for (int z = 0; z < 192; z += 2) {
                BoxSubdivision.Room room = rooms.roomAt(x, 1, z);
                if (room.maxX() - room.minX() == 5 || room.maxZ() - room.minZ() == 5) {
                    corridors.add(room);
                }
            }
        }
        assertFalse(corridors.isEmpty(), "Corridors appear");
        assertTrue(
                corridors.stream()
                        .anyMatch(r -> Math.max(r.maxX() - r.minX(), r.maxZ() - r.minZ()) >= 20),
                "Some corridors are long");
    }

    /** With storeys, doorways repeat a storey up in boxes two storeys tall. */
    @Test
    void testDoorwayLevels() {
        BoxSubdivision rooms =
                new BoxSubdivision(
                        SEED,
                        new long[] {48, 12, 48},
                        new long[] {7, 6, 7},
                        new long[] {48, 12, 48},
                        0.9,
                        new double[] {1, 0, 1},
                        new BoxSubdivision.Doors(3, 3, 14, 6, 0),
                        BoxSubdivision.Corridors.NONE);
        boolean low = false;
        boolean high = false;
        for (int x = 0; x < 48; ++x) {
            for (int z = 0; z < 48; ++z) {
                low |= rooms.inDoorway(x, 2, z);
                high |= rooms.inDoorway(x, 8, z);
                assertFalse(rooms.inDoorway(x, 5, z), "No doorways between storeys");
            }
        }
        assertTrue(low && high, "Doorways on both storeys");
    }

    /** Boxes larger than the largest size always split, so no room is larger. */
    @Test
    void testMaxSize() {
        BoxSubdivision rooms =
                new BoxSubdivision(
                        SEED,
                        new long[] {256, 6, 256},
                        new long[] {7, 6, 7},
                        new long[] {40, 6, 40},
                        0,
                        new double[] {1, 0, 1},
                        BoxSubdivision.Doors.NONE,
                        BoxSubdivision.Corridors.NONE);
        for (int x = 0; x < 512; x += 3) {
            for (int z = 0; z < 512; z += 3) {
                BoxSubdivision.Room room = rooms.roomAt(x, 0, z);
                assertTrue(room.maxX() - room.minX() <= 40 && room.maxZ() - room.minZ() <= 40);
            }
        }
    }

    /** The door channel is 1 in doorways and -1 elsewhere. */
    @Test
    void testDoorChannel() {
        DensityNode door =
                compile(
                        "{type:\"noise\", channel:\"door\", noise:{type:\"subdivision\","
                                + " root_size:[I;48,6,48], min_size:[I;7,6,7], split_chance:0.9,"
                                + " axis_weights:[D;1.0,0.0,1.0], doors:{width:3, height:3},"
                                + " corridors:{chance:0.3, width:5}}}");
        int doorways = 0;
        for (int x = 0; x < 96; ++x) {
            for (int z = 0; z < 96; ++z) {
                final double value = door.value(x, 2, z, null);
                assertTrue(value == 1 || value == -1);
                doorways += value > 0 ? 1 : 0;
            }
        }
        assertTrue(doorways > 0);
    }
}
