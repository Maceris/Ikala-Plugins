package com.ikalagaming.graphics.vulkan;

import lombok.Getter;
import lombok.NonNull;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * A binary tree over one frame's point lights and spotlights, for lightcuts: {@code
 * light_cull.comp} lists a group of lights far from a cluster as one light, splitting the groups
 * that matter most until the cluster's list is full or the rest are too faint to matter.
 *
 * <p>Lights are sorted along a Morton curve through their world positions, so the tree's shape
 * stays put while the camera moves, and each group splits where the highest bit of its lights'
 * codes first differs (Karras 2012). Each group is written twice: as a node of the tree, and as a
 * merged light after the real ones in the lights buffer, standing at the intensity weighted center
 * of its lights with all of their intensity, so the light stage shades it like any other light.
 * Standing at one of its lights instead, as lightcuts do, shades it lopsided from far away, and
 * neighboring clusters that merge differently show seams. Spotlights and lights with shadow maps
 * never merge.
 *
 * <p>Pure Java, filled and built on the render thread with no allocation once the arrays have
 * grown, so it is tested without a GPU.
 */
public final class LightHierarchy {

    /** Marks a child that is a light rather than another group. */
    public static final int LEAF = 1 << 31;

    /** A group that holds a spotlight or a light with a shadow map, so it always splits. */
    public static final int FLAG_MUST_SPLIT = 1;

    /**
     * The fewest lights that get a tree. With fewer, testing each light against each cluster is
     * cheaper and exact: at 200 lights culling took 0.03 ms that way against 0.09 ms with the tree,
     * the two tied at about 1,000, and at 2,000 the tree saved 0.4 ms a frame.
     */
    public static final int MIN_LIGHTS = 1024;

    /** Bits of the Morton code per axis. */
    private static final int MORTON_BITS = 10;

    /** The largest quantized coordinate. */
    private static final int MORTON_MAX = (1 << MORTON_BITS) - 1;

    /** Lights the arrays start with room for. */
    private static final int INITIAL_CAPACITY = 256;

    /** How many lights were added. */
    @Getter private int lightCount;

    /** How many groups the last build made, one less than the lights, or 0 for one light. */
    @Getter private int nodeCount;

    /**
     * The top of the tree: a group, or a light marked with {@link #LEAF}. Meaningless without
     * lights.
     */
    @Getter private int root;

    // Per light, in the order added
    private float[] viewX = new float[INITIAL_CAPACITY];
    private float[] viewY = new float[INITIAL_CAPACITY];
    private float[] viewZ = new float[INITIAL_CAPACITY];
    private double[] worldX = new double[INITIAL_CAPACITY];
    private double[] worldY = new double[INITIAL_CAPACITY];
    private double[] worldZ = new double[INITIAL_CAPACITY];
    private float[] range = new float[INITIAL_CAPACITY];
    private float[] intensity = new float[INITIAL_CAPACITY];
    private float[] red = new float[INITIAL_CAPACITY];
    private float[] green = new float[INITIAL_CAPACITY];
    private float[] blue = new float[INITIAL_CAPACITY];
    private int[] lightFlags = new int[INITIAL_CAPACITY];
    private boolean[] mustSplit = new boolean[INITIAL_CAPACITY];

    // Morton code in the high half, light index in the low half, sorted
    private long[] keys = new long[INITIAL_CAPACITY];

    // Per group, in the order made
    private int[] left = new int[INITIAL_CAPACITY];
    private int[] right = new int[INITIAL_CAPACITY];
    private float[] boxMin = new float[INITIAL_CAPACITY * 3];
    private float[] boxMax = new float[INITIAL_CAPACITY * 3];
    private float[] nodeRange = new float[INITIAL_CAPACITY];
    private float[] nodeIntensity = new float[INITIAL_CAPACITY];
    private float[] nodePower = new float[INITIAL_CAPACITY];
    private float[] nodeRed = new float[INITIAL_CAPACITY];
    private float[] nodeGreen = new float[INITIAL_CAPACITY];
    private float[] nodeBlue = new float[INITIAL_CAPACITY];
    // Positions times intensity, summed, x, y and z
    private float[] weighted = new float[INITIAL_CAPACITY * 3];
    private int[] representative = new int[INITIAL_CAPACITY];
    private int[] nodeFlags = new int[INITIAL_CAPACITY];
    private int[] nodeLightFlags = new int[INITIAL_CAPACITY];

    /** Forget the last frame's lights. */
    public void clear() {
        lightCount = 0;
        nodeCount = 0;
        root = 0;
    }

    /**
     * Add a light, in the order of the lights buffer.
     *
     * @param view Its position in view space, x, y and z.
     * @param world Its position in the world, x, y and z.
     * @param reach How far it reaches, in meters.
     * @param power Its pre-exposed intensity.
     * @param color Its color, red, green and blue.
     * @param flags Its light flags, such as moved, which a group gets if any of its lights has.
     * @param alwaysSplit Whether groups holding it must always split: a spotlight, or a light with
     *     a shadow map.
     */
    public void add(
            float @NonNull [] view,
            double @NonNull [] world,
            float reach,
            float power,
            float @NonNull [] color,
            int flags,
            boolean alwaysSplit) {
        if (lightCount == viewX.length) {
            growLights(lightCount * 2);
        }
        final int i = lightCount++;
        viewX[i] = view[0];
        viewY[i] = view[1];
        viewZ[i] = view[2];
        worldX[i] = world[0];
        worldY[i] = world[1];
        worldZ[i] = world[2];
        range[i] = reach;
        intensity[i] = power;
        red[i] = color[0];
        green[i] = color[1];
        blue[i] = color[2];
        lightFlags[i] = flags;
        mustSplit[i] = alwaysSplit;
    }

    /** Build the tree over the lights added since {@link #clear()}. */
    public void build() {
        nodeCount = 0;
        if (lightCount == 0) {
            return;
        }
        if (left.length < lightCount) {
            growNodes(lightCount);
        }
        sortByMorton();
        root = build(0, lightCount - 1);
    }

    /**
     * The luminance of a light's color times its intensity, how {@code light_cull.comp} weighs
     * lights.
     *
     * @param light The light, by its order added.
     * @return The power.
     */
    public float power(int light) {
        return intensity[light] * luminance(red[light], green[light], blue[light]);
    }

    /**
     * The luminance of a color, with the weights {@code clusters.glsl} uses.
     *
     * @param r Red.
     * @param g Green.
     * @param b Blue.
     * @return The luminance.
     */
    public static float luminance(float r, float g, float b) {
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    /**
     * A group's first child.
     *
     * @param node The group.
     * @return Another group, or a light marked with {@link #LEAF}.
     */
    public int left(int node) {
        return left[node];
    }

    /**
     * A group's second child.
     *
     * @param node The group.
     * @return Another group, or a light marked with {@link #LEAF}.
     */
    public int right(int node) {
        return right[node];
    }

    /**
     * A group's brightest light.
     *
     * @param node The group.
     * @return The light, by its order added.
     */
    public int representative(int node) {
        return representative[node];
    }

    /**
     * The total pre-exposed intensity of a group's lights.
     *
     * @param node The group.
     * @return The intensity.
     */
    public float intensity(int node) {
        return nodeIntensity[node];
    }

    /**
     * How far a group's farthest reaching light reaches.
     *
     * @param node The group.
     * @return The range, in meters.
     */
    public float range(int node) {
        return nodeRange[node];
    }

    /**
     * A group's flags.
     *
     * @param node The group.
     * @return {@link #FLAG_MUST_SPLIT} or 0.
     */
    public int flags(int node) {
        return nodeFlags[node];
    }

    /**
     * The radius of the sphere around a group's lights, around the center of their box.
     *
     * @param node The group.
     * @return The radius, in meters.
     */
    public float radius(int node) {
        final int at = node * 3;
        final float dx = boxMax[at] - boxMin[at];
        final float dy = boxMax[at + 1] - boxMin[at + 1];
        final float dz = boxMax[at + 2] - boxMin[at + 2];
        return 0.5f * (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Write the merged lights after the real ones, in the light struct layout.
     *
     * @param buffer The lights buffer, with the real lights already in it.
     */
    public void writeMergedLights(@NonNull ByteBuffer buffer) {
        final int size = ShaderBindings.Light.LightStruct.SIZEOF;
        for (int node = 0; node < nodeCount; ++node) {
            final int offset = (lightCount + node) * size;
            for (int axis = 0; axis < 3; ++axis) {
                buffer.putFloat(
                        offset + ShaderBindings.Light.LightStruct.POSITION + axis * Float.BYTES,
                        center(node, axis));
            }
            buffer.putFloat(offset + ShaderBindings.Light.LightStruct.RANGE, mergedRange(node));
            final float total = nodeIntensity[node];
            final float scale = total > 0 ? 1 / total : 0;
            buffer.putFloat(offset + ShaderBindings.Light.LightStruct.COLOR, nodeRed[node] * scale);
            buffer.putFloat(
                    offset + ShaderBindings.Light.LightStruct.COLOR + Float.BYTES,
                    nodeGreen[node] * scale);
            buffer.putFloat(
                    offset + ShaderBindings.Light.LightStruct.COLOR + 2 * Float.BYTES,
                    nodeBlue[node] * scale);
            buffer.putFloat(offset + ShaderBindings.Light.LightStruct.INTENSITY, total);
            for (int axis = 0; axis < 3; ++axis) {
                buffer.putFloat(
                        offset + ShaderBindings.Light.LightStruct.DIRECTION + axis * Float.BYTES,
                        0);
            }
            buffer.putFloat(offset + ShaderBindings.Light.LightStruct.COS_OUTER, 0);
            buffer.putFloat(offset + ShaderBindings.Light.LightStruct.COS_INNER, 0);
            buffer.putInt(offset + ShaderBindings.Light.LightStruct.TYPE, 0);
            buffer.putInt(offset + ShaderBindings.Light.LightStruct.SHADOW_MAP, -1);
            buffer.putInt(offset + ShaderBindings.Light.LightStruct.FLAGS, nodeLightFlags[node]);
        }
    }

    /**
     * Write the groups in the tree node layout of {@code light_tree.glsl}.
     *
     * @param buffer The tree buffer.
     */
    public void writeNodes(@NonNull ByteBuffer buffer) {
        final int size = ShaderBindings.LightTreeNode.SIZEOF;
        for (int node = 0; node < nodeCount; ++node) {
            final int offset = node * size;
            final int at = node * 3;
            for (int axis = 0; axis < 3; ++axis) {
                buffer.putFloat(
                        offset + ShaderBindings.LightTreeNode.CENTER + axis * Float.BYTES,
                        0.5f * (boxMin[at + axis] + boxMax[at + axis]));
            }
            buffer.putFloat(offset + ShaderBindings.LightTreeNode.RADIUS, radius(node));
            buffer.putFloat(offset + ShaderBindings.LightTreeNode.RANGE, nodeRange[node]);
            buffer.putFloat(offset + ShaderBindings.LightTreeNode.POWER, nodePower[node]);
            buffer.putInt(offset + ShaderBindings.LightTreeNode.LEFT, left[node]);
            buffer.putInt(offset + ShaderBindings.LightTreeNode.RIGHT, right[node]);
            buffer.putInt(offset + ShaderBindings.LightTreeNode.FLAGS, nodeFlags[node]);
        }
    }

    /**
     * Where a group's merged light stands: the center of its lights, weighted by intensity, or the
     * center of their box if they are all dark.
     *
     * @param node The group.
     * @param axis 0 for x, 1 for y, 2 for z.
     * @return The coordinate, in view space.
     */
    public float center(int node, int axis) {
        final int at = node * 3 + axis;
        final float middle = 0.5f * (boxMin[at] + boxMax[at]);
        if (nodeIntensity[node] <= 0) {
            return middle;
        }
        // Rounding can push it a hair outside the box
        return Math.clamp(weighted[at] / nodeIntensity[node], boxMin[at], boxMax[at]);
    }

    /**
     * How far a merged light must reach from its center to cover where all of its lights reach.
     *
     * @param node The group.
     * @return The range, in meters.
     */
    public float mergedRange(int node) {
        final int at = node * 3;
        // The farthest corner of the box from the center, plus the longest reach
        float squared = 0;
        for (int axis = 0; axis < 3; ++axis) {
            final float center = center(node, axis);
            final float far = Math.max(center - boxMin[at + axis], boxMax[at + axis] - center);
            squared += far * far;
        }
        return (float) Math.sqrt(squared) + nodeRange[node];
    }

    /** Sort the lights along a Morton curve through the box around their world positions. */
    private void sortByMorton() {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < lightCount; ++i) {
            minX = Math.min(minX, worldX[i]);
            minY = Math.min(minY, worldY[i]);
            minZ = Math.min(minZ, worldZ[i]);
            maxX = Math.max(maxX, worldX[i]);
            maxY = Math.max(maxY, worldY[i]);
            maxZ = Math.max(maxZ, worldZ[i]);
        }
        // The same scale on every axis, so the cells are cubes
        final double extent = Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ));
        final double scale = extent > 0 ? MORTON_MAX / extent : 0;
        for (int i = 0; i < lightCount; ++i) {
            final long code =
                    morton(
                            quantize((worldX[i] - minX) * scale),
                            quantize((worldY[i] - minY) * scale),
                            quantize((worldZ[i] - minZ) * scale));
            keys[i] = code << Integer.SIZE | i;
        }
        Arrays.sort(keys, 0, lightCount);
    }

    private static int quantize(double value) {
        return (int) Math.clamp(Math.round(value), 0, MORTON_MAX);
    }

    /**
     * Interleave three 10 bit coordinates, x in the lowest bit.
     *
     * @param x The x coordinate.
     * @param y The y coordinate.
     * @param z The z coordinate.
     * @return The 30 bit code.
     */
    static long morton(int x, int y, int z) {
        return spread(x) | spread(y) << 1 | spread(z) << 2;
    }

    /**
     * Spread 10 bits out to every third bit.
     *
     * @param value The bits.
     * @return The spread bits.
     */
    private static long spread(int value) {
        long v = value & MORTON_MAX;
        v = (v | v << 16) & 0x030000FFL;
        v = (v | v << 8) & 0x0300F00FL;
        v = (v | v << 4) & 0x030C30C3L;
        v = (v | v << 2) & 0x09249249L;
        return v;
    }

    /**
     * Build the group over a run of sorted lights, its children first.
     *
     * @param first The first sorted light.
     * @param last The last sorted light, inclusive.
     * @return The group, or a light marked with {@link #LEAF}.
     */
    private int build(int first, int last) {
        if (first == last) {
            return LEAF | (int) keys[first];
        }
        final int split = findSplit(first, last);
        final int node = nodeCount++;
        final int a = build(first, split);
        final int b = build(split + 1, last);
        left[node] = a;
        right[node] = b;
        combine(node, a, b);
        return node;
    }

    /**
     * Where a run of sorted keys splits: the last key that agrees with the first on the highest bit
     * where the first and last differ. Keys are unique, as they hold the light's index.
     *
     * @param first The first key.
     * @param last The last key, inclusive.
     * @return The last key of the first half.
     */
    private int findSplit(int first, int last) {
        final long firstKey = keys[first];
        final int common = Long.numberOfLeadingZeros(firstKey ^ keys[last]);
        int split = first;
        int step = last - first;
        do {
            step = (step + 1) >> 1;
            final int candidate = split + step;
            if (candidate < last
                    && Long.numberOfLeadingZeros(firstKey ^ keys[candidate]) > common) {
                split = candidate;
            }
        } while (step > 1);
        return split;
    }

    /**
     * Fill in a group from its two children.
     *
     * @param node The group.
     * @param a Its first child.
     * @param b Its second child.
     */
    private void combine(int node, int a, int b) {
        final int at = node * 3;
        boxMin[at] = Float.POSITIVE_INFINITY;
        boxMin[at + 1] = Float.POSITIVE_INFINITY;
        boxMin[at + 2] = Float.POSITIVE_INFINITY;
        boxMax[at] = Float.NEGATIVE_INFINITY;
        boxMax[at + 1] = Float.NEGATIVE_INFINITY;
        boxMax[at + 2] = Float.NEGATIVE_INFINITY;
        nodeRange[node] = 0;
        nodeIntensity[node] = 0;
        nodePower[node] = 0;
        nodeRed[node] = 0;
        nodeGreen[node] = 0;
        nodeBlue[node] = 0;
        weighted[at] = 0;
        weighted[at + 1] = 0;
        weighted[at + 2] = 0;
        nodeFlags[node] = 0;
        nodeLightFlags[node] = 0;
        representative[node] = -1;
        addChild(node, a);
        addChild(node, b);
    }

    /**
     * Add a child's lights to a group, taking its brightest light as the group's if it is brighter.
     *
     * @param node The group.
     * @param child The child, a group or a light marked with {@link #LEAF}.
     */
    private void addChild(int node, int child) {
        final int at = node * 3;
        final int rep;
        if ((child & LEAF) != 0) {
            final int light = child & ~LEAF;
            rep = light;
            for (int axis = 0; axis < 3; ++axis) {
                final float position = viewPosition(light, axis);
                boxMin[at + axis] = Math.min(boxMin[at + axis], position);
                boxMax[at + axis] = Math.max(boxMax[at + axis], position);
                weighted[at + axis] += position * intensity[light];
            }
            nodeRange[node] = Math.max(nodeRange[node], range[light]);
            nodeIntensity[node] += intensity[light];
            nodePower[node] += power(light);
            nodeRed[node] += red[light] * intensity[light];
            nodeGreen[node] += green[light] * intensity[light];
            nodeBlue[node] += blue[light] * intensity[light];
            nodeLightFlags[node] |= lightFlags[light];
            if (mustSplit[light]) {
                nodeFlags[node] |= FLAG_MUST_SPLIT;
            }
        } else {
            final int c = child * 3;
            rep = representative[child];
            for (int axis = 0; axis < 3; ++axis) {
                boxMin[at + axis] = Math.min(boxMin[at + axis], boxMin[c + axis]);
                boxMax[at + axis] = Math.max(boxMax[at + axis], boxMax[c + axis]);
                weighted[at + axis] += weighted[c + axis];
            }
            nodeRange[node] = Math.max(nodeRange[node], nodeRange[child]);
            nodeIntensity[node] += nodeIntensity[child];
            nodePower[node] += nodePower[child];
            nodeRed[node] += nodeRed[child];
            nodeGreen[node] += nodeGreen[child];
            nodeBlue[node] += nodeBlue[child];
            nodeLightFlags[node] |= nodeLightFlags[child];
            nodeFlags[node] |= nodeFlags[child];
        }
        final int current = representative[node];
        if (current < 0 || power(rep) > power(current)) {
            representative[node] = rep;
        }
    }

    private float viewPosition(int light, int axis) {
        return switch (axis) {
            case 0 -> viewX[light];
            case 1 -> viewY[light];
            default -> viewZ[light];
        };
    }

    private void growLights(int capacity) {
        viewX = Arrays.copyOf(viewX, capacity);
        viewY = Arrays.copyOf(viewY, capacity);
        viewZ = Arrays.copyOf(viewZ, capacity);
        worldX = Arrays.copyOf(worldX, capacity);
        worldY = Arrays.copyOf(worldY, capacity);
        worldZ = Arrays.copyOf(worldZ, capacity);
        range = Arrays.copyOf(range, capacity);
        intensity = Arrays.copyOf(intensity, capacity);
        red = Arrays.copyOf(red, capacity);
        green = Arrays.copyOf(green, capacity);
        blue = Arrays.copyOf(blue, capacity);
        lightFlags = Arrays.copyOf(lightFlags, capacity);
        mustSplit = Arrays.copyOf(mustSplit, capacity);
        keys = Arrays.copyOf(keys, capacity);
    }

    private void growNodes(int capacity) {
        left = new int[capacity];
        right = new int[capacity];
        boxMin = new float[capacity * 3];
        boxMax = new float[capacity * 3];
        nodeRange = new float[capacity];
        nodeIntensity = new float[capacity];
        nodePower = new float[capacity];
        nodeRed = new float[capacity];
        nodeGreen = new float[capacity];
        nodeBlue = new float[capacity];
        weighted = new float[capacity * 3];
        representative = new int[capacity];
        nodeFlags = new int[capacity];
        nodeLightFlags = new int[capacity];
    }
}
