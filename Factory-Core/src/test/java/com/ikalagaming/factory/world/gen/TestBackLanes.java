package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Towns' back lanes, behind the rows of houses along their lanes, over the backlanes test mod. */
class TestBackLanes {

    /** The side lanes' block, which back lanes are made of. */
    private static final String SIDE = "test:side";

    /** How far around the origin, in cells, towns are looked for. */
    private static final int CELLS = 1;

    /** The fewest points a back lane has. */
    private static final int BACK_POINTS = 4;

    /**
     * The towns placed in the cells around the origin.
     *
     * @return The placements that hold a town.
     */
    private static List<Structures.Placement> towns() {
        final Structures structures = TestStructures.generator("backlanes").getStructures();
        final List<Structures.Placement> out = new ArrayList<>();
        for (int cz = -CELLS; cz <= CELLS; ++cz) {
            for (int cx = -CELLS; cx <= CELLS; ++cx) {
                final Structures.Placement placement = structures.placement(0, cx, cz);
                if (placement.structure() != null) {
                    out.add(placement);
                }
            }
        }
        assertFalse(out.isEmpty(), "Some town should fit the fixture's plains");
        return out;
    }

    /**
     * Whether a lane is walked over the ground: not the square or a path from a door.
     *
     * @param lane The lane.
     * @return True if walked.
     */
    private static boolean walked(Structures.Lane lane) {
        return !lane.round() && lane.from() < 0;
    }

    /**
     * Every point of a town's walked lanes but one, packed.
     *
     * @param town The town.
     * @param skip The lane to leave out.
     * @return The points.
     */
    private static Set<Long> pointsBut(Structures.Placement town, Structures.Lane skip) {
        final Set<Long> out = new HashSet<>();
        for (Structures.Lane lane : town.lanes()) {
            if (lane == skip || !walked(lane)) {
                continue;
            }
            for (int i = 0; i < lane.xs().length; ++i) {
                out.add(pack(lane.xs()[i], lane.zs()[i]));
            }
        }
        return out;
    }

    /**
     * A column packed into one number.
     *
     * @param x The x.
     * @param z The z.
     * @return The packed column.
     */
    private static long pack(long x, long z) {
        return (x << 32) ^ (z & 0xFFFF_FFFFL);
    }

    /**
     * Every walked lane but the main streets, which set out from the middle, starts or ends at a
     * point of another lane, so back lanes and the short lanes joining them are reached from the
     * streets.
     */
    @Test
    void testLanesJoin() {
        for (Structures.Placement town : towns()) {
            final Structures.Instance middle = town.instance();
            final long midX = middle.x() + middle.sizeX() / 2;
            final long midZ = middle.z() + middle.sizeZ() / 2;
            for (Structures.Lane lane : town.lanes()) {
                if (!walked(lane) || lane.xs()[0] == midX && lane.zs()[0] == midZ) {
                    continue;
                }
                final Set<Long> others = pointsBut(town, lane);
                final int last = lane.xs().length - 1;
                assertTrue(
                        others.contains(pack(lane.xs()[0], lane.zs()[0]))
                                || others.contains(pack(lane.xs()[last], lane.zs()[last])),
                        "A lane from " + lane.xs()[0] + " " + lane.zs()[0] + " joins nothing");
            }
        }
    }

    /**
     * Towns have back lanes, lanes of the side lanes' block that don't set out from a point of a
     * main street, and some houses face them: a second row behind the streets.
     */
    @Test
    void testSecondRow() {
        int backLanes = 0;
        int facing = 0;
        for (Structures.Placement town : towns()) {
            final Set<Long> streets = new HashSet<>();
            for (Structures.Lane lane : town.lanes()) {
                if (walked(lane) && !SIDE.equals(lane.block().getName())) {
                    for (int i = 0; i < lane.xs().length; ++i) {
                        streets.add(pack(lane.xs()[i], lane.zs()[i]));
                    }
                }
            }
            final Set<Long> back = new HashSet<>();
            for (Structures.Lane lane : town.lanes()) {
                if (walked(lane)
                        && SIDE.equals(lane.block().getName())
                        && lane.xs().length >= BACK_POINTS
                        && !streets.contains(pack(lane.xs()[0], lane.zs()[0]))) {
                    ++backLanes;
                    for (int i = 0; i < lane.xs().length; ++i) {
                        back.add(pack(lane.xs()[i], lane.zs()[i]));
                    }
                }
            }
            for (Structures.Lane lane : town.lanes()) {
                if (lane.from() > 0 && back.contains(pack(lane.xs()[0], lane.zs()[0]))) {
                    ++facing;
                }
            }
        }
        assertTrue(backLanes > 0, "No town has a back lane");
        assertTrue(facing > 0, "No house faces a back lane");
    }
}
