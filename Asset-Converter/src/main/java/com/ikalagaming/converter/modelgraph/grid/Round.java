package com.ikalagaming.converter.modelgraph.grid;

import com.ikalagaming.graphics.bake.Face;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * A smooth round shape: stacked layers of a regular polygon with a number of sides around one axis,
 * like a barrel, a pillar or a log. Each layer is given by the square box around it, so its flat
 * sides that face along the other axes lie exactly on that box and on the grid; only the slanted
 * sides between them are off the grid. The side count is a multiple of 4, which makes the shape the
 * same under every turn and mirror that keeps its axis, so placing it only moves its boxes.
 *
 * @param axis The axis it is round about: 0 for x, 1 for y, 2 for z.
 * @param layers The layers' boxes along the axis, lowest first, each square across the axis and
 *     around the same middle.
 * @param wall How thick a hollow shape's wall is, in units, or 0 for solid.
 * @param sides How many sides each layer's polygon has.
 */
public record Round(int axis, @NonNull List<Box> layers, int wall, int sides) implements Primitive {
    /** The fewest sides a round shape may have. */
    public static final int MIN_SIDES = 8;

    /** The most sides a round shape may have. */
    public static final int MAX_SIDES = 128;

    /**
     * Check the shape and keep a copy of its layers, sorted along the axis.
     *
     * @param axis The axis it is round about.
     * @param layers The layers' boxes.
     * @param wall The wall thickness, or 0.
     * @param sides The side count.
     */
    public Round {
        if (axis < 0 || axis > 2) {
            throw new GridException("a round shape's axis is 0, 1 or 2, not " + axis);
        }
        if (sides < MIN_SIDES || sides > MAX_SIDES || sides % 4 != 0) {
            throw new GridException(
                    "a round shape's sides are a multiple of 4 from "
                            + MIN_SIDES
                            + " to "
                            + MAX_SIDES
                            + ", not "
                            + sides);
        }
        if (wall < 0) {
            throw new GridException("a round shape's wall can't be below 0");
        }
        if (layers.isEmpty()) {
            throw new GridException("a round shape needs at least one layer");
        }
        final List<Box> sorted = new ArrayList<>(layers);
        sorted.sort((a, b) -> Integer.compare(a.from().get(axis), b.from().get(axis)));
        final int u = axis == 0 ? 1 : 0;
        final int v = axis == 2 ? 1 : 2;
        Box previous = null;
        for (Box layer : sorted) {
            if (layer.size(u) != layer.size(v)) {
                throw new GridException("a round layer must be as wide as it is deep");
            }
            if (previous != null) {
                if (doubledMiddle(previous, u) != doubledMiddle(layer, u)
                        || doubledMiddle(previous, v) != doubledMiddle(layer, v)) {
                    throw new GridException("a round shape's layers must share one middle");
                }
                if (layer.from().get(axis) < previous.to().get(axis)) {
                    throw new GridException("a round shape's layers overlap");
                }
            }
            previous = layer;
        }
        layers = List.copyOf(sorted);
    }

    /**
     * A box's middle along an axis, doubled so it is whole.
     *
     * @param box The box.
     * @param axis The axis.
     * @return Twice the middle, in units.
     */
    private static int doubledMiddle(@NonNull Box box, int axis) {
        return box.from().get(axis) + box.to().get(axis);
    }

    /**
     * The first axis across this one.
     *
     * @return The axis.
     */
    public int uAxis() {
        return axis == 0 ? 1 : 0;
    }

    /**
     * The second axis across this one.
     *
     * @return The axis.
     */
    public int vAxis() {
        return axis == 2 ? 1 : 2;
    }

    /**
     * Twice the middle across the axis, along one of the axes across it.
     *
     * @param across {@link #uAxis()} or {@link #vAxis()}.
     * @return Twice the middle, in units.
     */
    public int doubledCenter(int across) {
        return doubledMiddle(layers.get(0), across);
    }

    /**
     * A layer's radius to the middle of its flat sides.
     *
     * @param layer The layer's box.
     * @return Half its width, doubled so it is whole, in units.
     */
    public int doubledRadius(@NonNull Box layer) {
        return layer.size(uAxis());
    }

    @Override
    public Bounds bounds() {
        Vec low = layers.get(0).from();
        Vec high = layers.get(0).to();
        for (Box layer : layers) {
            low = low.min(layer.from());
            high = high.max(layer.to());
        }
        return new Bounds(low, high);
    }

    @Override
    public Round transformed(@NonNull Transform transform) {
        final List<Box> placed = new ArrayList<>(layers.size());
        for (Box layer : layers) {
            placed.add(layer.transformed(transform));
        }
        final Face turned = transform.face(Face.of(axis, 1));
        return new Round(turned.getAxis(), placed, wall, sides);
    }
}
