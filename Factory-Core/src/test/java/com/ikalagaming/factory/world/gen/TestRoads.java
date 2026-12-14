package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Tests for the roads between settlements, over the fixture's terrain. */
class TestRoads {

    /** The fixture's road surface. */
    private static final String ROAD = "test:road";

    /** The fixture's road edges. */
    private static final String EDGE = "test:edge";

    /** The fixture's bridge deck. */
    private static final String DECK = "test:deck";

    /** The fixture's road kind, joining neighboring posts. */
    private static final int ROAD_KIND = 0;

    /** The fixture's path kind, joining smaller places to the nearest post. */
    private static final int PATH_KIND = 1;

    /** The fixture road's greatest grade. */
    private static final double ROAD_GRADE = 0.1;

    /** How far each way from the origin to look for roads, in blocks. */
    private static final long AREA = 1024;

    /** How many threads generate at once. */
    private static final int THREADS = 4;

    /**
     * The road layer over the fixture with the roads mod.
     *
     * @return A new layer, with empty caches.
     */
    private static Roads roads() {
        final Roads roads = TestStructures.generator("roads").getStructures().roads();
        assertNotNull(roads, "The fixture has kinds of road, so there should be a road layer");
        return roads;
    }

    /**
     * The roads with an end near the origin.
     *
     * @param roads The layer.
     * @param kind Which kind.
     * @return The roads.
     */
    private static List<Roads.RoadKey> keys(Roads roads, int kind) {
        final List<Roads.RoadKey> out = new ArrayList<>();
        for (Roads.RoadKey key : roads.roadsFrom(-AREA, -AREA, AREA, AREA)) {
            if (key.kind() == kind) {
                out.add(key);
            }
        }
        assertFalse(out.isEmpty(), "No roads of kind " + kind + ", so this tests nothing");
        return out;
    }

    /** Kinds are read in priority order and name their sets. */
    @Test
    void testKinds() {
        final Roads roads = roads();
        assertEquals(2, roads.kinds().size());
        final RoadKind road = roads.kinds().get(ROAD_KIND);
        assertEquals(RoadKind.Link.NEIGHBORS, road.link());
        assertEquals(List.of("rds:posts"), road.sites());
        assertEquals(ROAD, road.surface().getName());
        assertEquals(EDGE, road.edge().getName());
        assertNotNull(road.bridge());
        assertEquals(DECK, road.bridge().deck().getName());
        final RoadKind path = roads.kinds().get(PATH_KIND);
        assertEquals(RoadKind.Link.NEAREST, path.link());
        assertEquals(List.of("rds:posts"), path.to());
        assertEquals(1, path.width());
    }

    /**
     * Neighboring sites are joined, and only those: no third site is closer to both ends of a road
     * than they are to each other.
     */
    @Test
    void testNeighborsAreJoined() {
        final Roads roads = roads();
        final List<Roads.Site> sites = new ArrayList<>();
        for (long cz = -4; cz <= 4; ++cz) {
            for (long cx = -4; cx <= 4; ++cx) {
                final Roads.Site site = roads.site(posts(roads), cx, cz);
                if (site != null) {
                    sites.add(site);
                }
            }
        }
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Site a = roads.site(key.setA(), key.ax(), key.az());
            final Roads.Site b = roads.site(key.setB(), key.bx(), key.bz());
            final double length = Math.hypot(a.x() - b.x(), a.z() - b.z());
            assertTrue(length <= roads.kinds().get(ROAD_KIND).maxLength());
            for (Roads.Site c : sites) {
                final double toA = Math.hypot(c.x() - a.x(), c.z() - a.z());
                final double toB = Math.hypot(c.x() - b.x(), c.z() - b.z());
                assertFalse(
                        toA > 0 && toB > 0 && Math.max(toA, toB) < length,
                        "A site lies between two joined sites");
            }
        }
    }

    /** Each path joins a smaller place to the post nearest it. */
    @Test
    void testPathsGoToTheNearestPost() {
        final Roads roads = roads();
        final int posts = posts(roads);
        for (Roads.RoadKey key : keys(roads, PATH_KIND)) {
            final boolean postFirst = key.setA() == posts;
            final Roads.Site small =
                    postFirst
                            ? roads.site(key.setB(), key.bx(), key.bz())
                            : roads.site(key.setA(), key.ax(), key.az());
            final Roads.Site post =
                    postFirst
                            ? roads.site(key.setA(), key.ax(), key.az())
                            : roads.site(key.setB(), key.bx(), key.bz());
            assertTrue(post.set() == posts && small.set() != posts, "A path joins two of a kind");
            final double length = Math.hypot(post.x() - small.x(), post.z() - small.z());
            for (long cz = -6; cz <= 6; ++cz) {
                for (long cx = -6; cx <= 6; ++cx) {
                    final Roads.Site other = roads.site(posts, cx, cz);
                    if (other != null) {
                        assertTrue(
                                Math.hypot(other.x() - small.x(), other.z() - small.z())
                                        >= length - 1e-9,
                                "A path passes a nearer post");
                    }
                }
            }
        }
    }

    /**
     * A built road runs from one end to the other, a block a point, and never climbs faster than
     * its grade allows over any 16 blocks, beyond a block of rounding.
     */
    @Test
    void testBedsKeepTheirGrade() {
        final Roads roads = roads();
        int built = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            if (!route.built()) {
                assertNotNull(route.reason());
                continue;
            }
            ++built;
            assertTrue(route.length() >= route.straight() * 0.5, "Shorter than its ends allow");
            for (int i = 1; i < route.xs().length; ++i) {
                final double step =
                        Math.hypot(
                                route.xs()[i] - route.xs()[i - 1],
                                route.zs()[i] - route.zs()[i - 1]);
                assertTrue(step <= 1.5, "Points too far apart: " + step);
            }
            final int span = World.CHUNK_SIZE;
            for (int i = span; i < route.beds().length; ++i) {
                final int rise = Math.abs(route.beds()[i] - route.beds()[i - span]);
                assertTrue(
                        rise <= Math.ceil(ROAD_GRADE * span) + 1,
                        "Climbs " + rise + " over " + span + " blocks");
            }
        }
        assertTrue(built > 0, "No road was built, so this tests nothing");
    }

    /**
     * Where a road's bed is near the ground, the chunk there has its surface under the bed and open
     * air over it, unless a structure stands there.
     */
    @Test
    void testRoadIsLaid() {
        final WorldGenerator generator = TestStructures.generator("roads");
        final Roads roads = generator.getStructures().roads();
        int checked = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            if (!route.built()) {
                continue;
            }
            for (int i = route.xs().length / 4; i < route.xs().length * 3 / 4; i += 97) {
                if (route.bridges()[i]
                        || Math.abs(route.beds()[i] - route.grounds()[i]) > Roads.FILL_LIMIT) {
                    continue;
                }
                final long x = Math.round(route.xs()[i]);
                final long z = Math.round(route.zs()[i]);
                if (Math.hypot(x - route.xs()[i], z - route.zs()[i]) > 0.5) {
                    continue;
                }
                final int bed = route.beds()[i];
                final String below = block(generator, x, bed - 1L, z).getName();
                if (below.startsWith("rds:") || "test:stone".equals(below)) {
                    continue;
                }
                assertTrue(
                        ROAD.equals(below) || EDGE.equals(below),
                        "Expected the road under the bed at "
                                + x
                                + " "
                                + bed
                                + " "
                                + z
                                + ", found "
                                + below);
                assertEquals(World.AIR, block(generator, x, bed, z), "The bed isn't open");
                ++checked;
            }
        }
        assertTrue(checked > 0, "No point was checked, so this tests nothing");
    }

    /** The same chunks along the roads come out the same in any order and on any threads. */
    @Test
    void testOrderAndThreadsDontMatter() throws Exception {
        final Roads layout = roads();
        final Set<ChunkPos> area = new LinkedHashSet<>();
        for (Roads.RoadKey key : keys(layout, ROAD_KIND)) {
            final Roads.Route route = layout.routeOf(key);
            if (!route.built()) {
                continue;
            }
            for (int i = 0; i < route.xs().length && area.size() < 120; i += 40) {
                area.add(
                        ChunkPos.containing(
                                Math.round(route.xs()[i]),
                                route.beds()[i],
                                Math.round(route.zs()[i])));
            }
        }
        assertFalse(area.isEmpty(), "No road chunks, so this tests nothing");
        final WorldGenerator first = TestStructures.generator("roads");
        final Map<ChunkPos, Long> forward = new HashMap<>();
        for (ChunkPos pos : area) {
            forward.put(pos, first.generate(pos).contentHash());
        }
        final List<ChunkPos> shuffled = new ArrayList<>(area);
        Collections.shuffle(shuffled, new Random(WorldgenFixtures.SEED));
        final WorldGenerator shared = TestStructures.generator("roads");
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            final Map<ChunkPos, Future<Long>> futures = new HashMap<>();
            for (ChunkPos pos : shuffled) {
                futures.put(pos, pool.submit(() -> shared.generate(pos).contentHash()));
            }
            final Map<ChunkPos, Long> threaded = new HashMap<>();
            for (Map.Entry<ChunkPos, Future<Long>> entry : futures.entrySet()) {
                threaded.put(entry.getKey(), entry.getValue().get());
            }
            assertEquals(forward, threaded);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Two layers work out the same routes, whichever roads are asked for first. */
    @Test
    void testRoutesDontDependOnOrder() {
        final Roads one = roads();
        final List<Roads.RoadKey> keys = keys(one, ROAD_KIND);
        final Roads other = roads();
        final List<Roads.RoadKey> reversed = new ArrayList<>(keys);
        Collections.reverse(reversed);
        for (Roads.RoadKey key : reversed) {
            other.routeOf(key);
        }
        for (Roads.RoadKey key : keys) {
            final Roads.Route a = one.routeOf(key);
            final Roads.Route b = other.routeOf(key);
            assertEquals(a.built(), b.built());
            if (a.built()) {
                assertArrayEquals(a.xs(), b.xs());
                assertArrayEquals(a.beds(), b.beds());
            }
        }
    }

    /** A kind of road that can't work is refused. */
    @Test
    void testBadKinds() {
        final Block block = new Block("test:road", null);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new RoadKind(
                                "test:bad",
                                List.of("a"),
                                RoadKind.Link.NEAREST,
                                List.of(),
                                100,
                                3,
                                block,
                                null,
                                block,
                                0.1,
                                null,
                                0,
                                0));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new RoadKind(
                                "test:bad",
                                List.of("a"),
                                RoadKind.Link.NEIGHBORS,
                                List.of(),
                                100,
                                3,
                                block,
                                null,
                                block,
                                0,
                                null,
                                0,
                                0));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new RoadKind(
                                "test:bad",
                                List.of(),
                                RoadKind.Link.NEIGHBORS,
                                List.of(),
                                100,
                                3,
                                block,
                                null,
                                block,
                                0.1,
                                null,
                                0,
                                0));
        assertThrows(
                IllegalArgumentException.class, () -> new RoadKind.Bridge(block, block, null, 0));
    }

    /**
     * The posts' set's index.
     *
     * @param roads The layer.
     * @return The index.
     */
    private static int posts(Roads roads) {
        return setIndex(roads, "rds:posts");
    }

    /**
     * A set's index in the layer's structures.
     *
     * @param roads The layer.
     * @param id The set's ID.
     * @return The index.
     */
    private static int setIndex(Roads roads, String id) {
        for (int s = 0; s < roads.structureSets().size(); ++s) {
            if (roads.structureSets().get(s).id().equals(id)) {
                return s;
            }
        }
        throw new IllegalStateException("No set " + id);
    }

    /**
     * The block at a position, generating its chunk.
     *
     * @param generator The generator.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private static Block block(WorldGenerator generator, long x, long y, long z) {
        final Chunk chunk = generator.generate(ChunkPos.containing(x, y, z));
        final int mask = World.CHUNK_SIZE - 1;
        return chunk.getBlock((int) x & mask, (int) y & mask, (int) z & mask);
    }
}
