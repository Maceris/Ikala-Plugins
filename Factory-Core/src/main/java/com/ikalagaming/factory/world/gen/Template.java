package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.StateList;

import lombok.NonNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A saved arrangement of blocks: a box of cells, each a block, air, or kept as whatever the ground
 * already has there. See the Generation Data Format design doc.
 *
 * <p>Cells are indexed x fastest, then z, then y. North is toward -z and east toward +x, as for
 * placing blocks.
 *
 * @param id The data ID.
 * @param sizeX How wide it is, west to east.
 * @param sizeY How tall it is.
 * @param sizeZ How deep it is, north to south.
 * @param ground How many of its layers go below the ground it stands on: 0 to stand on the ground,
 *     1 to sink its bottom layer into it.
 * @param cells Each cell's block, or null to keep what is there.
 * @param anchors The named points in it that people aim at, such as where they sleep.
 */
public record Template(
        @NonNull String id,
        int sizeX,
        int sizeY,
        int sizeZ,
        int ground,
        Block @NonNull [] cells,
        @NonNull List<Anchor> anchors) {

    /**
     * A named point in a template, such as {@code sleep} on a bed: what people's routines aim at.
     *
     * @param name What it is for.
     * @param x Its x, in the template's cells.
     * @param y Its y.
     * @param z Its z.
     */
    public record Anchor(@NonNull String name, int x, int y, int z) {}

    /** The largest a template may be on any axis, in blocks. */
    public static final int MAX_SIZE = 256;

    /** How many quarter turns make a whole turn. */
    public static final int TURNS = 4;

    /** The state key a block's axis is in. */
    private static final String AXIS_X = "x";

    /** The other horizontal axis. */
    private static final String AXIS_Z = "z";

    /**
     * Check the sizes.
     *
     * @param id The data ID.
     * @param sizeX How wide it is.
     * @param sizeY How tall it is.
     * @param sizeZ How deep it is.
     * @param ground How many layers go below the ground.
     * @param cells The cells.
     * @param anchors The anchors.
     */
    public Template {
        anchors = List.copyOf(anchors);
        if (sizeX < 1
                || sizeY < 1
                || sizeZ < 1
                || sizeX > MAX_SIZE
                || sizeY > MAX_SIZE
                || sizeZ > MAX_SIZE) {
            throw new IllegalArgumentException(
                    "A template is 1 to " + MAX_SIZE + " blocks on each axis");
        }
        if (ground < 0 || ground >= sizeY) {
            throw new IllegalArgumentException("ground must be below the template's top layer");
        }
        if (cells.length != sizeX * sizeY * sizeZ) {
            throw new IllegalArgumentException("A template needs a cell for each position");
        }
        for (Anchor anchor : anchors) {
            if (anchor.x() < 0
                    || anchor.y() < 0
                    || anchor.z() < 0
                    || anchor.x() >= sizeX
                    || anchor.y() >= sizeY
                    || anchor.z() >= sizeZ) {
                throw new IllegalArgumentException(
                        "Anchor " + anchor.name() + " is outside the template");
            }
        }
    }

    /**
     * A template without anchors.
     *
     * @param id The data ID.
     * @param sizeX How wide it is.
     * @param sizeY How tall it is.
     * @param sizeZ How deep it is.
     * @param ground How many layers go below the ground.
     * @param cells The cells.
     */
    public Template(
            @NonNull String id,
            int sizeX,
            int sizeY,
            int sizeZ,
            int ground,
            Block @NonNull [] cells) {
        this(id, sizeX, sizeY, sizeZ, ground, cells, List.of());
    }

    /**
     * A cell's block.
     *
     * @param x Its x, 0 at the west side.
     * @param y Its y, 0 at the bottom.
     * @param z Its z, 0 at the north side.
     * @return The block, or null to keep what is there.
     */
    public Block at(int x, int y, int z) {
        return cells[(y * sizeZ + z) * sizeX + x];
    }

    /**
     * The template turned clockwise, seen from above, by quarter turns: north becomes east. Blocks
     * turn with it: their {@code facing}, the sides a fence joins, and a horizontal {@code axis};
     * so do its anchors.
     *
     * @param turns Quarter turns, 0 to 3.
     * @return The turned template, or this one for no turn.
     */
    public Template turned(int turns) {
        final int quarter = Math.floorMod(turns, TURNS);
        if (quarter == 0) {
            return this;
        }
        final Map<Block, Block> done = new java.util.HashMap<>();
        Block[] from = cells;
        int width = sizeX;
        int depth = sizeZ;
        List<Anchor> points = anchors;
        for (int turn = 0; turn < quarter; ++turn) {
            final int oldDepth = depth;
            points =
                    points.stream()
                            .map(a -> new Anchor(a.name(), oldDepth - 1 - a.z(), a.y(), a.x()))
                            .toList();
            // One clockwise turn: (x, z) goes to (depth - 1 - z, x), and the size swaps
            final Block[] to = new Block[from.length];
            for (int y = 0; y < sizeY; ++y) {
                for (int z = 0; z < depth; ++z) {
                    for (int x = 0; x < width; ++x) {
                        final int newX = depth - 1 - z;
                        final int newZ = x;
                        to[(y * width + newZ) * depth + newX] = from[(y * depth + z) * width + x];
                    }
                }
            }
            from = to;
            final int swap = width;
            width = depth;
            depth = swap;
        }
        for (int i = 0; i < from.length; ++i) {
            if (from[i] != null) {
                final Block block = from[i];
                from[i] = done.computeIfAbsent(block, b -> turnBlock(b, quarter));
            }
        }
        return new Template(id, width, sizeY, depth, ground, from, points);
    }

    /**
     * A block turned clockwise by quarter turns.
     *
     * @param block The block.
     * @param turns Quarter turns, 1 to 3.
     * @return The turned block; the same block when nothing about it turns.
     */
    public static Block turnBlock(@NonNull Block block, int turns) {
        final Map<String, String> values = StateList.valuesIn(block.getData());
        if (values.isEmpty()) {
            return block;
        }
        final List<String> sides = OrientKind.SIDES;
        final Map<String, String> out = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            final int keySide = sides.indexOf(key);
            if (keySide >= 0) {
                // A fence's joined sides are keyed by side
                key = sides.get((keySide + turns) % TURNS);
                changed = true;
            } else if (OrientKind.KEY_FACING.equals(key) && sides.contains(value)) {
                value = sides.get((sides.indexOf(value) + turns) % TURNS);
                changed = true;
            } else if (OrientKind.KEY_AXIS.equals(key) && turns % 2 == 1) {
                if (AXIS_X.equals(value)) {
                    value = AXIS_Z;
                    changed = true;
                } else if (AXIS_Z.equals(value)) {
                    value = AXIS_X;
                    changed = true;
                }
            }
            out.put(key, value);
        }
        return changed ? new Block(block.getName(), StateList.node(out)) : block;
    }
}
