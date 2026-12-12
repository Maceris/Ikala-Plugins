package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;

/**
 * Something built on the terrain, such as a cabin or a well: what it is made of, what ground it
 * needs, and how it fits itself to that ground. See the Features and Structures design doc.
 *
 * @param id The data ID.
 * @param template What it builds, or null when it is a building.
 * @param building The building it puts together, or null when it is a template.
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
        Template template,
        BuildingPlan building,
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
     * @param building The building it puts together.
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
        if ((template == null) == (building == null)) {
            throw new IllegalArgumentException("A structure is a template or a building");
        }
    }

    /**
     * How many of its layers go below the ground.
     *
     * @return Its sunk layers.
     */
    public int ground() {
        return template != null ? template.ground() : 1;
    }

    /**
     * The widest it can be, west to east, before turning.
     *
     * @return Its largest x size.
     */
    public int largestX() {
        return template != null ? template.sizeX() : Buildings.sizeX(Buildings.largest(building));
    }

    /**
     * The tallest it can be.
     *
     * @return Its largest y size.
     */
    public int largestY() {
        return template != null
                ? template.sizeY()
                : Buildings.sizeY(building, Buildings.largest(building));
    }

    /**
     * The deepest it can be, north to south, before turning.
     *
     * @return Its largest z size.
     */
    public int largestZ() {
        return template != null ? template.sizeZ() : Buildings.sizeZ(Buildings.largest(building));
    }
}
