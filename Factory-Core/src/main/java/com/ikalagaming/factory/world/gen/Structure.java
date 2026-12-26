package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;
import lombok.With;

import java.util.List;
import java.util.Set;

/**
 * Something built on the terrain, such as a cabin or a well: what it is made of, what ground it
 * needs, and how it fits itself to that ground. See the Features and Structures design doc.
 *
 * @param id The data ID.
 * @param template What it builds, or null when it is something else.
 * @param building The building it puts together, or null when it is something else.
 * @param group The structures it places together, or null when it is something else.
 * @param village The village it lays out, or null when it is something else.
 * @param turns Whether it turns a random quarter turn, or always faces the way it was saved.
 * @param minAir How many open blocks it needs above its anchor.
 * @param maxStep The most the ground under its footprint may rise or fall from its anchor, in
 *     blocks.
 * @param minSpan The least the ground under its footprint must span, lowest to highest, in blocks;
 *     above 0 asks for steep ground.
 * @param maxSpan The most it may span; low asks for flat ground.
 * @param foundation What fills under it down to the ground, or null to leave gaps open.
 * @param foundationDepth The deepest a foundation goes, in blocks.
 * @param carveHeight How far above it the ground is cleared, in blocks.
 * @param cutBudget The most ground it may clear away, in blocks.
 * @param fillBudget The most foundation it may add, in blocks.
 * @param clearance How far around it trees and plants keep away, in blocks.
 * @param tags Its tags, such as {@code lotomation:settlements}, which {@code /locate} finds it by.
 */
@With
public record Structure(
        @NonNull String id,
        Template template,
        BuildingPlan building,
        StructureGroup group,
        StructureVillage village,
        boolean turns,
        int minAir,
        int maxStep,
        int minSpan,
        int maxSpan,
        Block foundation,
        int foundationDepth,
        int carveHeight,
        int cutBudget,
        int fillBudget,
        int clearance,
        @NonNull Set<String> tags) {

    /**
     * Check the numbers.
     *
     * @param id The data ID.
     * @param template What it builds.
     * @param building The building it puts together.
     * @param group The structures it places together.
     * @param village The village it lays out.
     * @param turns Whether it turns.
     * @param minAir Open blocks it needs.
     * @param maxStep The most the ground may step.
     * @param minSpan The least the ground must span.
     * @param maxSpan The most it may span.
     * @param foundation What fills under it.
     * @param foundationDepth The deepest a foundation goes.
     * @param carveHeight How far above it is cleared.
     * @param cutBudget The most ground it may clear.
     * @param fillBudget The most foundation it may add.
     * @param clearance How far around it others keep away.
     * @param tags Its tags.
     */
    public Structure {
        tags = Set.copyOf(tags);
        if (minAir < 0
                || maxStep < 0
                || foundationDepth < 0
                || carveHeight < 0
                || cutBudget < 0
                || fillBudget < 0
                || clearance < 0) {
            throw new IllegalArgumentException("A structure's limits can't be below 0");
        }
        if (minSpan < 0 || minSpan > maxSpan) {
            throw new IllegalArgumentException("height_span must be lowest first, from 0");
        }
        if ((minSpan > 0 || maxSpan < Integer.MAX_VALUE) && (group != null || village != null)) {
            throw new IllegalArgumentException(
                    "height_span is for single structures; give it to a group's or village's"
                            + " pieces");
        }
        if ((template != null ? 1 : 0)
                        + (building != null ? 1 : 0)
                        + (group != null ? 1 : 0)
                        + (village != null ? 1 : 0)
                != 1) {
            throw new IllegalArgumentException(
                    "A structure is one of a template, a building, a group or a village");
        }
    }

    /**
     * The structures it places, if it places several: a group's or a village's, the middle first.
     *
     * @return The structures, which may repeat; empty when it is a single structure.
     */
    public List<Structure> members() {
        if (group != null) {
            return group.members();
        }
        return village != null ? village.members() : List.of();
    }

    /**
     * How far across it can be when it places several structures.
     *
     * @return The size, in blocks, or 0 for a single structure.
     */
    private int across() {
        if (group != null) {
            return group.across();
        }
        return village != null ? village.across() : 0;
    }

    /**
     * How many of its layers go below the ground.
     *
     * @return Its sunk layers.
     */
    public int ground() {
        if (template != null) {
            return template.ground();
        }
        return building != null ? 1 : 0;
    }

    /**
     * The widest it can be, west to east, before turning.
     *
     * @return Its largest x size.
     */
    public int largestX() {
        if (group != null || village != null) {
            return across();
        }
        return template != null ? template.sizeX() : Buildings.sizeX(Buildings.largest(building));
    }

    /**
     * The tallest it can be.
     *
     * @return Its largest y size.
     */
    public int largestY() {
        if (group != null || village != null) {
            int most = 0;
            for (Structure member : members()) {
                most = Math.max(most, member.largestY());
            }
            return most;
        }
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
        if (group != null || village != null) {
            return across();
        }
        return template != null ? template.sizeZ() : Buildings.sizeZ(Buildings.largest(building));
    }
}
