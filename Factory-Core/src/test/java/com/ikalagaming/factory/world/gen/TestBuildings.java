package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Tests for buildings put together from plans: their shell, rooms, ladders and furniture. */
class TestBuildings {

    /** How many seeds each check runs over. */
    private static final int SEEDS = 200;

    /** The fixture's bed. */
    private static final String BED = "test:bed";

    /** The material set. */
    private static final String MATERIALS =
            "{wall:\"test:planks\", floor:\"test:boards\", frame:\"test:log[axis=y]\","
                    + " sill:\"test:stone\", roof_stairs:\"test:thatch_stairs[facing=east]\","
                    + " roof_slab:\"test:thatch_slab\", window:\"test:window[facing=north]\","
                    + " door:\"test:door[facing=north,half=lower]\","
                    + " ladder:\"test:ladder[facing=north]\"}";

    /** A bed, its head at the north, with somewhere to sleep. */
    private static final String BED_TEMPLATE =
            "{palette:[N;{key:\"H\", block:\"test:bed[facing=north,part=head]\"},"
                    + " {key:\"F\", block:\"test:bed[facing=north,part=foot]\"}],"
                    + " layers:[N;{rows:[T;\"H\",\"F\"]}],"
                    + " anchors:[N;{name:\"sleep\", at:[I;0,0,0]}]}";

    /** A table, for the middle of a room. */
    private static final String TABLE_TEMPLATE =
            "{palette:[N;{key:\"t\", block:\"test:table\"}], layers:[N;{rows:[T;\"t\"]}],"
                    + " anchors:[N;{name:\"eat\", at:[I;0,0,0]}]}";

    /** A barrel, for corners. */
    private static final String BARREL_TEMPLATE =
            "{palette:[N;{key:\"b\", block:\"test:barrel\"}], layers:[N;{rows:[T;\"b\"]}]}";

    /**
     * The fixture's data, with a building whose plan is given.
     *
     * @param building The building's file.
     * @return The data, ready to compile.
     */
    private static WorldgenFixtures.Text data(String building) {
        return new WorldgenFixtures.Text()
                .add(Kind.MATERIAL_SET, "test:timber", MATERIALS)
                .add(Kind.TEMPLATE, "test:bed", BED_TEMPLATE)
                .add(Kind.TEMPLATE, "test:table", TABLE_TEMPLATE)
                .add(Kind.TEMPLATE, "test:barrel", BARREL_TEMPLATE)
                .add(
                        Kind.ROOM,
                        "test:hall",
                        "{items:[N;{template:\"test:table\", place:\"middle\"},"
                                + " {template:\"test:barrel\", place:\"corner\", count:[I;1,2]}]}")
                .add(
                        Kind.ROOM,
                        "test:bedroom",
                        "{area:[I;4,400], items:[N;{template:\"test:bed\", count:[I;1,2]}]}")
                .add(Kind.BUILDING, "test:house", building);
    }

    /**
     * Compile a building plan.
     *
     * @param building The building's file.
     * @return The plan.
     */
    private static BuildingPlan plan(String building) {
        final WorldgenCompiler compiler = data(building).compileAll();
        assertTrue(errors(compiler).isEmpty(), () -> errors(compiler).toString());
        final BuildingPlan plan = compiler.building("test:house", null).orElse(null);
        assertNotNull(plan);
        return plan;
    }

    /**
     * A compiler's errors.
     *
     * @param compiler The compiler.
     * @return Its errors.
     */
    private static List<Diagnostic> errors(WorldgenCompiler compiler) {
        return compiler.getDiagnostics().stream()
                .filter(d -> d.severity() == Diagnostic.Severity.ERROR)
                .toList();
    }

    /** A two storey house with rooms. */
    private static final String HOUSE =
            "{width:[I;7,13], depth:[I;9,17], storeys:[I;1,3], storey_height:4,"
                    + " materials:\"test:timber\", window_spacing:3,"
                    + " rooms:{min_size:4, max_size:7, split_chance:0.7, first:\"test:hall\","
                    + " kinds:[N;{id:\"test:bedroom\", weight:2}, {id:\"test:hall\"}]}}";

    /**
     * A block's name, or null for a kept cell.
     *
     * @param block The block.
     * @return Its name.
     */
    private static String name(Block block) {
        return block == null ? null : block.getName();
    }

    /** The same seed makes the same building, sizes stay in range, and walls close it in. */
    @Test
    void testShell() {
        final BuildingPlan plan = plan(HOUSE);
        final Set<Integer> storeys = new HashSet<>();
        for (long seed = 0; seed < SEEDS; ++seed) {
            final Template house = Buildings.make("test:house", plan, seed);
            assertArrayEquals(
                    house.cells(), Buildings.make("test:house", plan, seed).cells(), "Pure");
            final Buildings.Size size = Buildings.size(plan, seed);
            assertTrue(size.width() >= 7 && size.width() <= 13);
            assertTrue(size.depth() >= 9 && size.depth() <= 17);
            storeys.add(size.storeys());
            assertEquals(Buildings.sizeX(size), house.sizeX());
            assertEquals(Buildings.sizeY(plan, size), house.sizeY());
            assertEquals(Buildings.sizeZ(size), house.sizeZ());
            // Every block of the outer walls is a wall, post, window or the door
            for (int y = 1; y < size.storeys() * plan.storeyHeight(); ++y) {
                for (int z = 1; z <= size.depth(); ++z) {
                    for (int x = 0; x < size.width(); ++x) {
                        final boolean edge =
                                x == 0 || x == size.width() - 1 || z == 1 || z == size.depth();
                        if (edge) {
                            final Block block = house.at(x, y, z);
                            assertNotEquals(
                                    World.AIR,
                                    block,
                                    "Hole in the outer wall at " + x + " " + y + " " + z);
                        }
                    }
                }
            }
            // The yard is clear in front of the door
            final Template.Anchor door =
                    house.anchors().stream()
                            .filter(a -> Buildings.ANCHOR_DOOR.equals(a.name()))
                            .findFirst()
                            .orElseThrow();
            assertEquals("test:door", name(house.at(door.x(), door.y(), door.z())));
            assertEquals(
                    "upper",
                    StateList.valuesIn(house.at(door.x(), door.y() + 1, door.z()).getData())
                            .get("half"));
            assertEquals(World.AIR, house.at(door.x(), door.y(), door.z() + 1));
        }
        assertEquals(Set.of(1, 2, 3), storeys, "Every storey count should come up");
    }

    /**
     * From the yard in front of the door, people can walk and climb to the side of every bed and
     * table, on every storey, and the anchors sit on what they name.
     */
    @Test
    void testEverythingReached() {
        final BuildingPlan plan = plan(HOUSE);
        int beds = 0;
        for (long seed = 0; seed < SEEDS; ++seed) {
            for (int turns = 0; turns < Template.TURNS; turns += 3) {
                final Template house = Buildings.make("test:house", plan, seed).turned(turns);
                final boolean[] seen = walk(house);
                for (Template.Anchor anchor : house.anchors()) {
                    final Block on = house.at(anchor.x(), anchor.y(), anchor.z());
                    switch (anchor.name()) {
                        case "sleep" -> {
                            ++beds;
                            assertEquals(BED, name(on));
                            assertEquals("head", StateList.valuesIn(on.getData()).get("part"));
                        }
                        case "eat" -> assertEquals("test:table", name(on));
                        default -> {
                            continue;
                        }
                    }
                    assertTrue(
                            besideSeen(house, seen, anchor),
                            "Seed " + seed + " turned " + turns + ": can't reach " + anchor);
                }
            }
        }
        assertTrue(beds > SEEDS, "Bedrooms should get beds");
    }

    /**
     * Every open position people can stand in, walking from the yard south of the door and climbing
     * ladders.
     *
     * @param house The building.
     * @return Which cells were reached, as template cell indices.
     */
    private static boolean[] walk(Template house) {
        final Template.Anchor door =
                house.anchors().stream()
                        .filter(a -> Buildings.ANCHOR_DOOR.equals(a.name()))
                        .findFirst()
                        .orElseThrow();
        final boolean[] seen = new boolean[house.cells().length];
        final Deque<int[]> queue = new ArrayDeque<>();
        // Step out of the door the way it opens: whichever neighbor is yard air at the door's
        // height outside
        for (int[] side : new int[][] {{0, 1}, {0, -1}, {1, 0}, {-1, 0}}) {
            final int x = door.x() + side[0];
            final int z = door.z() + side[1];
            if (inside(house, x, door.y(), z) && standable(house, x, door.y(), z)) {
                seen[index(house, x, door.y(), z)] = true;
                queue.add(new int[] {x, door.y(), z});
            }
        }
        while (!queue.isEmpty()) {
            final int[] at = queue.poll();
            for (int[] step :
                    new int[][] {
                        {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}
                    }) {
                final int x = at[0] + step[0];
                final int y = at[1] + step[1];
                final int z = at[2] + step[2];
                if (!inside(house, x, y, z) || seen[index(house, x, y, z)]) {
                    continue;
                }
                final boolean climb = step[1] != 0;
                if (climb && !(ladder(house, at[0], at[1], at[2]) || ladder(house, x, y, z))) {
                    continue;
                }
                if (!climb && !standable(house, x, y, z) && !ladder(house, x, y, z)) {
                    continue;
                }
                if (climb && !(ladder(house, x, y, z) || standable(house, x, y, z))) {
                    continue;
                }
                seen[index(house, x, y, z)] = true;
                queue.add(new int[] {x, y, z});
            }
        }
        return seen;
    }

    /**
     * Whether a cell is in the template.
     *
     * @param house The template.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if inside.
     */
    private static boolean inside(Template house, int x, int y, int z) {
        return x >= 0
                && y >= 0
                && z >= 0
                && x < house.sizeX()
                && y + 1 < house.sizeY()
                && z < house.sizeZ();
    }

    /**
     * A cell's index.
     *
     * @param house The template.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return Its index.
     */
    private static int index(Template house, int x, int y, int z) {
        return (y * house.sizeZ() + z) * house.sizeX() + x;
    }

    /**
     * Whether people pass through a block.
     *
     * @param block The block.
     * @return True for air, doors and ladders.
     */
    private static boolean passable(Block block) {
        final String name = name(block);
        return World.AIR.equals(block) || "test:door".equals(name) || "test:ladder".equals(name);
    }

    /**
     * Whether a cell is a ladder.
     *
     * @param house The template.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True on a ladder.
     */
    private static boolean ladder(Template house, int x, int y, int z) {
        return "test:ladder".equals(name(house.at(x, y, z)));
    }

    /**
     * Whether people can stand in a cell: it and the one above are passable, and the one below
     * isn't air.
     *
     * @param house The template.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if they can stand there.
     */
    private static boolean standable(Template house, int x, int y, int z) {
        final Block below = y == 0 ? null : house.at(x, y - 1, z);
        return passable(house.at(x, y, z))
                && passable(house.at(x, y + 1, z))
                && (y == 0 || below == null || !World.AIR.equals(below));
    }

    /**
     * Whether people reach a cell beside an anchor at its height.
     *
     * @param house The template.
     * @param seen The reached cells.
     * @param anchor The anchor.
     * @return True if reached.
     */
    private static boolean besideSeen(Template house, boolean[] seen, Template.Anchor anchor) {
        // A bed's foot may be what is beside the walkway, so look around the whole piece
        final Set<Integer> piece = new HashSet<>();
        piece.add(index(house, anchor.x(), anchor.y(), anchor.z()));
        final String what = name(house.at(anchor.x(), anchor.y(), anchor.z()));
        for (int[] side : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            final int x = anchor.x() + side[0];
            final int z = anchor.z() + side[1];
            if (inside(house, x, anchor.y(), z) && what.equals(name(house.at(x, anchor.y(), z)))) {
                piece.add(index(house, x, anchor.y(), z));
            }
        }
        for (int at : piece) {
            final int x = at % house.sizeX();
            final int z = at / house.sizeX() % house.sizeZ();
            for (int[] side : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                final int nx = x + side[0];
                final int nz = z + side[1];
                if (inside(house, nx, anchor.y(), nz) && seen[index(house, nx, anchor.y(), nz)]) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A building's households: none by default, its own and more on each storey it was rolled, and
     * never below none.
     */
    @Test
    void testHouseholds() {
        assertEquals(0, plan(HOUSE).householdsIn(3));
        final String lodgings =
                HOUSE.replace(
                        "window_spacing:3,",
                        "window_spacing:3," + " households:1, households_per_storey:2,");
        assertEquals(7, plan(lodgings).householdsIn(3));
        assertEquals(3, plan(lodgings).householdsIn(1));
        assertFalse(
                errors(
                                data(HOUSE.replace(
                                                "window_spacing:3,",
                                                "window_spacing:3, households:-1,"))
                                        .compileAll())
                        .isEmpty());
    }

    /** A building of more than one storey needs a ladder, and ranges must be in order. */
    @Test
    void testBadBuildings() {
        final WorldgenCompiler noLadder =
                new WorldgenFixtures.Text()
                        .add(Kind.MATERIAL_SET, "test:bare", "{wall:\"test:a\", floor:\"test:b\"}")
                        .add(Kind.ROOM, "test:empty", "{items:[N;]}")
                        .add(
                                Kind.BUILDING,
                                "test:tower",
                                "{width:[I;5,5], depth:[I;5,5], storeys:[I;1,2],"
                                        + " materials:\"test:bare\", rooms:{first:\"test:empty\"}}")
                        .compileAll();
        assertTrue(
                errors(noLadder).stream().anyMatch(d -> "WORLDGEN_BAD_BUILDING".equals(d.code())),
                () -> errors(noLadder).toString());
        final WorldgenCompiler backwards =
                data(HOUSE.replace("width:[I;7,13]", "width:[I;13,7]")).compileAll();
        assertFalse(errors(backwards).isEmpty());
    }
}
