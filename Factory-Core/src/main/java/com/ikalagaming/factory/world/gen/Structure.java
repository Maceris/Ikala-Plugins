package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

/**
 * Something built on the terrain, such as a cabin or a well: what it is made of, what ground it
 * needs, and how it fits itself to that ground. See the Features and Structures design doc.
 *
 * @param id The data ID.
 * @param template What it builds.
 * @param turns Whether it turns a random quarter turn, or always faces the way it was saved.
 * @param minAir How many open blocks it needs above its anchor.
 * @param maxStep The most the ground under its footprint may rise or fall from its anchor, in
 *     blocks.
 * @param foundation What fills under it down to the ground, or null to leave gaps open.
 * @param foundationDepth The deepest a foundation goes, in blocks.
 * @param carveHeight How far above it the ground is cleared, in blocks.
 * @param cutBudget The most ground it may clear away, in blocks.
 * @param fillBudget The most foundation it may add, in blocks.
 * @param clearance How far around it trees and plants keep away, in blocks.
 */
public record Structure(
        @NonNull String id,
        @NonNull Template template,
        boolean turns,
        int minAir,
        int maxStep,
        Block foundation,
        int foundationDepth,
        int carveHeight,
        int cutBudget,
        int fillBudget,
        int clearance) {

    /**
     * Check the numbers.
     *
     * @param id The data ID.
     * @param template What it builds.
     * @param turns Whether it turns.
     * @param minAir Open blocks it needs.
     * @param maxStep The most the ground may step.
     * @param foundation What fills under it.
     * @param foundationDepth The deepest a foundation goes.
     * @param carveHeight How far above it is cleared.
     * @param cutBudget The most ground it may clear.
     * @param fillBudget The most foundation it may add.
     * @param clearance How far around it others keep away.
     */
    public Structure {
        if (minAir < 0
                || maxStep < 0
                || foundationDepth < 0
                || carveHeight < 0
                || cutBudget < 0
                || fillBudget < 0
                || clearance < 0) {
            throw new IllegalArgumentException("A structure's limits can't be below 0");
        }
    }
}
