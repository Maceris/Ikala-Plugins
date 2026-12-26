package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;
import lombok.With;

/**
 * How a settlement's lanes and door paths get over ground that isn't flat: laid at an even slope,
 * with steps where they climb, shallow cuttings and banks where the ground is rougher than that,
 * and footbridges over water. See the Generation Data Format design doc.
 *
 * @param steps The stairs laid where they climb, written rising to the north, or null to leave
 *     steps of the ground.
 * @param fill What banks are made of, under the lane's own block.
 * @param deck What bridges are made of, or null for no bridges.
 * @param railing What runs along bridges' edges, or null for nothing.
 * @param maxBridge The longest a bridge is, in blocks.
 * @param maxCut The deepest cutting and highest bank, in blocks.
 */
@With
public record LaneWorks(
        Block steps, @NonNull Block fill, Block deck, Block railing, int maxBridge, int maxCut) {

    /** The longest a bridge can be, in blocks. */
    public static final int MAX_BRIDGE = 64;

    /** The deepest a cutting can be, in blocks. */
    public static final int MAX_CUT = 8;

    /**
     * Check the numbers.
     *
     * @param steps The stairs.
     * @param fill The banks.
     * @param deck The bridges' deck.
     * @param railing The bridges' railing.
     * @param maxBridge The longest bridge.
     * @param maxCut The deepest cutting.
     */
    public LaneWorks {
        if (maxBridge < 0 || maxBridge > MAX_BRIDGE) {
            throw new IllegalArgumentException("max_bridge must be from 0 to " + MAX_BRIDGE);
        }
        if (maxCut < 0 || maxCut > MAX_CUT) {
            throw new IllegalArgumentException("max_cut must be from 0 to " + MAX_CUT);
        }
    }
}
