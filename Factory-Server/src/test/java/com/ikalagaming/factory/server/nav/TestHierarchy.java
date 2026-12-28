package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Tests for groups and links, against plain A* as the oracle. */
class TestHierarchy {

    /** The profile searched with. */
    private static final MovementProfile PLAYER = MovementProfile.PLAYER;

    /** Chunks along x and z in the generated world; the middle ones get nav chunks. */
    static final int SIDE = 4;

    /** How high the generated world's floor is. */
    static final int FLOOR = 20;

    /**
     * Navigation over a world, every chunk loaded and every build run at once.
     *
     * @param world The chunks.
     * @return The navigation.
     */
    static Navigation navigation(Map<ChunkPos, Chunk> world) {
        final Navigation navigation =
                new Navigation(NavFixtures.BLOCKS, Runnable::run, Runnable::run);
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
        return navigation;
    }

    /**
     * Every place for the player in the chunks that have nav chunks.
     *
     * @param navigation The navigation.
     * @param chunks The chunks to look in.
     * @return The packed places.
     */
    static List<Long> places(Navigation navigation, List<ChunkPos> chunks) {
        final NavView view = navigation.view();
        final List<Long> places = new ArrayList<>();
        for (ChunkPos pos : chunks) {
            for (int i = 0; i < World.CHUNK_SIZE * World.CHUNK_SIZE * World.CHUNK_SIZE; ++i) {
                final int x = (int) pos.blockX() + ChunkGroups.indexX(i);
                final int y = (int) pos.blockY() + ChunkGroups.indexY(i);
                final int z = (int) pos.blockZ() + ChunkGroups.indexZ(i);
                if (view.fits(PLAYER.size(), x, y, z)) {
                    places.add(NavView.pack(x, y, z));
                }
            }
        }
        return places;
    }

    /**
     * Whether plain A* reaches a place from another.
     *
     * @param navigation The navigation.
     * @param start The packed start.
     * @param goal The packed goal.
     * @return True if it does.
     */
    private static boolean searchReaches(Navigation navigation, long start, long goal) {
        return PathSearch.search(navigation.view(), PLAYER, start, goal, PathSearch.DEFAULT_LIMIT)
                .reached();
    }

    /**
     * A world of side by 3 by side chunks with a stone floor, seeded pillars of one to four blocks,
     * pits through the floor, and a wall three high across it with one gap.
     *
     * @param seed The seed.
     * @param side Chunks along x and z.
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> generated(long seed, int side) {
        final Map<ChunkPos, Chunk> world = new HashMap<>();
        for (int cy = 0; cy < 3; ++cy) {
            for (int cz = 0; cz < side; ++cz) {
                for (int cx = 0; cx < side; ++cx) {
                    world.put(new ChunkPos(cx, cy, cz), NavFixtures.air());
                }
            }
        }
        final int size = side * World.CHUNK_SIZE;
        final Random random = new Random(seed);
        for (int z = 0; z < size; ++z) {
            for (int x = 0; x < size; ++x) {
                final double roll = random.nextDouble();
                if (roll < 0.06) {
                    continue;
                }
                NavFixtures.set(world, x, FLOOR, z, NavFixtures.STONE);
                if (roll > 0.88) {
                    final int height = 1 + random.nextInt(4);
                    for (int y = 1; y <= height; ++y) {
                        NavFixtures.set(world, x, FLOOR + y, z, NavFixtures.STONE);
                    }
                }
            }
        }
        final int wall = size / 2 + 3;
        for (int z = 0; z < size; ++z) {
            if (z == size / 2) {
                continue;
            }
            for (int y = 1; y <= 3; ++y) {
                NavFixtures.set(world, wall, FLOOR + y, z, NavFixtures.STONE);
            }
        }
        return world;
    }

    /**
     * The chunks with nav chunks in a generated world: the middle ones of the middle layer.
     *
     * @param side Chunks along x and z.
     * @return The chunks.
     */
    static List<ChunkPos> middle(int side) {
        final List<ChunkPos> chunks = new ArrayList<>();
        for (int cz = 1; cz < side - 1; ++cz) {
            for (int cx = 1; cx < side - 1; ++cx) {
                chunks.add(new ChunkPos(cx, 1, cz));
            }
        }
        return chunks;
    }

    /**
     * Every place of a level 1 group is in one box, and every place reaches every other in its
     * level 1 and level 2 groups by plain A*.
     */
    @Test
    void testGroupsAreBoxedAndConnected() {
        final Navigation navigation = navigation(NavFixtures.world("moves.txt"));
        final ChunkGroups groups =
                navigation.hierarchy(PLAYER).groups(new ChunkPos(0, 0, 0)).orElseThrow();
        final Map<Integer, Integer> boxes = new HashMap<>();
        final Map<Integer, List<Long>> members1 = new HashMap<>();
        final Map<Integer, List<Long>> members2 = new HashMap<>();
        for (long place : places(navigation, List.of(new ChunkPos(0, 0, 0)))) {
            final int x = NavView.unpackX(place);
            final int y = NavView.unpackY(place);
            final int z = NavView.unpackZ(place);
            final int index = ChunkGroups.index(x, y, z);
            final int group = groups.level1(index);
            assertTrue(group >= 0);
            final int box = (x >> 2) + 4 * ((z >> 2) + 4 * (y >> 2));
            assertEquals(box, boxes.computeIfAbsent(group, g -> box), "group " + group);
            members1.computeIfAbsent(group, g -> new ArrayList<>()).add(place);
            members2.computeIfAbsent(groups.level2(index), g -> new ArrayList<>()).add(place);
        }
        assertTrue(groups.count1() > groups.count2());
        assertTrue(groups.count2() > 1);
        final Random random = new Random(3);
        for (Map<Integer, List<Long>> members : List.of(members1, members2)) {
            for (List<Long> group : members.values()) {
                for (int i = 0; i < 4; ++i) {
                    final long a = group.get(random.nextInt(group.size()));
                    final long b = group.get(random.nextInt(group.size()));
                    assertTrue(searchReaches(navigation, a, b), a + " to " + b);
                }
            }
        }
        // Representatives are members
        for (int g = 0; g < groups.count1(); ++g) {
            assertEquals(g, groups.level1(groups.representative1(g)));
        }
        for (int g = 0; g < groups.count2(); ++g) {
            assertEquals(g, groups.level2(groups.representative2(g)));
        }
    }

    /** In the moves world, the groups answer reachability exactly as plain A* does. */
    @Test
    void testReachabilityInOneChunk() {
        final Navigation navigation = navigation(NavFixtures.world("moves.txt"));
        compare(navigation, places(navigation, List.of(new ChunkPos(0, 0, 0))), 300, 7);
    }

    /**
     * Across four chunks of seeded terrain, with one-way drops off pillars and a wall with one way
     * through, the groups answer reachability exactly as plain A* does.
     */
    @Test
    void testReachabilityAcrossChunks() {
        for (long seed = 1; seed <= 3; ++seed) {
            final Navigation navigation = navigation(generated(seed, SIDE));
            compare(navigation, places(navigation, middle(SIDE)), 150, seed);
        }
    }

    /**
     * Ask both ways about random pairs, and check they agree.
     *
     * @param navigation The navigation.
     * @param places The places to pick from.
     * @param pairs How many pairs.
     * @param seed The seed.
     */
    private static void compare(Navigation navigation, List<Long> places, int pairs, long seed) {
        final Random random = new Random(seed);
        int yes = 0;
        for (int i = 0; i < pairs; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            final boolean expected = searchReaches(navigation, start, goal);
            final Hierarchy.Answer answer = navigation.reachable(PLAYER, start, goal);
            assertEquals(
                    expected ? Hierarchy.Answer.YES : Hierarchy.Answer.NO,
                    answer,
                    seed + "/" + i + ": " + start + " to " + goal);
            if (expected) {
                ++yes;
            }
        }
        // Both answers came up
        assertTrue(yes > 0 && yes < pairs, yes + " of " + pairs);
    }

    /**
     * Groups are kept while their nav chunks are, rebuilt when one is replaced, and dropped when
     * the chunk unloads; a profile that reaches further gets a hierarchy built for it.
     */
    @Test
    void testRebuildsAndWidens() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("moves.txt");
        final Navigation navigation = navigation(world);
        final ChunkPos origin = new ChunkPos(0, 0, 0);
        final Hierarchy hierarchy = navigation.hierarchy(PLAYER);
        final ChunkGroups first = hierarchy.groups(origin).orElseThrow();
        assertSame(first, hierarchy.groups(origin).orElseThrow());

        // Fill a standing place with stone: it is no longer in a group
        final int filled = ChunkGroups.index(9, 1, 7);
        assertTrue(first.level1(filled) >= 0);
        NavFixtures.set(world, 9, 1, 7, NavFixtures.STONE);
        navigation.blocksChanged(
                Map.of(origin, world.get(origin).copy()), List.of(new int[] {9, 1, 7}));
        final ChunkGroups second = hierarchy.groups(origin).orElseThrow();
        assertNotSame(first, second);
        assertEquals(ChunkGroups.NONE, second.level1(filled));
        assertEquals(1, hierarchy.builtCount());

        // A weaker profile shares it; one that jumps further gets a wider one
        final MovementProfile hopper =
                new MovementProfile("t:hopper", SizeClass.MEDIUM, 4, 6, 3.5, 4, 3, 12, 0);
        assertSame(hierarchy, navigation.hierarchy(MovementProfile.PLAYER));
        final Hierarchy wider = navigation.hierarchy(hopper);
        assertNotSame(hierarchy, wider);
        assertTrue(wider.reach().covers(Reach.of(PLAYER)));
        assertTrue(wider.reach().covers(Reach.of(hopper)));
        // The tower is three blocks up: the hopper gets there, the player doesn't
        final long platform = NavView.pack(3, 2, 13);
        final long tower = NavView.pack(2, 5, 13);
        assertEquals(Hierarchy.Answer.YES, navigation.reachable(hopper, platform, tower));
        assertEquals(Hierarchy.Answer.NO, navigation.reachable(PLAYER, platform, tower));

        navigation.chunkUnloaded(new ChunkPos(1, 0, 0));
        assertEquals(0, wider.builtCount());
        assertTrue(wider.groups(origin).isEmpty());
    }

    /**
     * Unloading a chunk drops the merged links of the groups near it, which come back as a fresh
     * hierarchy has them, and leaves those further away.
     */
    @Test
    void testUnloadingKeepsFarLinks() {
        final int side = 7;
        final Map<ChunkPos, Chunk> world = generated(6, side);
        final Navigation navigation = navigation(world);
        final Hierarchy hierarchy = navigation.hierarchy(PLAYER);
        final Map<GroupRef, List<Link>> before = links(hierarchy, middle(side));
        final ChunkPos gone = new ChunkPos(0, 1, 0);
        navigation.chunkUnloaded(gone);
        world.remove(gone);
        final Map<GroupRef, List<Link>> after = links(hierarchy, middle(side));
        assertEquals(links(navigation(world).hierarchy(PLAYER), middle(side)), after);
        int kept = 0;
        int dropped = 0;
        for (Map.Entry<GroupRef, List<Link>> entry : before.entrySet()) {
            final ChunkPos pos = entry.getKey().chunk();
            if (pos.x() <= 2 && pos.z() <= 2) {
                assertNotSame(entry.getValue(), after.get(entry.getKey()));
                ++dropped;
            } else {
                assertSame(entry.getValue(), after.get(entry.getKey()));
                ++kept;
            }
        }
        assertTrue(kept > 0 && dropped > 0, kept + " kept, " + dropped + " dropped");
    }

    /**
     * The merged links of every level 2 group in some chunks.
     *
     * @param hierarchy The hierarchy.
     * @param chunks The chunks.
     * @return The links.
     */
    private static Map<GroupRef, List<Link>> links(Hierarchy hierarchy, List<ChunkPos> chunks) {
        final Map<GroupRef, List<Link>> links = new HashMap<>();
        for (ChunkPos pos : chunks) {
            final int groups = hierarchy.groups(pos).map(ChunkGroups::count2).orElse(0);
            for (int id = 0; id < groups; ++id) {
                final GroupRef ref =
                        new GroupRef(GroupRef.CHUNK_LEVEL, pos.x(), pos.y(), pos.z(), id);
                links.put(ref, hierarchy.links(ref));
            }
        }
        return links;
    }

    /**
     * A profile that can't make the moves places are joined with gets a hierarchy joined more
     * narrowly, and reachability stays exact for it and for the profiles before it.
     */
    @Test
    void testNarrows() {
        final Navigation navigation = navigation(generated(4, SIDE));
        final Hierarchy first = navigation.hierarchy(PLAYER);
        assertEquals(Reach.of(PLAYER).joining(), first.common());
        // Walks and steps down off ledges at most half a block high, and never jumps
        final MovementProfile crawler =
                new MovementProfile("t:crawler", SizeClass.MEDIUM, 2, 2, 0, 0, 0.5, 0.5, 0);
        final Hierarchy narrower = navigation.hierarchy(crawler);
        assertNotSame(first, narrower);
        assertTrue(narrower.serves(Reach.of(PLAYER)));
        assertTrue(narrower.serves(Reach.of(crawler)));
        assertSame(narrower, navigation.hierarchy(PLAYER));
        final List<Long> places = places(navigation, middle(SIDE));
        final Random random = new Random(8);
        int yes = 0;
        int no = 0;
        for (int i = 0; i < 150; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            for (MovementProfile profile : List.of(PLAYER, crawler)) {
                final boolean reaches =
                        PathSearch.search(navigation.view(), profile, start, goal, 1_000_000)
                                .reached();
                assertEquals(
                        reaches ? Hierarchy.Answer.YES : Hierarchy.Answer.NO,
                        navigation.reachable(profile, start, goal),
                        profile.name() + ": " + start + " to " + goal);
                if (reaches) {
                    ++yes;
                } else {
                    ++no;
                }
            }
        }
        assertTrue(yes > 0 && no > 0, yes + " yes, " + no + " no");
    }
}
