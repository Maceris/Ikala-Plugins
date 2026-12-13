package com.ikalagaming.factory.world.gen;

import lombok.NonNull;

import java.util.List;
import java.util.Set;

/**
 * Structures placed over a grid of cells, at most one in each, kept apart by a margin inside each
 * cell so neighbors never touch. See the Generation Data Format design doc.
 *
 * @param id The data ID.
 * @param structures The structures it chooses from.
 * @param weights How likely each structure is, in the same order.
 * @param spacing The cells' size across, west to east and north to south, in blocks.
 * @param separation How far in from the cell's east and south edges no structure starts, so
 *     structures in neighboring cells keep apart, in blocks.
 * @param chance How likely each cell is to try one.
 * @param biomes The biomes its structures stand in.
 * @param minY The lowest an anchor may be.
 * @param maxY The highest an anchor may be; the search for the ground starts here.
 * @param priority When it is placed among the other sets, low first; ties go by ID. A set placed
 *     earlier keeps its places, and later sets' structures give way to its own.
 * @param salt Its seed, from the world seed and its ID.
 */
public record StructureSet(
        @NonNull String id,
        @NonNull List<Structure> structures,
        double @NonNull [] weights,
        int spacing,
        int separation,
        double chance,
        @NonNull Set<String> biomes,
        int minY,
        int maxY,
        int priority,
        long salt) {

    /**
     * Check the numbers.
     *
     * @param id The data ID.
     * @param structures The structures.
     * @param weights Their weights.
     * @param spacing The cells' size.
     * @param separation The margin.
     * @param chance How likely each cell tries.
     * @param biomes The biomes.
     * @param minY The lowest anchor.
     * @param maxY The highest anchor.
     * @param priority When it is placed.
     * @param salt Its seed.
     */
    public StructureSet {
        structures = List.copyOf(structures);
        biomes = Set.copyOf(biomes);
        if (structures.isEmpty() || structures.size() != weights.length) {
            throw new IllegalArgumentException("A structure set needs a weight per structure");
        }
        if (spacing < 1 || separation < 0 || separation >= spacing) {
            throw new IllegalArgumentException("separation must be from 0 to below spacing");
        }
        if (!(chance >= 0 && chance <= 1)) {
            throw new IllegalArgumentException("chance must be from 0 to 1");
        }
        if (minY > maxY) {
            throw new IllegalArgumentException("y_range must be lowest first");
        }
    }

    /**
     * Choose a structure by weight.
     *
     * @param roll A roll from 0 up to 1.
     * @return The structure.
     */
    public Structure pick(double roll) {
        double total = 0;
        for (double weight : weights) {
            total += weight;
        }
        double left = roll * total;
        for (int i = 0; i < weights.length; ++i) {
            left -= weights[i];
            if (left < 0) {
                return structures.get(i);
            }
        }
        return structures.getLast();
    }
}
