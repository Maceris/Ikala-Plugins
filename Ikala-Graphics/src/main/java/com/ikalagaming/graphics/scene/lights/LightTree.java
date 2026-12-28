package com.ikalagaming.graphics.scene.lights;

import com.ikalagaming.util.IntArrayList;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * A binary tree over shadow-casting lights, for spending a shadow map budget the way lightcuts
 * (Walter et al. 2005) spend shading work: the most important parts of the tree get maps, and a
 * tight group of lights may share one map, drawn from its brightest light, instead of each needing
 * its own. Lights the budget doesn't reach cast no shadows.
 *
 * <p>Built fresh each frame, splitting at the middle of the longest axis of each group's box, with
 * one light at each leaf. Pure Java, so it is tested without a GPU.
 */
public final class LightTree {

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /**
     * How much more important a group counts if its representative already has a map, so small
     * changes from frame to frame don't swap maps and throw their caches away.
     */
    public static final double HYSTERESIS = 1.25;

    /** The nearest a group is treated as being, in meters, so importance stays finite. */
    private static final double MIN_DISTANCE = 1;

    /** One shadow-casting light. Good until the tree is cleared. */
    public static final class Light {
        /** The light's slot in the registry. -- GETTER -- The light's slot in the registry. */
        @Getter private int slot;

        /** Its world x. -- GETTER -- Its world x. */
        @Getter private double x;

        /** Its world y. -- GETTER -- Its world y. */
        @Getter private double y;

        /** Its world z. -- GETTER -- Its world z. */
        @Getter private double z;

        /** How bright it is. -- GETTER -- How bright it is. */
        @Getter private float intensity;

        /** How far it reaches, in meters. -- GETTER -- How far it reaches, in meters. */
        @Getter private float range;

        /**
         * One coordinate of its position.
         *
         * @param axis 0 for x, 1 for y, 2 for z.
         * @return The coordinate.
         */
        private double coordinate(int axis) {
            return switch (axis) {
                case 0 -> x;
                case 1 -> y;
                default -> z;
            };
        }
    }

    /**
     * A part of the tree: some lights, with what a shared map for them would need. Good until the
     * tree is cleared.
     */
    public static final class Node {
        /** Where its lights start in {@link #members}. */
        private int first;

        /** How many lights it has. -- GETTER -- How many lights it has. */
        @Getter private int lightCount;

        /** The minimum corner of the box around their positions. */
        private final double[] min = new double[AXES];

        /** The maximum corner. */
        private final double[] max = new double[AXES];

        /** Their total intensity. -- GETTER -- Their total intensity. */
        @Getter private double intensity;

        /**
         * The brightest of them: where a shared map is drawn from, a real light's position, so it
         * stands in open air. -- GETTER -- The brightest of its lights, which a shared map is drawn
         * from.
         */
        @Getter private Light representative;

        /**
         * How far a shared map must reach from the representative to cover where every light
         * reaches. -- GETTER -- How far a shared map must reach from the representative.
         */
        @Getter private double range;

        /** The first child, or -1 for a leaf. -- GETTER -- The first child, or -1 for a leaf. */
        @Getter private int left;

        /** The second child, or -1 for a leaf. -- GETTER -- The second child, or -1 for a leaf. */
        @Getter private int right;

        /** How much it matters to the cut being made, see {@link LightTree#cut}. */
        private double score;

        /**
         * How far apart its lights are: the longest side of the box around them.
         *
         * @return The extent, in meters.
         */
        public double extent() {
            return Math.max(max[0] - min[0], Math.max(max[1] - min[1], max[2] - min[2]));
        }

        /**
         * Whether it holds one light.
         *
         * @return True for a leaf.
         */
        public boolean isLeaf() {
            return left < 0;
        }
    }

    /** Says which of two indices comes first. */
    @FunctionalInterface
    private interface IntOrder {
        /**
         * Whether one comes before another.
         *
         * @param a One index.
         * @param b Another.
         * @return True if a comes first.
         */
        boolean before(int a, int b);
    }

    /** Hands indices back in order: a binary heap that boxes nothing and keeps its room. */
    private static final class IntQueue {
        /** Which index comes first. */
        private final IntOrder order;

        /** The heap. */
        private int[] items = new int[16];

        /** How many indices it holds. */
        private int size;

        /**
         * Make an empty queue.
         *
         * @param order Which index comes first.
         */
        private IntQueue(@NonNull IntOrder order) {
            this.order = order;
        }

        /**
         * Add an index.
         *
         * @param item The index.
         */
        private void add(int item) {
            if (size == items.length) {
                items = Arrays.copyOf(items, 2 * size);
            }
            int at = size++;
            while (at > 0) {
                final int parent = (at - 1) / 2;
                if (!order.before(item, items[parent])) {
                    break;
                }
                items[at] = items[parent];
                at = parent;
            }
            items[at] = item;
        }

        /**
         * Take the first index out.
         *
         * @return The index.
         */
        private int poll() {
            final int result = items[0];
            final int moved = items[--size];
            int at = 0;
            while (2 * at + 1 < size) {
                int child = 2 * at + 1;
                if (child + 1 < size && order.before(items[child + 1], items[child])) {
                    ++child;
                }
                if (!order.before(items[child], moved)) {
                    break;
                }
                items[at] = items[child];
                at = child;
            }
            items[at] = moved;
            return result;
        }
    }

    /** Every light made so far, the ones in use first. */
    private final List<Light> madeLights = new ArrayList<>();

    /** The lights, in the order they were added. */
    private final List<Light> lights = new ArrayList<>();

    /** Every node made so far, the ones in use first. */
    private final List<Node> madeNodes = new ArrayList<>();

    /** The nodes, the root first. */
    private final List<Node> nodes = new ArrayList<>();

    /** The lights by index into {@link #lights}, each node's together. */
    private int[] members = new int[16];

    /** The axis lights are being split along. */
    private int splitAxis;

    /** Sorts a node's lights along {@link #splitAxis}. */
    private final IntQueue sorter = new IntQueue(this::isFirstAlong);

    /** The nodes a cut has yet to look at, most important first. */
    private final IntQueue open = new IntQueue(this::isMoreImportant);

    /** The chosen nodes of a cut that could still be split, then all of them to sort. */
    private final IntQueue shared = new IntQueue(this::isMoreImportant);

    /** The nodes a cut chose. */
    private final IntArrayList chosen = new IntArrayList();

    /** The last cut. */
    private final List<Node> cut = new ArrayList<>();

    /** Take every light out, to add the next frame's. */
    public void clear() {
        lights.clear();
        nodes.clear();
        cut.clear();
    }

    /**
     * Add a light. Call {@link #build} once all are added.
     *
     * @param slot The light's slot in the registry.
     * @param x Its world x.
     * @param y Its world y.
     * @param z Its world z.
     * @param intensity How bright it is.
     * @param range How far it reaches, in meters.
     */
    public void add(int slot, double x, double y, double z, float intensity, float range) {
        final int at = lights.size();
        if (at == madeLights.size()) {
            madeLights.add(new Light());
        }
        final Light light = madeLights.get(at);
        light.slot = slot;
        light.x = x;
        light.y = y;
        light.z = z;
        light.intensity = intensity;
        light.range = range;
        lights.add(light);
    }

    /** Build the tree over the lights added since it was cleared. */
    public void build() {
        nodes.clear();
        final int count = lights.size();
        if (count == 0) {
            return;
        }
        if (members.length < count) {
            members = new int[Math.max(count, 2 * members.length)];
        }
        for (int i = 0; i < count; ++i) {
            members[i] = i;
        }
        build(0, count);
    }

    /**
     * The lights.
     *
     * @return The lights, in the order they were added. Don't modify the list.
     */
    public List<Light> lights() {
        return lights;
    }

    /**
     * The nodes, the root first.
     *
     * @return The nodes. Don't modify the list.
     */
    public List<Node> nodes() {
        return nodes;
    }

    /**
     * One of a node's lights.
     *
     * @param node The node.
     * @param index Which light, under {@link Node#getLightCount}.
     * @return The light.
     */
    public Light light(@NonNull Node node, int index) {
        return lights.get(members[node.first + index]);
    }

    /**
     * Build the node for some lights and everything below it. Its lights end up sorted within their
     * place in {@link #members}, as its children's are.
     *
     * @param first Where the lights start in {@link #members}.
     * @param count How many there are.
     * @return The node's index.
     */
    private int build(int first, int count) {
        final int index = nodes.size();
        if (index == madeNodes.size()) {
            madeNodes.add(new Node());
        }
        final Node node = madeNodes.get(index);
        nodes.add(node);
        node.first = first;
        node.lightCount = count;
        node.left = -1;
        node.right = -1;
        final double[] min = node.min;
        final double[] max = node.max;
        Arrays.fill(min, Double.POSITIVE_INFINITY);
        Arrays.fill(max, Double.NEGATIVE_INFINITY);
        double intensity = 0;
        Light center = light(node, 0);
        for (int i = 0; i < count; ++i) {
            final Light light = light(node, i);
            for (int axis = 0; axis < AXES; ++axis) {
                min[axis] = Math.min(min[axis], light.coordinate(axis));
                max[axis] = Math.max(max[axis], light.coordinate(axis));
            }
            intensity += light.intensity;
            if (light.intensity > center.intensity
                    || (light.intensity == center.intensity && light.slot < center.slot)) {
                center = light;
            }
        }
        double range = 0;
        for (int i = 0; i < count; ++i) {
            final Light light = light(node, i);
            final double dx = light.x - center.x;
            final double dy = light.y - center.y;
            final double dz = light.z - center.z;
            range = Math.max(range, Math.sqrt(dx * dx + dy * dy + dz * dz) + light.range);
        }
        node.intensity = intensity;
        node.representative = center;
        node.range = range;
        if (count > 1) {
            // Split along the longest axis
            int axis = 0;
            for (int a = 1; a < AXES; ++a) {
                if (max[a] - min[a] > max[axis] - min[axis]) {
                    axis = a;
                }
            }
            splitAxis = axis;
            for (int i = 0; i < count; ++i) {
                sorter.add(members[first + i]);
            }
            for (int i = 0; i < count; ++i) {
                members[first + i] = sorter.poll();
            }
            // At the middle of the box, so a tight group stays together, or at the median if
            // every light is on one side
            final double middle = (min[axis] + max[axis]) / 2;
            int half = 0;
            while (half < count && light(node, half).coordinate(axis) < middle) {
                ++half;
            }
            if (half == 0 || half == count) {
                half = count / 2;
            }
            node.left = build(first, half);
            node.right = build(first + half, count - half);
        }
        return index;
    }

    /**
     * Whether a light comes before another along {@link #splitAxis}, by slot where they are level.
     *
     * @param a One light's index.
     * @param b The other's.
     * @return True if a comes first.
     */
    private boolean isFirstAlong(int a, int b) {
        final Light one = lights.get(a);
        final Light other = lights.get(b);
        final int order = Double.compare(one.coordinate(splitAxis), other.coordinate(splitAxis));
        return order != 0 ? order < 0 : one.slot < other.slot;
    }

    /**
     * Whether a node comes before another in the cut being made, by index where they matter the
     * same.
     *
     * @param a One node's index.
     * @param b The other's.
     * @return True if a comes first.
     */
    private boolean isMoreImportant(int a, int b) {
        final int order = Double.compare(nodes.get(b).score, nodes.get(a).score);
        return order != 0 ? order < 0 : a < b;
    }

    /**
     * How much a node's lights would show if they cast no shadows, from where it is seen: their
     * total intensity over the square of the distance to the nearest point of their box.
     *
     * @param node The node.
     * @param eye The eye, in the world.
     * @return The importance.
     */
    static double importance(@NonNull Node node, @NonNull Vector3dc eye) {
        double squared = 0;
        for (int axis = 0; axis < AXES; ++axis) {
            final double at = eye.get(axis);
            final double d = Math.max(0, Math.max(node.min[axis] - at, at - node.max[axis]));
            squared += d * d;
        }
        final double distance = Math.max(MIN_DISTANCE, Math.sqrt(squared));
        return node.intensity / (distance * distance);
    }

    /**
     * Pick which parts of the tree get shadow maps. Parts too spread out to share a map are split,
     * most important first; parts tight enough become maps until the budget runs out, and while
     * there is budget left the most important shared map is split so its lights get maps of their
     * own.
     *
     * @param eye Where the scene is seen from, in the world.
     * @param budget The most maps.
     * @param shareExtent The farthest apart lights may be and share a map, in meters.
     * @param kept Whether the light in a slot is the representative of a map already, which counts
     *     {@link #HYSTERESIS} times as important.
     * @return The nodes that get maps, most important first, good until the next cut. Don't modify
     *     the list.
     */
    public List<Node> cut(
            @NonNull Vector3dc eye, int budget, double shareExtent, @NonNull IntPredicate kept) {
        cut.clear();
        if (nodes.isEmpty() || budget <= 0) {
            return cut;
        }
        for (int i = 0; i < nodes.size(); ++i) {
            final Node node = nodes.get(i);
            final double importance = importance(node, eye);
            node.score = kept.test(node.representative.slot) ? importance * HYSTERESIS : importance;
        }
        chosen.clear();
        open.size = 0;
        open.add(0);
        while (open.size > 0 && chosen.size() < budget) {
            final int index = open.poll();
            final Node node = nodes.get(index);
            if (node.isLeaf() || node.extent() <= shareExtent) {
                chosen.addInt(index);
            } else {
                open.add(node.left);
                open.add(node.right);
            }
        }
        // With budget to spare, split shared maps, most important first
        shared.size = 0;
        for (int i = 0; i < chosen.size(); ++i) {
            if (!nodes.get(chosen.getInt(i)).isLeaf()) {
                shared.add(chosen.getInt(i));
            }
        }
        while (shared.size > 0 && chosen.size() < budget) {
            final int index = shared.poll();
            chosen.removeInt(index);
            choose(nodes.get(index).left);
            choose(nodes.get(index).right);
        }
        shared.size = 0;
        for (int i = 0; i < chosen.size(); ++i) {
            shared.add(chosen.getInt(i));
        }
        while (shared.size > 0) {
            cut.add(nodes.get(shared.poll()));
        }
        return cut;
    }

    /**
     * Choose half of a shared map that was split, which can be split itself if it is shared.
     *
     * @param index The node.
     */
    private void choose(int index) {
        chosen.addInt(index);
        if (!nodes.get(index).isLeaf()) {
            shared.add(index);
        }
    }
}
