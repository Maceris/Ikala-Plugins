package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * The scenario runs: stored start and goal pairs on generated fixture terrain, searched over the
 * levels and checked against their stored cheapest costs, with a report of path quality, places
 * expanded, query times, rebuild time per edit and memory per chunk. Slow, so only {@code slowTest}
 * runs it.
 *
 * <p>When moves or costs change, the stored costs go stale and the run fails; write fresh pairs
 * with {@code slowTest --tests '*TestScenarios*' -Dnav.scenarios.write=<file>} and copy the file
 * over {@code nav/scenarios.txt} in the test resources.
 */
@Tag("slow")
class TestScenarios {

    /** The profile searched with. */
    static final MovementProfile PROFILE = MovementProfile.PLAYER;

    /** Names the file fresh pairs are written to, when set. */
    private static final String WRITE_PROPERTY = "nav.scenarios.write";

    /** The worlds written: seed, then chunks along x and z. */
    private static final long[][] WORLDS = {{7, 14}, {11, 14}};

    /** How many pairs each world gets. */
    private static final int PAIRS = 60;

    /** How many edits are timed per world. */
    private static final int EDITS = 100;

    /** The most pieces a trip may take. */
    private static final int MAX_PIECES = 80;

    /** How much dearer than the cheapest path the paths may be on average, before smoothing. */
    private static final double MEAN_RATIO = 1.05;

    /** The fixture's water. */
    private static final String WATER = "test:water";

    /** The fixture's blocks as navigation sees them: all full but water. */
    private static final NavBlocks BLOCKS =
            NavBlocks.of(Map.of(WATER, BlockShape.EMPTY), Map.of(WATER, Medium.FLUID));

    /** A block placed by edits. */
    private static final Block STONE = new Block("test:stone", null);

    /** Milliseconds per nanosecond. */
    private static final double MS = 1e-6;

    /** Run the stored scenarios, or write fresh ones if asked. */
    @Test
    void testScenarios() throws IOException {
        final String write = System.getProperty(WRITE_PROPERTY);
        if (write != null) {
            final List<NavScenarios.Scenario> fresh = new ArrayList<>();
            for (long[] world : WORLDS) {
                final int side = (int) world[1];
                final Navigation navigation = navigation(NavScenarios.world(world[0], side));
                final List<Long> places =
                        TestHierarchy.places(navigation, NavScenarios.middle(side));
                fresh.add(
                        new NavScenarios.Scenario(
                                world[0],
                                side,
                                NavScenarios.pick(navigation, places, world[0], PAIRS)));
            }
            NavScenarios.write(Path.of(write), fresh);
            System.out.println("Wrote scenarios to " + write);
            return;
        }
        for (NavScenarios.Scenario scenario : NavScenarios.read()) {
            run(scenario);
        }
    }

    /**
     * Navigation over a world, every build run at once.
     *
     * @param world The chunks.
     * @return The navigation.
     */
    private static Navigation navigation(Map<ChunkPos, Chunk> world) {
        final Navigation navigation = new Navigation(BLOCKS, Runnable::run, Runnable::run);
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
        return navigation;
    }

    /**
     * Run one world's pairs and report.
     *
     * @param scenario The world and pairs.
     */
    private static void run(NavScenarios.Scenario scenario) {
        final Map<ChunkPos, Chunk> world = NavScenarios.world(scenario.seed(), scenario.side());
        final Navigation navigation = navigation(world);
        final NavView view = navigation.view();
        final Hierarchy hierarchy = navigation.hierarchy(PROFILE);
        final String name = "seed " + scenario.seed();

        // The stored costs still hold, and plain A* is the baseline
        final List<Long> plainTimes = new ArrayList<>();
        long plainExpanded = 0;
        for (NavScenarios.Pair pair : scenario.pairs()) {
            final long t0 = System.nanoTime();
            final NavPath best =
                    PathSearch.search(view, PROFILE, pair.start(), pair.goal(), Integer.MAX_VALUE);
            plainTimes.add(System.nanoTime() - t0);
            plainExpanded += best.expanded();
            assertEquals(
                    pair.optimal(),
                    best.reached() ? best.cost() : NavScenarios.UNREACHABLE,
                    name + ": stale stored cost, write the scenarios again (see the class docs)");
        }

        // Cold: every group built as searches need it; then warm
        final Pass cold = pass(scenario, hierarchy, view);
        final Pass warm = pass(scenario, hierarchy, view);
        assertTrue(warm.ratio() <= MEAN_RATIO, name + ": mean ratio " + warm.ratio());

        // How much of a piece's time is the search over groups
        long chainNanos = 0;
        for (NavScenarios.Pair pair : scenario.pairs()) {
            final long t0 = System.nanoTime();
            LevelSearch.chain(
                    hierarchy,
                    PROFILE,
                    pair.start(),
                    pair.goal(),
                    LevelSearch.NEAR,
                    LevelSearch.CHAIN_LIMIT);
            chainNanos += System.nanoTime() - t0;
        }

        final List<Long> reachTimes = new ArrayList<>();
        final Reach reach = Reach.of(PROFILE);
        for (NavScenarios.Pair pair : scenario.pairs()) {
            final long t0 = System.nanoTime();
            final Hierarchy.Answer answer =
                    hierarchy.reachable(reach, pair.start(), pair.goal(), Hierarchy.DEFAULT_LIMIT);
            reachTimes.add(System.nanoTime() - t0);
            assertEquals(
                    pair.optimal() != NavScenarios.UNREACHABLE, answer == Hierarchy.Answer.YES);
        }

        // Memory, with every chunk's groups built
        final List<ChunkPos> middle = NavScenarios.middle(scenario.side());
        long navBytes = 0;
        for (ChunkPos pos : middle) {
            navBytes += navigation.chunk(pos).orElseThrow().bytes();
            hierarchy.groups(pos);
        }
        final long groupBytes = hierarchy.bytes();

        final List<Long> editTimes = edits(scenario, world, navigation, hierarchy);

        System.out.printf(
                Locale.ROOT,
                "%s, %d blocks across: %d pairs, %d unreachable%n"
                        + "  paths: mean %.4f of optimal (worst %.4f), %.4f smoothed;"
                        + " %.1f pieces a trip%n"
                        + "  places expanded: %d over levels, %d by plain A*%n"
                        + "  piece query: cold p50 %.2f p99 %.2f ms, warm p50 %.2f p99 %.2f ms;"
                        + " plain A* p50 %.2f p99 %.2f ms%n"
                        + "  the search over groups is %.0f%% of a warm piece's time%n"
                        + "  reachability: p50 %.4f p99 %.4f ms%n"
                        + "  edit: p50 %.2f p99 %.2f ms for nav chunks and the class's groups%n"
                        + "  memory per chunk: nav chunk %.1f KB, one class's groups %.1f KB%n",
                name,
                (scenario.side() - 2) * World.CHUNK_SIZE,
                scenario.pairs().size(),
                scenario.pairs().stream()
                        .filter(pair -> pair.optimal() == NavScenarios.UNREACHABLE)
                        .count(),
                warm.ratio(),
                warm.worst(),
                warm.smoothed(),
                warm.pieces(),
                warm.expanded(),
                plainExpanded,
                percentile(cold.times(), 50),
                percentile(cold.times(), 99),
                percentile(warm.times(), 50),
                percentile(warm.times(), 99),
                percentile(plainTimes, 50),
                percentile(plainTimes, 99),
                100.0 * chainNanos / warm.trips().stream().mapToLong(Long::longValue).sum(),
                percentile(reachTimes, 50),
                percentile(reachTimes, 99),
                percentile(editTimes, 50),
                percentile(editTimes, 99),
                navBytes / 1024.0 / middle.size(),
                groupBytes / 1024.0 / middle.size());
    }

    /**
     * What a pass over every pair found.
     *
     * @param ratio The mean cost over the cheapest, for pairs that can be reached.
     * @param worst The worst ratio.
     * @param smoothed The mean ratio after smoothing.
     * @param pieces Pieces per trip.
     * @param expanded Places expanded by level 0 searches.
     * @param times Each piece's query time, in nanoseconds.
     * @param trips Each trip's first-piece query time, in nanoseconds.
     */
    private record Pass(
            double ratio,
            double worst,
            double smoothed,
            double pieces,
            long expanded,
            List<Long> times,
            List<Long> trips) {}

    /**
     * Follow every pair's trip piece by piece.
     *
     * @param scenario The pairs.
     * @param hierarchy The groups.
     * @param view The world.
     * @return What it found.
     */
    private static Pass pass(NavScenarios.Scenario scenario, Hierarchy hierarchy, NavView view) {
        double ratios = 0;
        double smoothRatios = 0;
        double worst = 1;
        int found = 0;
        int pieces = 0;
        long expanded = 0;
        final List<Long> times = new ArrayList<>();
        final List<Long> trips = new ArrayList<>();
        for (NavScenarios.Pair pair : scenario.pairs()) {
            long at = pair.start();
            long cost = 0;
            long smoothCost = 0;
            boolean reached = false;
            for (int piece = 0; piece < MAX_PIECES; ++piece) {
                final long t0 = System.nanoTime();
                final NavPath path =
                        LevelSearch.next(
                                hierarchy,
                                view,
                                PROFILE,
                                at,
                                pair.goal(),
                                LevelSearch.NEAR,
                                PathSearch.DEFAULT_LIMIT);
                final long took = System.nanoTime() - t0;
                times.add(took);
                if (piece == 0) {
                    trips.add(took);
                }
                ++pieces;
                expanded += path.expanded();
                cost += path.cost();
                smoothCost += PathSmoother.smooth(view, PROFILE, path).cost();
                if (path.reached() || !path.onTheWay()) {
                    reached = path.reached();
                    break;
                }
                at = path.moves().getLast().place();
            }
            assertEquals(
                    pair.optimal() != NavScenarios.UNREACHABLE,
                    reached,
                    NavView.unpackX(pair.start()) + " to " + NavView.unpackX(pair.goal()));
            if (!reached) {
                continue;
            }
            assertTrue(cost >= pair.optimal(), cost + " < " + pair.optimal());
            final double ratio = (double) cost / pair.optimal();
            ratios += ratio;
            smoothRatios += (double) smoothCost / pair.optimal();
            worst = Math.max(worst, ratio);
            ++found;
        }
        return new Pass(
                ratios / found,
                worst,
                smoothRatios / found,
                (double) pieces / scenario.pairs().size(),
                expanded,
                times,
                trips);
    }

    /**
     * Time seeded edits: a block placed where a body stands, the nav chunks around rebuilt, and the
     * class's groups and boxes over them built again.
     *
     * @param scenario The world.
     * @param world The chunks, changed by the edits.
     * @param navigation The navigation.
     * @param hierarchy The groups.
     * @return Each edit's time, in nanoseconds.
     */
    private static List<Long> edits(
            NavScenarios.Scenario scenario,
            Map<ChunkPos, Chunk> world,
            Navigation navigation,
            Hierarchy hierarchy) {
        final List<Long> places =
                TestHierarchy.places(navigation, NavScenarios.middle(scenario.side()));
        final Random random = new Random(scenario.seed());
        final List<Long> times = new ArrayList<>();
        for (int edit = 0; edit < EDITS; ++edit) {
            final long place = places.get(random.nextInt(places.size()));
            final int x = NavView.unpackX(place);
            final int y = NavView.unpackY(place);
            final int z = NavView.unpackZ(place);
            final ChunkPos pos = ChunkPos.containing(x, y, z);
            final Chunk chunk = world.get(pos).copy();
            chunk.setBlock(
                    Math.floorMod(x, World.CHUNK_SIZE),
                    Math.floorMod(y, World.CHUNK_SIZE),
                    Math.floorMod(z, World.CHUNK_SIZE),
                    STONE);
            world.put(pos, chunk);
            final long t0 = System.nanoTime();
            navigation.blocksChanged(Map.of(pos, chunk.copy()), List.of(new int[] {x, y, z}));
            for (int dy = -1; dy <= 1; ++dy) {
                for (int dz = -1; dz <= 1; ++dz) {
                    for (int dx = -1; dx <= 1; ++dx) {
                        final ChunkPos near =
                                new ChunkPos(pos.x() + dx, pos.y() + dy, pos.z() + dz);
                        if (hierarchy.groups(near).isEmpty()) {
                            continue;
                        }
                        for (int level = GroupRef.CHUNK_LEVEL + 1;
                                level <= hierarchy.top();
                                ++level) {
                            final int shift = level - GroupRef.CHUNK_LEVEL;
                            hierarchy.upper(
                                    level, near.x() >> shift, near.y() >> shift, near.z() >> shift);
                        }
                    }
                }
            }
            times.add(System.nanoTime() - t0);
        }
        return times;
    }

    /**
     * A percentile of some times.
     *
     * @param times The times, in nanoseconds.
     * @param percent Which percentile.
     * @return It, in milliseconds.
     */
    private static double percentile(List<Long> times, int percent) {
        final List<Long> sorted = new ArrayList<>(times);
        Collections.sort(sorted);
        return sorted.get(Math.min(sorted.size() - 1, sorted.size() * percent / 100)) * MS;
    }
}
