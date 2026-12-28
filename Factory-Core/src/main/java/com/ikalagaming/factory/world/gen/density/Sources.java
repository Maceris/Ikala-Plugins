package com.ikalagaming.factory.world.gen.density;

import com.ikalagaming.factory.world.gen.noise.Noise;

import lombok.NonNull;

import java.util.List;

/** Density nodes that produce values: constants, noise, coordinates and references. */
public final class Sources {

    /**
     * Read a cached value for a node that ignores some axes, keyed by the axes it uses, or work it
     * out when there's no cache.
     *
     * @param node The node, which works out the value.
     * @param slot Its cache slot, or negative for none.
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @param cache The chunk's cache, or null.
     * @return The value.
     */
    static <T extends DensityNode & EvalCache.Source> double cached(
            @NonNull T node, int slot, double x, double y, double z, EvalCache cache) {
        if (cache == null || slot < 0) {
            return node.uncached(x, y, z, cache);
        }
        final int axes = node.axes();
        if (axes == DensityNode.ALL) {
            return node.uncached(x, y, z, cache);
        }
        return cache.get(
                slot,
                (axes & DensityNode.X) != 0 ? x : 0,
                (axes & DensityNode.Y) != 0 ? y : 0,
                (axes & DensityNode.Z) != 0 ? z : 0,
                node,
                x,
                y,
                z);
    }

    /**
     * The same value everywhere.
     *
     * @param value The value.
     */
    public record Constant(double value) implements DensityNode {
        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            return value;
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            return Interval.of(value);
        }

        @Override
        public int axes() {
            return 0;
        }

        @Override
        public String type() {
            return "constant";
        }

        @Override
        public List<DensityNode> children() {
            return List.of();
        }
    }

    /**
     * A noise field's value.
     *
     * @param noise The noise.
     * @param channel Which of its channels.
     * @param slot The cache slot for 2D noise, or negative for none.
     */
    public record NoiseNode(@NonNull Noise noise, int channel, int slot)
            implements DensityNode, EvalCache.Source {
        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            return cached(this, slot, x, y, z, cache);
        }

        @Override
        public double uncached(double x, double y, double z, EvalCache cache) {
            return noise.sample(channel, x, y, z);
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            // Over one point of the axes the noise uses, such as a column for 2D noise, it is one
            // value, which lets bounds over a column see the ground
            if (box.minX() == box.maxX()
                    && box.minZ() == box.maxZ()
                    && (noise.is2D() || box.minY() == box.maxY())) {
                return Interval.of(noise.sample(channel, box.minX(), box.minY(), box.minZ()));
            }
            return noise.range(channel);
        }

        @Override
        public int axes() {
            return noise.is2D() ? XZ : ALL;
        }

        @Override
        public String type() {
            return "noise";
        }

        @Override
        public List<DensityNode> children() {
            return List.of();
        }
    }

    /**
     * One raw coordinate.
     *
     * @param axis {@link DensityNode#X}, {@link DensityNode#Y} or {@link DensityNode#Z}.
     */
    public record Axis(int axis) implements DensityNode {
        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            return switch (axis) {
                case X -> x;
                case Y -> y;
                default -> z;
            };
        }

        @Override
        public Interval bounds(@NonNull Box box) {
            return box.range(axis);
        }

        @Override
        public int axes() {
            return axis;
        }

        @Override
        public String type() {
            return "axis";
        }

        @Override
        public List<DensityNode> children() {
            return List.of();
        }
    }

    /**
     * Each thread's last column value of one reference that doesn't change with height. It belongs
     * to the reference rather than to the class, so threads that outlive a world keep nothing of it
     * but a few numbers.
     */
    public static final class ColumnValue {

        /** Each thread's last value, as {x, z, value}. */
        private final ThreadLocal<double[]> last =
                ThreadLocal.withInitial(() -> new double[] {Double.NaN, Double.NaN, 0});

        /** Every one is alike, so it doesn't make references that are otherwise equal differ. */
        @Override
        public boolean equals(Object other) {
            return other instanceof ColumnValue;
        }

        @Override
        public int hashCode() {
            return 0;
        }
    }

    /**
     * Another file's density function, or a named parameter's. References are where values that
     * ignore an axis get cached.
     *
     * @param type {@code ref} or {@code parameter}.
     * @param id The referenced data ID.
     * @param target The referenced function.
     * @param slot The cache slot, or negative for none.
     * @param axes The target's {@link DensityNode#axes()}, worked out once: walking the target's
     *     tree on every value made deep trees slow.
     * @param column Each thread's last value over a column.
     */
    public record Ref(
            @NonNull String type,
            @NonNull String id,
            @NonNull DensityNode target,
            int slot,
            int axes,
            @NonNull ColumnValue column)
            implements DensityNode, EvalCache.Source {

        /**
         * A reference, with its axes taken from the target.
         *
         * @param type {@code ref} or {@code parameter}.
         * @param id The referenced data ID.
         * @param target The referenced function.
         * @param slot The cache slot, or negative for none.
         */
        public Ref(
                @NonNull String type, @NonNull String id, @NonNull DensityNode target, int slot) {
            this(type, id, target, slot, target.axes(), new ColumnValue());
        }

        @Override
        public double value(double x, double y, double z, EvalCache cache) {
            return cached(this, slot, x, y, z, cache);
        }

        @Override
        public double uncached(double x, double y, double z, EvalCache cache) {
            return target.value(x, y, z, cache);
        }

        /**
         * The range over a box. Over a single column, a target that doesn't change with height has
         * one value, worked out once per column on each thread: the probe for the ground asks for
         * bounds down the same column many times.
         */
        @Override
        public Interval bounds(@NonNull Box box) {
            if ((axes & Y) != 0 || box.minX() != box.maxX() || box.minZ() != box.maxZ()) {
                return target.bounds(box);
            }
            final double[] last = column.last.get();
            if (last[0] != box.minX() || last[1] != box.minZ()) {
                last[2] = target.value(box.minX(), box.minY(), box.minZ(), null);
                last[0] = box.minX();
                last[1] = box.minZ();
            }
            return Interval.of(last[2]);
        }

        @Override
        public int axes() {
            return axes;
        }

        @Override
        public List<DensityNode> children() {
            return List.of(target);
        }
    }

    private Sources() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
