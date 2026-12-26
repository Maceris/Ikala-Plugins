package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;

import lombok.NonNull;
import lombok.With;

import java.util.ArrayList;
import java.util.List;

/**
 * Several structures placed together, such as a hamlet's houses around its well: a piece in the
 * middle and others in a ring around it, each turned to face the middle and fitted to its own
 * ground, with paths from their doors to the middle. See the Generation Data Format design doc.
 *
 * @param center What stands in the middle, or null for nothing.
 * @param always Pieces placed once each before the others, such as a hamlet's one trade.
 * @param pieces The pieces chosen by weight for the rest.
 * @param weights How likely each piece is, in the same order.
 * @param minCount The fewest pieces around the middle, counting the ones always placed; fewer
 *     rejects the whole group.
 * @param maxCount The most pieces around the middle.
 * @param minRadius The nearest a piece's middle is to the group's middle, in blocks.
 * @param maxRadius The farthest a piece's middle is from the group's middle, in blocks.
 * @param gap How far apart pieces keep, in blocks.
 * @param path What paths are made of, or null for no paths.
 * @param pathWidth How wide paths are, in blocks.
 */
@With
public record StructureGroup(
        Structure center,
        @NonNull List<Structure> always,
        @NonNull List<Structure> pieces,
        double @NonNull [] weights,
        int minCount,
        int maxCount,
        int minRadius,
        int maxRadius,
        int gap,
        Block path,
        int pathWidth,
        Block steps) {

    /** The most pieces a group can have. */
    public static final int MAX_PIECES = 64;

    /** The widest a path can be. */
    public static final int MAX_PATH_WIDTH = 4;

    /**
     * Check the numbers.
     *
     * @param center The middle piece.
     * @param always Pieces always placed.
     * @param pieces Pieces chosen by weight.
     * @param weights Their weights.
     * @param minCount The fewest pieces.
     * @param maxCount The most pieces.
     * @param minRadius The nearest ring.
     * @param maxRadius The farthest ring.
     * @param gap How far apart pieces keep.
     * @param path What paths are made of.
     * @param pathWidth How wide paths are.
     * @param steps The stairs where paths climb.
     */
    public StructureGroup {
        always = List.copyOf(always);
        pieces = List.copyOf(pieces);
        if (pieces.size() != weights.length) {
            throw new IllegalArgumentException("A group needs a weight per piece");
        }
        if (pieces.isEmpty() && always.isEmpty()) {
            throw new IllegalArgumentException("A group needs pieces");
        }
        if (minCount < 0 || minCount > maxCount || maxCount > MAX_PIECES) {
            throw new IllegalArgumentException(
                    "count must be lowest first, from 0 to " + MAX_PIECES);
        }
        if (always.size() > maxCount) {
            throw new IllegalArgumentException("More pieces are always placed than count allows");
        }
        if (pieces.isEmpty() && maxCount > always.size()) {
            throw new IllegalArgumentException("count needs pieces to choose from");
        }
        if (minRadius < 0 || minRadius > maxRadius) {
            throw new IllegalArgumentException("radius must be lowest first, from 0");
        }
        if (gap < 0) {
            throw new IllegalArgumentException("gap can't be below 0");
        }
        if (pathWidth < 1 || pathWidth > MAX_PATH_WIDTH) {
            throw new IllegalArgumentException("path width must be from 1 to " + MAX_PATH_WIDTH);
        }
        if (center != null && (center.group() != null || center.village() != null)) {
            throw new IllegalArgumentException("A group's pieces can't be groups or villages");
        }
        for (Structure piece : always) {
            if (piece.group() != null || piece.village() != null) {
                throw new IllegalArgumentException("A group's pieces can't be groups or villages");
            }
        }
        for (Structure piece : pieces) {
            if (piece.group() != null || piece.village() != null) {
                throw new IllegalArgumentException("A group's pieces can't be groups or villages");
            }
        }
    }

    /**
     * Choose a piece by weight.
     *
     * @param roll A roll from 0 up to 1.
     * @return The piece.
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
                return pieces.get(i);
            }
        }
        return pieces.getLast();
    }

    /**
     * Every structure it can place, the middle first.
     *
     * @return The structures, which may repeat.
     */
    public List<Structure> members() {
        final List<Structure> out = new ArrayList<>();
        if (center != null) {
            out.add(center);
        }
        out.addAll(always);
        out.addAll(pieces);
        return out;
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
     * How far across the whole group can be: the farthest ring and a piece past it on both sides.
     *
     * @return The size, west to east and north to south, in blocks.
     */
    public int across() {
        return 2 * (maxRadius + largestPiece()) + 1;
    }
}
