package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;
import lombok.With;

import java.util.ArrayList;
import java.util.List;

/**
 * A village: a green with a piece in its middle and public places around it, lanes that wander out
 * from it with side lanes off them, houses along both sides of every lane facing it, and outskirts
 * such as fields past the houses. Every piece is fitted to its own ground, and paths run from each
 * door to its lane. A town is a village with a paved square for its green, main streets wider than
 * its side lanes, and a core of other houses near the square. See the Generation Data Format design
 * doc.
 *
 * @param center What stands in the middle of the green, such as a well.
 * @param around Public places, placed once each around the green, facing its middle.
 * @param green How far the green reaches from the middle, in blocks; houses keep out of it.
 * @param houses The houses along the lanes, chosen by weight.
 * @param houseWeights How likely each house is, in the same order.
 * @param minHouses The fewest houses; fewer rejects the whole village.
 * @param maxHouses The most houses.
 * @param outskirts What comes past the houses along the lanes, such as fields, chosen by weight.
 * @param outskirtWeights How likely each is, in the same order.
 * @param minOutskirts The fewest outskirts tried for.
 * @param maxOutskirts The most outskirts.
 * @param minLanes The fewest lanes from the green.
 * @param maxLanes The most lanes from the green.
 * @param minLength The shortest a lane from the green is, in blocks.
 * @param maxLength The longest a lane from the green is, in blocks.
 * @param minBranches The fewest side lanes.
 * @param maxBranches The most side lanes.
 * @param minBranchLength The shortest a side lane is, in blocks.
 * @param maxBranchLength The longest a side lane is, in blocks.
 * @param lane What lanes are made of.
 * @param laneWidth How wide lanes are, in blocks.
 * @param path What the paths from doors to their lane are made of, or null for none.
 * @param pathWidth How wide those paths are, in blocks.
 * @param gap How far apart pieces keep, in blocks.
 * @param setback How far a house's front keeps from its lane's edge, in blocks.
 * @param square What the green is paved with, or null to leave it as it is.
 * @param side What side lanes are made of; the lanes' block when not given.
 * @param sideWidth How wide side lanes are, in blocks; the lanes' width when 0.
 * @param core The houses near the middle, chosen by weight instead of the others; may be empty.
 * @param coreWeights How likely each is, in the same order.
 * @param coreRadius How far from the middle a house is in the core, in blocks; 0 for no core.
 * @param coreGap How far apart core houses keep from other pieces, in blocks: 0 for rows of houses
 *     wall to wall.
 * @param squareSteps The stairs that step up or down from the square to the ground, written rising
 *     to the north; null for steps of the square's own block.
 * @param backLanes Whether side lanes run behind the rows of houses along the main lanes, with a
 *     second row of houses along them, as a town's back lanes.
 * @param works How lanes and door paths get over rough ground and water, or null to lie on the
 *     ground as it is and stop where it is too steep or wet.
 */
@With
public record StructureVillage(
        @NonNull Structure center,
        @NonNull List<Structure> around,
        int green,
        @NonNull List<Structure> houses,
        double @NonNull [] houseWeights,
        int minHouses,
        int maxHouses,
        @NonNull List<Structure> outskirts,
        double @NonNull [] outskirtWeights,
        int minOutskirts,
        int maxOutskirts,
        int minLanes,
        int maxLanes,
        int minLength,
        int maxLength,
        int minBranches,
        int maxBranches,
        int minBranchLength,
        int maxBranchLength,
        @NonNull Block lane,
        int laneWidth,
        Block path,
        int pathWidth,
        int gap,
        int setback,
        Block square,
        Block side,
        int sideWidth,
        @NonNull List<Structure> core,
        double @NonNull [] coreWeights,
        int coreRadius,
        int coreGap,
        Block squareSteps,
        boolean backLanes,
        LaneWorks works) {

    /** The most houses or outskirts a village can have. */
    public static final int MAX_PIECES = 1024;

    /** The most lanes or side lanes a village can have. */
    public static final int MAX_LANES = 32;

    /** The longest a lane can be, in blocks. */
    public static final int MAX_LENGTH = 1024;

    /** The widest a lane can be. */
    public static final int MAX_LANE_WIDTH = 5;

    /**
     * Check the numbers.
     *
     * @param center The middle piece.
     * @param around The public places.
     * @param green How far the green reaches.
     * @param houses The houses.
     * @param houseWeights Their weights.
     * @param minHouses The fewest houses.
     * @param maxHouses The most houses.
     * @param outskirts The outskirts.
     * @param outskirtWeights Their weights.
     * @param minOutskirts The fewest outskirts.
     * @param maxOutskirts The most outskirts.
     * @param minLanes The fewest lanes.
     * @param maxLanes The most lanes.
     * @param minLength The shortest lane.
     * @param maxLength The longest lane.
     * @param minBranches The fewest side lanes.
     * @param maxBranches The most side lanes.
     * @param minBranchLength The shortest side lane.
     * @param maxBranchLength The longest side lane.
     * @param lane What lanes are made of.
     * @param laneWidth How wide lanes are.
     * @param path What door paths are made of.
     * @param pathWidth How wide door paths are.
     * @param gap How far apart pieces keep.
     * @param setback How far houses keep from their lane.
     * @param square What the green is paved with.
     * @param side What side lanes are made of.
     * @param sideWidth How wide side lanes are.
     * @param core The houses near the middle.
     * @param coreWeights Their weights.
     * @param coreRadius How far the core reaches.
     * @param coreGap How far apart core houses keep.
     * @param squareSteps The square's steps.
     * @param backLanes Whether it has back lanes.
     * @param works How lanes get over rough ground.
     */
    public StructureVillage {
        around = List.copyOf(around);
        houses = List.copyOf(houses);
        outskirts = List.copyOf(outskirts);
        core = List.copyOf(core);
        if (side == null) {
            side = lane;
        }
        if (sideWidth == 0) {
            sideWidth = laneWidth;
        }
        if (core.size() != coreWeights.length) {
            throw new IllegalArgumentException("A village needs a weight per core house");
        }
        if (coreRadius < 0 || core.isEmpty() != (coreRadius == 0)) {
            throw new IllegalArgumentException("core and core_radius go together");
        }
        if (houses.isEmpty() || houses.size() != houseWeights.length) {
            throw new IllegalArgumentException("A village needs houses, with a weight for each");
        }
        if (outskirts.size() != outskirtWeights.length) {
            throw new IllegalArgumentException("A village needs a weight per outskirt");
        }
        checkRange("houses", minHouses, maxHouses, MAX_PIECES);
        checkRange("outskirts", minOutskirts, maxOutskirts, MAX_PIECES);
        if (outskirts.isEmpty() && maxOutskirts > 0) {
            throw new IllegalArgumentException("outskirts_count needs outskirts to choose from");
        }
        checkRange("lanes", minLanes, maxLanes, MAX_LANES);
        if (maxLanes < 1) {
            throw new IllegalArgumentException("A village needs a lane");
        }
        checkRange("length", minLength, maxLength, MAX_LENGTH);
        checkRange("branches", minBranches, maxBranches, MAX_LANES);
        checkRange("branch_length", minBranchLength, maxBranchLength, MAX_LENGTH);
        if (green < 0 || green >= maxLength) {
            throw new IllegalArgumentException("green must be from 0 to below the longest lane");
        }
        if (laneWidth < 1
                || laneWidth > MAX_LANE_WIDTH
                || sideWidth < 1
                || sideWidth > MAX_LANE_WIDTH) {
            throw new IllegalArgumentException("lane width must be from 1 to " + MAX_LANE_WIDTH);
        }
        if (pathWidth < 1 || pathWidth > StructureGroup.MAX_PATH_WIDTH) {
            throw new IllegalArgumentException(
                    "path width must be from 1 to " + StructureGroup.MAX_PATH_WIDTH);
        }
        if (gap < 0 || setback < 0 || coreGap < 0) {
            throw new IllegalArgumentException("gap and setback can't be below 0");
        }
        // The fields aren't set until the end, so this reads the arguments
        final List<Structure> members = new ArrayList<>(around);
        members.add(center);
        members.addAll(houses);
        members.addAll(outskirts);
        members.addAll(core);
        for (Structure piece : members) {
            if (piece.group() != null || piece.village() != null) {
                throw new IllegalArgumentException(
                        "A village's pieces can't be groups or villages");
            }
        }
    }

    /**
     * Check a range read from data.
     *
     * @param name Its field's name.
     * @param least Its low end.
     * @param most Its high end.
     * @param limit The highest it may go.
     */
    private static void checkRange(String name, int least, int most, int limit) {
        if (least < 0 || least > most || most > limit) {
            throw new IllegalArgumentException(name + " must be lowest first, from 0 to " + limit);
        }
    }

    /**
     * Choose a house by weight.
     *
     * @param roll A roll from 0 up to 1.
     * @return The house.
     */
    public Structure pickHouse(double roll) {
        return pick(houses, houseWeights, roll);
    }

    /**
     * Choose a core house by weight.
     *
     * @param roll A roll from 0 up to 1.
     * @return The house.
     */
    public Structure pickCore(double roll) {
        return pick(core, coreWeights, roll);
    }

    /**
     * Choose an outskirt by weight.
     *
     * @param roll A roll from 0 up to 1.
     * @return The outskirt.
     */
    public Structure pickOutskirt(double roll) {
        return pick(outskirts, outskirtWeights, roll);
    }

    /**
     * Choose by weight.
     *
     * @param from What to choose from.
     * @param weights Their weights.
     * @param roll A roll from 0 up to 1.
     * @return The choice.
     */
    private static Structure pick(List<Structure> from, double[] weights, double roll) {
        double total = 0;
        for (double weight : weights) {
            total += weight;
        }
        double left = roll * total;
        for (int i = 0; i < weights.length; ++i) {
            left -= weights[i];
            if (left < 0) {
                return from.get(i);
            }
        }
        return from.getLast();
    }

    /**
     * Every structure it can place, the middle first.
     *
     * @return The structures, which may repeat.
     */
    public List<Structure> members() {
        final List<Structure> out = new ArrayList<>();
        out.add(center);
        out.addAll(around);
        out.addAll(houses);
        out.addAll(outskirts);
        out.addAll(core);
        return out;
    }

    /**
     * The widest any house can be across, in either direction: the deepest a row of houses along a
     * lane can be.
     *
     * @return The largest size, in blocks.
     */
    public int largestHouse() {
        int most = 0;
        for (Structure piece : houses) {
            most = Math.max(most, Math.max(piece.largestX(), piece.largestZ()));
        }
        for (Structure piece : core) {
            most = Math.max(most, Math.max(piece.largestX(), piece.largestZ()));
        }
        return most;
    }

    /**
     * The widest any piece can be across, in either direction.
     *
     * @return The largest size, in blocks.
     */
    public int largestPiece() {
        int most = 0;
        for (Structure piece : members()) {
            most = Math.max(most, Math.max(piece.largestX(), piece.largestZ()));
        }
        return most;
    }

    /**
     * How far across the whole village can be: its longest lane and longest side lane out from the
     * middle on both sides, with a lane, a setback and two pieces past their ends.
     *
     * @return The size, west to east and north to south, in blocks.
     */
    public int across() {
        final int pieces = 2 * largestPiece();
        final int lanes =
                maxLength + maxBranchLength + Math.max(laneWidth, sideWidth) + setback + pieces;
        return 2 * Math.max(lanes, green + pieces) + 1;
    }
}
