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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
import java.util.stream.Stream;

/**
 * Tests for the roads between settlements, over the fixture's terrain. Every test makes its own
 * generator, so they can run at the same time.
 */
@Execution(ExecutionMode.CONCURRENT)
class TestRoads {

    /** The fixture's road surface. */
    private static final String ROAD = "test:road";

    /** The fixture's road edges. */
    private static final String EDGE = "test:edge";

    /** The fixture's bridge deck. */
    private static final String DECK = "test:deck";

    /** The block lining the fixture road's tunnels. */
    private static final String LINING = "test:lining";

    /** The block the fixture's stops are made of. */
    private static final String INN = "test:inn";

    /** How far above its template's bottom a stop's roof is. */
    private static final int INN_ROOF = 3;

    /** The fixture's stop that stands at bridges. */
    private static final String TOLL = "rds:toll";

    /** How far from a bridge a toll house's middle may be, in blocks. */
    private static final double TOLL_NEAR = 100;

    /** How wide a stop is that reaches past its road's earthworks, in blocks. */
    private static final int WIDE = 21;

    /** A spacing for stops, in blocks. */
    private static final int STOP_FAR = 300;

    /** How far from its road's bed a stop's middle may be, in blocks. */
    private static final double STOP_NEAR = 16;

    /** How near its ends a road may pass between its own settlement's houses, in blocks. */
    private static final double ENDS = 32;

    /**
     * How far from a road's end a stop there may be: 24 points in, two shifts of 32, and beside it.
     */
    private static final double END_NEAR = 100;

    /** The fixture road's tunnels' lights. */
    private static final String LAMP = "test:lamp";

    /**
     * How many points into a tunnel its mouth reaches, where the cutting meets the rock: further on
     * a diagonal, where the cutting's columns reach past the tunnel's first points.
     */
    private static final int MOUTH = 4;

    /** The fixture's road kind, joining neighboring posts. */
    private static final int ROAD_KIND = 0;

    /** The fixture's path kind, joining smaller places to the nearest post. */
    private static final int PATH_KIND = 1;

    /** How high the probe in the tests looks for the ground. */
    private static final int PROBE_TOP = 256;

    /** How low the probe in the tests looks for the ground. */
    private static final int PROBE_BOTTOM = -192;

    /** The widest water the tests' roads bridge, as the fixture road does. */
    private static final int SPAN = 64;

    /** How far from the goal a wall around it starts, past where a route may cross boxes. */
    private static final int WALL_IN = 64;

    /** How far from the goal the wall ends: thicker than the longest step a search takes. */
    private static final int WALL_OUT = 112;

    /** The fixture road's greatest grade. */
    private static final double ROAD_GRADE = 0.1;

    /** How far each way from the origin to look for roads, in blocks. */
    private static final long AREA = 1024;

    /** The middle of the waters mod's lake: x. */
    private static final long LAKE = 768;

    /** How far from its middle the lake is certainly water, in blocks. */
    private static final int LAKE_HALF = 18;

    /** The middle of the waters mod's puddle: x. */
    private static final long PUDDLE = 256;

    /** How far from its middle the puddle is certainly water, in blocks. */
    private static final int PUDDLE_HALF = 18;

    /** The middle of the scarp mod's slope: x. */
    private static final long SCARP = 738;

    /** How far from its middle the slope runs, in blocks. */
    private static final int SCARP_HALF = 30;

    /** How far the slope rises, in blocks. */
    private static final int SCARP_RISE = 30;

    /** The middle of the sea mod's sea: x. */
    private static final long SEA = 760;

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
        for (Roads.RoadKey key : roads.links().roadsFrom(-AREA, -AREA, AREA, AREA)) {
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
                final Roads.Site site = roads.links().site(posts(roads), cx, cz);
                if (site != null) {
                    sites.add(site);
                }
            }
        }
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Site a = roads.links().site(key.setA(), key.ax(), key.az());
            final Roads.Site b = roads.links().site(key.setB(), key.bx(), key.bz());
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
                            ? roads.links().site(key.setB(), key.bx(), key.bz())
                            : roads.links().site(key.setA(), key.ax(), key.az());
            final Roads.Site post =
                    postFirst
                            ? roads.links().site(key.setA(), key.ax(), key.az())
                            : roads.links().site(key.setB(), key.bx(), key.bz());
            assertTrue(post.set() == posts && small.set() != posts, "A path joins two of a kind");
            final double length = Math.hypot(post.x() - small.x(), post.z() - small.z());
            for (long cz = -6; cz <= 6; ++cz) {
                for (long cx = -6; cx <= 6; ++cx) {
                    final Roads.Site other = roads.links().site(posts, cx, cz);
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
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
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
                final String below = block(generator, chunks, x, bed - 1L, z).getName();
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
                assertEquals(World.AIR, block(generator, chunks, x, bed, z), "The bed isn't open");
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

    /**
     * A chunk a road crosses can be generated without the road, which routes nothing; once its
     * roads are prepared it comes out as if they had been there all along.
     */
    @Test
    void testChunksNeedNotWaitForRoads() throws Exception {
        final WorldGenerator reference = TestStructures.generator("roads");
        final Roads layout = reference.getStructures().roads();
        ChunkPos crossed = null;
        for (Roads.RoadKey key : keys(layout, ROAD_KIND)) {
            final Roads.Route route = layout.routeOf(key);
            for (int i = 0; route.built() && crossed == null && i < route.xs().length; i += 40) {
                final ChunkPos pos =
                        ChunkPos.containing(
                                Math.round(route.xs()[i]),
                                route.beds()[i],
                                Math.round(route.zs()[i]));
                if (reference.generate(pos).contentHash()
                        != reference.generateWithoutRoads(pos).contentHash()) {
                    crossed = pos;
                }
            }
        }
        assertNotNull(crossed, "No chunk a road changes, so this tests nothing");

        final WorldGenerator fresh = TestStructures.generator("roads");
        assertFalse(fresh.roadsReady(crossed), "No road was routed yet");
        assertEquals(
                reference.generateWithoutRoads(crossed).contentHash(),
                fresh.generateWithoutRoads(crossed).contentHash());
        assertFalse(fresh.roadsReady(crossed), "Generating without roads routed them");
        final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            fresh.prepareRoads(crossed, pool).get();
        } finally {
            pool.shutdownNow();
        }
        assertTrue(fresh.roadsReady(crossed));
        assertEquals(
                reference.generate(crossed).contentHash(), fresh.generate(crossed).contentHash());
    }

    /**
     * A goal walled in close around is given up on after looking at a few points backward from it,
     * rather than once the search has run out of corridor; the same ends without the wall are
     * joined.
     */
    @Test
    void testCutOffGoalIsGivenUpQuickly() {
        final WorldGenerator generator = TestStructures.generator("roads");
        final WorldType type = generator.getWorldType();
        final Roads layout = generator.getStructures().roads();
        Roads.Route built = null;
        for (Roads.RoadKey key : keys(layout, ROAD_KIND)) {
            final Roads.Route route = layout.routeOf(key);
            if (route.built()) {
                built = route;
                break;
            }
        }
        assertNotNull(built, "No road is built, so this tests nothing");
        final int last = built.xs().length - 1;
        final long[] from = {Math.round(built.xs()[0]), Math.round(built.zs()[0])};
        final long[] to = {Math.round(built.xs()[last]), Math.round(built.zs()[last])};
        final Footprint corridor =
                Footprint.area(
                        Math.min(from[0], to[0]) - AREA,
                        Math.min(from[1], to[1]) - AREA,
                        Math.max(from[0], to[0]) + AREA,
                        Math.max(from[1], to[1]) + AREA);
        final TerrainProbe probe =
                new TerrainProbe(type.density(), type.fluids(), PROBE_TOP, PROBE_BOTTOM);
        final RoadRouter.Result open =
                new RoadRouter(
                                probe,
                                from,
                                to,
                                corridor,
                                RoadRouter.Obstacles.NONE,
                                ROAD_GRADE,
                                false,
                                SPAN)
                        .route();
        assertNotNull(open.points(), "Without the wall the ends are joined: " + open.reason());

        // A square ring around the goal, thicker than the longest step
        final List<Footprint> wall =
                List.of(
                        Footprint.area(
                                to[0] - WALL_OUT,
                                to[1] - WALL_OUT,
                                to[0] + WALL_OUT,
                                to[1] - WALL_IN),
                        Footprint.area(
                                to[0] - WALL_OUT,
                                to[1] + WALL_IN,
                                to[0] + WALL_OUT,
                                to[1] + WALL_OUT),
                        Footprint.area(
                                to[0] - WALL_OUT,
                                to[1] - WALL_IN,
                                to[0] - WALL_IN,
                                to[1] + WALL_IN),
                        Footprint.area(
                                to[0] + WALL_IN,
                                to[1] - WALL_IN,
                                to[0] + WALL_OUT,
                                to[1] + WALL_IN));
        final RoadRouter.Result walled =
                new RoadRouter(
                                probe,
                                from,
                                to,
                                corridor,
                                RoadRouter.Obstacles.of(wall),
                                ROAD_GRADE,
                                false,
                                SPAN)
                        .route();
        assertEquals(RoadRouter.NO_WAY, walled.reason());
        assertTrue(
                walled.visits() <= RoadRouter.CUT_OFF_VISITS,
                "Looked at " + walled.visits() + " points");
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

    /**
     * Points deeper than a cutting goes are tunnel; short gaps between runs are closed, but not
     * across a bridge, and short runs stay cuttings.
     */
    @Test
    void testTunnelRuns() {
        final int n = 100;
        final int[] beds = new int[n];
        final double[] ground = new double[n];
        final boolean[] bridges = new boolean[n];
        final int deep = Roads.CUT_LIMIT + 1;
        // A run, a short gap, a run; then a bridge between two runs; then a short run
        for (int i = 10; i < 30; ++i) {
            ground[i] = deep;
        }
        for (int i = 30 + RoadBeds.TUNNEL_JOIN - 1; i < 50; ++i) {
            ground[i] = deep;
        }
        for (int i = 50 + RoadBeds.TUNNEL_JOIN;
                i < 50 + RoadBeds.TUNNEL_JOIN + RoadBeds.TUNNEL_MIN;
                ++i) {
            ground[i] = deep;
        }
        bridges[51] = true;
        for (int i = 90; i < 90 + RoadBeds.TUNNEL_MIN - 1; ++i) {
            ground[i] = deep;
        }
        final boolean[] tunnels = RoadBeds.tunnels(beds, ground, bridges);
        for (int i = 10; i < 50; ++i) {
            assertTrue(tunnels[i], "The gap before " + i + " should be closed");
        }
        assertFalse(tunnels[51], "A bridge isn't a tunnel");
        assertFalse(tunnels[55], "A gap with a bridge in it isn't closed");
        assertTrue(tunnels[50 + RoadBeds.TUNNEL_JOIN], "A run as long as the least is a tunnel");
        assertFalse(tunnels[90], "A short run stays a cutting");
        assertFalse(tunnels[5], "Shallow ground isn't a tunnel");
    }

    /**
     * Through a ridge, the road runs in a lined tunnel: the surface under the bed, open air over
     * it, a ceiling of lining over that and walls of lining beside it, with lights hung on the
     * walls facing them.
     */
    @Test
    void testTunnelIsLaid() {
        final WorldGenerator generator = TestStructures.generator("roads", "tunnels");
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        final Roads roads = generator.getStructures().roads();
        final double half = 3 / 2.0;
        int checked = 0;
        int lights = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            if (!route.built()) {
                continue;
            }
            // Not at the mouths, where the cuttings meet the rock
            for (int i = MOUTH; i < route.xs().length - MOUTH; ++i) {
                if (!route.tunnels()[i - MOUTH] || !route.tunnels()[i + MOUTH]) {
                    continue;
                }
                final long x = Math.round(route.xs()[i]);
                final long z = Math.round(route.zs()[i]);
                final int bed = route.beds()[i];
                final String below = block(generator, chunks, x, bed - 1L, z).getName();
                assertTrue(
                        ROAD.equals(below) || EDGE.equals(below),
                        "Expected the road under the tunnel's bed at " + x + " " + bed + " " + z);
                for (int y = bed; y < bed + Roads.HEADROOM; ++y) {
                    final Block inside = block(generator, chunks, x, y, z);
                    assertTrue(
                            World.AIR.equals(inside) || LAMP.equals(inside.getName()),
                            "The tunnel isn't open at " + x + " " + y + " " + z);
                }
                assertEquals(
                        LINING,
                        block(generator, chunks, x, (long) bed + Roads.HEADROOM, z).getName(),
                        "No ceiling at " + x + " " + z);
                ++checked;
                // Look across for the walls and any light
                final double dx = route.xs()[i + 1] - route.xs()[i - 1];
                final double dz = route.zs()[i + 1] - route.zs()[i - 1];
                final boolean acrossX = Math.abs(dz) > Math.abs(dx);
                for (int side = -1; side <= 1; side += 2) {
                    boolean wall = false;
                    for (int k = 1; k <= (int) half + 4 && !wall; ++k) {
                        final long wx = acrossX ? x + side * k : x;
                        final long wz = acrossX ? z : z + side * k;
                        wall = LINING.equals(block(generator, chunks, wx, bed, wz).getName());
                        final Block light =
                                block(
                                        generator,
                                        chunks,
                                        wx,
                                        (long) bed + RoadLayer.LIGHT_HEIGHT,
                                        wz);
                        if (LAMP.equals(light.getName())) {
                            assertEquals(
                                    LINING,
                                    block(
                                                    generator,
                                                    chunks,
                                                    acrossX ? wx + side : wx,
                                                    (long) bed + RoadLayer.LIGHT_HEIGHT,
                                                    acrossX ? wz : wz + side)
                                            .getName(),
                                    "A light should hang on the wall at " + wx + " " + wz);
                            ++lights;
                        }
                    }
                    assertTrue(wall, "No wall beside the tunnel at " + x + " " + bed + " " + z);
                }
            }
        }
        assertTrue(checked > 0, "No tunnel was checked, so this tests nothing");
        assertTrue(lights > 0, "No light hangs in any tunnel");
    }

    /**
     * Roads go around other structures: away from their ends, no bed point is inside a piece of the
     * fixture's huts, which stand every 48 blocks.
     */
    @Test
    void testRoadsKeepOutOfStructures() {
        final WorldGenerator generator = TestStructures.generator("roads", "structures");
        final Structures structures = generator.getStructures();
        final Roads roads = structures.roads();
        int checked = 0;
        int routes = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            if (!route.built()) {
                continue;
            }
            ++routes;
            final int n = route.xs().length;
            for (int i = 0; i < n; ++i) {
                final double x = route.xs()[i];
                final double z = route.zs()[i];
                if (Math.hypot(x - route.xs()[0], z - route.zs()[0]) <= ENDS
                        || Math.hypot(x - route.xs()[n - 1], z - route.zs()[n - 1]) <= ENDS) {
                    continue;
                }
                final long bx = Math.round(x);
                final long bz = Math.round(z);
                for (Footprint piece :
                        structures.pieceBounds(new Footprint(bx, 0, bz, bx, 0, bz))) {
                    assertFalse(
                            bx >= piece.minX()
                                    && bx <= piece.maxX()
                                    && bz >= piece.minZ()
                                    && bz <= piece.maxZ(),
                            "The road runs through a piece at " + bx + " " + bz);
                }
                ++checked;
            }
        }
        assertTrue(routes > 0, "No road was built among the huts, so this tests nothing");
        assertTrue(checked > 0, "No point was checked, so this tests nothing");
    }

    /**
     * Stops stand beside their road: none on its bed, each within a few blocks of it, no more of
     * them than its length allows, and their blocks are in the world.
     */
    @Test
    void testRoadStops() {
        final WorldGenerator generator = TestStructures.generator("roads");
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        final Roads roads = generator.getStructures().roads();
        final RoadKind.Stops wanted = roads.kinds().get(ROAD_KIND).stops();
        assertNotNull(wanted, "The fixture's roads have stops");
        int count = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            final List<Structures.Placement> stops = roads.stopsOf(key);
            if (!route.built()) {
                assertTrue(stops.isEmpty(), "A road that isn't built has no stops");
                continue;
            }
            assertTrue(
                    stops.size() <= Math.ceil(route.length() / wanted.minSpacing()),
                    "More stops than the road's length allows");
            for (Structures.Placement stop : stops) {
                final Structures.Instance piece = stop.instance();
                final Footprint keep = piece.footprint();
                final long midX = piece.x() + piece.sizeX() / 2;
                final long midZ = piece.z() + piece.sizeZ() / 2;
                double nearest = Double.MAX_VALUE;
                for (int i = 0; i < route.xs().length; ++i) {
                    final long x = Math.round(route.xs()[i]);
                    final long z = Math.round(route.zs()[i]);
                    assertFalse(
                            x >= keep.minX()
                                    && x <= keep.maxX()
                                    && z >= keep.minZ()
                                    && z <= keep.maxZ(),
                            "A stop stands on its road at " + x + " " + z);
                    nearest = Math.min(nearest, Math.hypot(x - midX, z - midZ));
                }
                assertTrue(
                        nearest <= STOP_NEAR,
                        "A stop at " + midX + " " + midZ + " is " + nearest + " from its road");
                assertEquals(
                        INN,
                        block(generator, chunks, midX, piece.y() + INN_ROOF, midZ).getName(),
                        "The stop's roof isn't in the world at " + midX + " " + midZ);
                ++count;
            }
        }
        assertTrue(count > 0, "No road has a stop, so this tests nothing");
    }

    /**
     * A stop is known of in every chunk it and its clearing reach, including those that none of its
     * road's own earthworks do.
     */
    @Test
    void testStopsPastTheirRoad(@TempDir Path folder) throws IOException {
        // The roads mod, but its inns are wider than a road's earthworks
        final Path roadsMod = TestStructures.mod("roads");
        final Path data = folder.resolve("Rds").resolve(roadsMod.getFileName().toString());
        try (Stream<Path> files = Files.walk(roadsMod)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                final Path copy = data.resolve(roadsMod.relativize(file).toString());
                Files.createDirectories(copy.getParent());
                Files.copy(file, copy);
            }
        }
        final String row = '"' + "#".repeat(WIDE) + '"';
        final String layer = "{rows:[T;" + String.join(",", Collections.nCopies(WIDE, row)) + "]}";
        Files.writeString(
                data.resolve("worldgen/template/inn.kvt"),
                "{ground:1, palette:[N;{key:\"#\", block:\""
                        + INN
                        + "\"}], layers:[N;"
                        + String.join(",", Collections.nCopies(4, layer))
                        + "]}");
        // They stand on rougher ground than narrow ones need to
        for (String name : List.of("inn", "toll")) {
            final Path structure = data.resolve("worldgen/structure/" + name + ".kvt");
            Files.writeString(
                    structure, Files.readString(structure).replace("max_step:3", "max_step:16"));
        }
        final Roads roads =
                TestStructures.generator(List.of(WorldgenFixtures.folder(), data))
                        .getStructures()
                        .roads();
        int past = 0;
        for (int kind : new int[] {ROAD_KIND, PATH_KIND}) {
            for (Roads.RoadKey key : keys(roads, kind)) {
                final Footprint road = roads.routeOf(key).bounds();
                for (Structures.Placement stop : roads.stopsOf(key)) {
                    final Footprint box = stop.footprint();
                    for (long[] at :
                            new long[][] {
                                {box.minX(), box.minZ()},
                                {box.minX(), box.maxZ()},
                                {box.maxX(), box.minZ()},
                                {box.maxX(), box.maxZ()}
                            }) {
                        final ChunkPos pos = ChunkPos.containing(at[0], box.minY(), at[1]);
                        final List<Footprint> found = new ArrayList<>();
                        roads.footprints(pos, found);
                        assertTrue(found.contains(box), "The stop's clearing is lost at " + pos);
                        if (!road.reaches(pos)) {
                            ++past;
                        }
                    }
                }
            }
        }
        assertTrue(past > 0, "No stop reaches past its road's chunks, so this tests nothing");
    }

    /** Stops at a road's ends stand near its first and last points, at most one each. */
    @Test
    void testStopsAtEnds() {
        final Roads roads = roads();
        int count = 0;
        for (Roads.RoadKey key : keys(roads, PATH_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            final List<Structures.Placement> stops = roads.stopsOf(key);
            assertTrue(stops.size() <= 2, "More stops than ends");
            for (Structures.Placement stop : stops) {
                final Structures.Instance piece = stop.instance();
                final long midX = piece.x() + piece.sizeX() / 2;
                final long midZ = piece.z() + piece.sizeZ() / 2;
                final int last = route.xs().length - 1;
                final double nearest =
                        Math.min(
                                Math.hypot(route.xs()[0] - midX, route.zs()[0] - midZ),
                                Math.hypot(route.xs()[last] - midX, route.zs()[last] - midZ));
                assertTrue(nearest <= END_NEAR, "A stop " + nearest + " from its road's ends");
                ++count;
            }
        }
        assertTrue(count > 0, "No path has a stop at an end, so this tests nothing");
    }

    /** A stop that stands at bridges is beside a bridge's end. */
    @Test
    void testTollHousesAtBridges() {
        final Roads roads = roads();
        int tolls = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            for (Structures.Placement stop : roads.stopsOf(key)) {
                if (!TOLL.equals(stop.structure().id())) {
                    continue;
                }
                final Structures.Instance piece = stop.instance();
                final long midX = piece.x() + piece.sizeX() / 2;
                final long midZ = piece.z() + piece.sizeZ() / 2;
                double nearest = Double.MAX_VALUE;
                for (int i = 0; i < route.xs().length; ++i) {
                    if (route.bridges()[i]) {
                        nearest =
                                Math.min(
                                        nearest,
                                        Math.hypot(route.xs()[i] - midX, route.zs()[i] - midZ));
                    }
                }
                assertTrue(
                        nearest <= TOLL_NEAR,
                        "A toll house at "
                                + midX
                                + " "
                                + midZ
                                + " is "
                                + nearest
                                + " from a bridge");
                ++tolls;
            }
        }
        assertTrue(tolls > 0, "No toll house stands at a bridge, so this tests nothing");
    }

    /**
     * The built roads crossing a line along z, over the roads mod and one that changes the ground.
     *
     * @param generator The generator.
     * @param x The line's x.
     * @return The routes, which cross it.
     */
    private static List<Roads.Route> crossing(WorldGenerator generator, long x) {
        final Roads roads = generator.getStructures().roads();
        final List<Roads.Route> out = new ArrayList<>();
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Route route = roads.routeOf(key);
            if (route.built() && (route.xs()[0] < x) != (route.xs()[route.xs().length - 1] < x)) {
                out.add(route);
            }
        }
        return out;
    }

    /** A lake too deep to ford is bridged from shore to shore, its deck over the water. */
    @Test
    void testLakeIsBridged() {
        final WorldGenerator generator = TestStructures.generator("roads", "waters");
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        final List<Roads.Route> routes = crossing(generator, LAKE);
        assertFalse(routes.isEmpty(), "No road crosses the lake, so this tests nothing");
        for (Roads.Route route : routes) {
            for (int i = 0; i < route.xs().length; ++i) {
                if (Math.abs(route.xs()[i] - LAKE) > LAKE_HALF) {
                    continue;
                }
                assertTrue(route.bridges()[i], "Not a bridge at " + route.xs()[i]);
                assertTrue(route.beds()[i] > 0, "The deck is under the water");
                if (Math.abs(route.xs()[i] - LAKE) < 1) {
                    final Block deck =
                            block(
                                    generator,
                                    chunks,
                                    Math.round(route.xs()[i]),
                                    route.beds()[i] - 1L,
                                    Math.round(route.zs()[i]));
                    assertEquals(DECK, deck.getName());
                }
            }
        }
    }

    /** A puddle a block deep is forded: no bridge, the road's bed on its floor or just over it. */
    @Test
    void testPuddleIsForded() {
        final List<Roads.Route> routes =
                crossing(TestStructures.generator("roads", "waters"), PUDDLE);
        assertFalse(routes.isEmpty(), "No road crosses the puddle, so this tests nothing");
        for (Roads.Route route : routes) {
            for (int i = 0; i < route.xs().length; ++i) {
                if (Math.abs(route.xs()[i] - PUDDLE) <= PUDDLE_HALF) {
                    assertFalse(route.bridges()[i], "A bridge over a puddle");
                    assertTrue(
                            Math.abs(route.beds()[i]) <= 2,
                            "The bed is at " + route.beds()[i] + " over the puddle");
                }
            }
        }
    }

    /**
     * A road up a slope far steeper than its grade folds back and forth up it: on the slope it is
     * about as long as the climb needs, and it keeps its grade.
     */
    @Test
    void testSteepSlopeGetsSwitchbacks() {
        final List<Roads.Route> routes =
                crossing(TestStructures.generator("roads", "scarp"), SCARP);
        assertFalse(routes.isEmpty(), "No road climbs the slope, so this tests nothing");
        for (Roads.Route route : routes) {
            int first = -1;
            int last = -1;
            int turns = 0;
            double way = 0;
            for (int i = 1; i < route.xs().length; ++i) {
                if (Math.abs(route.xs()[i] - SCARP) > SCARP_HALF) {
                    continue;
                }
                if (first < 0) {
                    first = i;
                }
                last = i;
                final double dz = route.zs()[i] - route.zs()[i - 1];
                // Which way along the slope it runs, where it clearly does
                if (Math.abs(dz) > 0.5 && Math.signum(dz) != way) {
                    turns += way == 0 ? 0 : 1;
                    way = Math.signum(dz);
                }
            }
            assertTrue(last - first > SCARP_RISE / ROAD_GRADE * 0.75, "Too short for the climb");
            assertTrue(turns >= 1, "It never turns back");
            final int span = World.CHUNK_SIZE;
            for (int i = first + span; i <= last; ++i) {
                final int rise = Math.abs(route.beds()[i] - route.beds()[i - span]);
                assertTrue(rise <= Math.ceil(ROAD_GRADE * span) + 1, "Climbs " + rise);
            }
        }
    }

    /** Two sites with a sea between them aren't joined, and the road says why. */
    @Test
    void testSeaLeavesSitesUnjoined() {
        final Roads roads = TestStructures.generator("roads", "sea").getStructures().roads();
        int cut = 0;
        for (Roads.RoadKey key : keys(roads, ROAD_KIND)) {
            final Roads.Site a = roads.links().site(key.setA(), key.ax(), key.az());
            final Roads.Site b = roads.links().site(key.setB(), key.bx(), key.bz());
            final Roads.Route route = roads.routeOf(key);
            if ((a.x() < SEA) == (b.x() < SEA)) {
                continue;
            }
            assertFalse(route.built(), "A road crosses the sea");
            assertEquals(RoadRouter.NO_WAY, route.reason());
            ++cut;
        }
        assertTrue(cut > 0, "No sites have the sea between them, so this tests nothing");
        assertTrue(
                keys(roads, ROAD_KIND).stream().anyMatch(key -> roads.routeOf(key).built()),
                "Roads on one shore are still built");
    }

    /** Every road's stops are the same whichever roads are worked out first. */
    @Test
    void testStopsAgree() {
        final Roads forward = roads();
        final Roads backward = roads();
        final List<Roads.RoadKey> keys = keys(forward, ROAD_KIND);
        final Map<Roads.RoadKey, List<String>> first = new HashMap<>();
        for (Roads.RoadKey key : keys) {
            first.put(key, describe(forward.stopsOf(key)));
        }
        for (Roads.RoadKey key : keys.reversed()) {
            assertEquals(first.get(key), describe(backward.stopsOf(key)), "Stops differ");
        }
    }

    /**
     * Where some stops are and what they are, to compare.
     *
     * @param stops The stops.
     * @return One line each.
     */
    private static List<String> describe(List<Structures.Placement> stops) {
        final List<String> out = new ArrayList<>();
        for (Structures.Placement stop : stops) {
            final Structures.Instance piece = stop.instance();
            out.add(
                    stop.structure().id()
                            + " "
                            + piece.x()
                            + " "
                            + piece.y()
                            + " "
                            + piece.z()
                            + " "
                            + piece.turns());
        }
        return out;
    }

    /** A kind of road that can't work is refused. */
    @Test
    void testBadKinds() {
        final Block block = new Block("test:road", null);
        final List<Structure> inns = roads().kinds().get(ROAD_KIND).stops().structures();
        final double[] one = {1};
        final List<RoadKind.Place> anywhere = List.of(RoadKind.Place.ANYWHERE);
        assertThrows(
                IllegalArgumentException.class,
                () -> new RoadKind.Stops(List.of(), new double[0], List.of(), 1, 2),
                "Stops need something to stand there");
        assertThrows(
                IllegalArgumentException.class,
                () -> new RoadKind.Stops(inns, one, anywhere, STOP_FAR, STOP_FAR / 2),
                "Stops' spacing must be lowest first");
        assertThrows(
                IllegalArgumentException.class,
                () -> new RoadKind.Stops(inns, one, anywhere, 0, STOP_FAR),
                "Stops' spacing must be at least 1");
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
                                null,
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
                                null,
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
                                null,
                                null,
                                0,
                                0));
        assertThrows(
                IllegalArgumentException.class, () -> new RoadKind.Bridge(block, block, null, 0));
        assertThrows(IllegalArgumentException.class, () -> new RoadKind.Tunnel(block, block, 0));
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
     * The block at a position, generating its chunk the first time.
     *
     * @param generator The generator.
     * @param chunks The chunks generated so far.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private static Block block(
            WorldGenerator generator, Map<ChunkPos, Chunk> chunks, long x, long y, long z) {
        final Chunk chunk =
                chunks.computeIfAbsent(ChunkPos.containing(x, y, z), generator::generate);
        final int mask = World.CHUNK_SIZE - 1;
        return chunk.getBlock((int) x & mask, (int) y & mask, (int) z & mask);
    }
}
