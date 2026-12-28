package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.gen.density.Box;
import com.ikalagaming.factory.world.gen.density.DensityNode;
import com.ikalagaming.factory.world.gen.density.EvalCache;
import com.ikalagaming.factory.world.gen.density.Interval;

import lombok.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for the road search over a terrain made for them: a plain with a moat around the goal. */
class TestRoadRouter {

    /** The plain's height. */
    private static final int PLAIN = 64;

    /** How deep the moat is below the plain. */
    private static final int MOAT_DEPTH = 4;

    /** The water's level, a block under the plain. */
    private static final int WATER = PLAIN - 1;

    /** The moat's inner radius: the island inside has more points than the first look covers. */
    private static final int MOAT_IN = 600;

    /** The moat's outer radius, far wider than the widest bridge. */
    private static final int MOAT_OUT = 900;

    /** How far past the moat the start is, so the road is searched on the coarse grid. */
    private static final int START_PAST = 2500;

    /** How far around both ends the corridor reaches. */
    private static final int AREA = 3500;

    /** The most points the search may look at: a few times the island's, far below the plain's. */
    private static final int MOST_VISITS = 8000;

    /** The probe's top. */
    private static final int PROBE_TOP = 256;

    /** The probe's bottom. */
    private static final int PROBE_BOTTOM = -64;

    /** A road's greatest grade. */
    private static final double GRADE = 0.1;

    /** The widest water bridged. */
    private static final int SPAN = 64;

    /** What fills the moat. */
    private static final Block WATER_BLOCK = new Block("test:water", null);

    /**
     * A plain with a moat around the origin: solid below the ground.
     *
     * @param inner The moat's inner radius.
     * @param outer Its outer radius.
     */
    private record Moat(int inner, int outer) implements DensityNode {

        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            final double r = Math.hypot(x, z);
            return (r >= inner && r <= outer ? PLAIN - MOAT_DEPTH : PLAIN) - y;
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            return new Interval(PLAIN - MOAT_DEPTH - box.maxY(), PLAIN - box.minY());
        }

        @Override
        public int axes() {
            return ALL;
        }

        @Override
        public String type() {
            return "moat";
        }

        @Override
        public List<DensityNode> children() {
            return List.of();
        }
    }

    /**
     * One value everywhere.
     *
     * @param level The value.
     */
    private record Flat(double level) implements DensityNode {

        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            return level;
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            return new Interval(level, level);
        }

        @Override
        public int axes() {
            return 0;
        }

        @Override
        public String type() {
            return "flat";
        }

        @Override
        public List<DensityNode> children() {
            return List.of();
        }
    }

    /**
     * A goal on an island no road can reach is given up once the island is looked at, though the
     * island is too big for the first look backward and the plain around it is many times bigger.
     */
    @Test
    void testIslandGoalIsGivenUpSoon() {
        final TerrainProbe probe =
                new TerrainProbe(
                        new Moat(MOAT_IN, MOAT_OUT),
                        new Fluids.Level(new Flat(WATER), WATER_BLOCK),
                        PROBE_TOP,
                        PROBE_BOTTOM);
        final long[] from = {MOAT_OUT + START_PAST, 0};
        final long[] to = {0, 0};
        final Footprint corridor = Footprint.area(-AREA, -AREA, from[0] + AREA, AREA);
        final RoadRouter.Result result =
                new RoadRouter(
                                probe,
                                from,
                                to,
                                corridor,
                                RoadRouter.Obstacles.NONE,
                                GRADE,
                                false,
                                SPAN)
                        .route();
        assertEquals(RoadRouter.NO_WAY, result.reason());
        assertTrue(
                result.visits() > RoadRouter.CUT_OFF_VISITS,
                "Given up at the first look, so this tests nothing");
        assertTrue(result.visits() <= MOST_VISITS, "Looked at " + result.visits() + " points");
        assertEquals(
                RoadRouter.Reach.CUT_OFF,
                new RoadRouter(
                                probe,
                                from,
                                to,
                                corridor,
                                RoadRouter.Obstacles.NONE,
                                GRADE,
                                false,
                                SPAN)
                        .reach());

        // The same ends on the plain with no moat are joined
        final TerrainProbe plain =
                new TerrainProbe(
                        new Moat(0, 0),
                        new Fluids.Level(new Flat(WATER), WATER_BLOCK),
                        PROBE_TOP,
                        PROBE_BOTTOM);
        assertNotNull(
                new RoadRouter(
                                plain,
                                from,
                                to,
                                corridor,
                                RoadRouter.Obstacles.NONE,
                                GRADE,
                                false,
                                SPAN)
                        .route()
                        .points(),
                "Without the moat the ends are joined");
    }
}
