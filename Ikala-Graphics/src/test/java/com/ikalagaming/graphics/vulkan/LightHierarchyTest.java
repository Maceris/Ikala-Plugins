package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/** The light tree lightcuts are taken from. */
class LightHierarchyTest {

    private static final float[] WHITE = {1, 1, 1};

    /**
     * Add a light at the same place in the view and the world.
     *
     * @param tree The tree.
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @param power Its intensity.
     * @param alwaysSplit Whether its groups must split.
     */
    private static void add(
            LightHierarchy tree, float x, float y, float z, float power, boolean alwaysSplit) {
        tree.add(new float[] {x, y, z}, new double[] {x, y, z}, 4, power, WHITE, 0, alwaysSplit);
    }

    /**
     * The lights under a child, by their order added.
     *
     * @param tree The tree.
     * @param child A group, or a light marked as a leaf.
     * @param into Where to add them.
     */
    private static void leaves(LightHierarchy tree, int child, List<Integer> into) {
        if ((child & LightHierarchy.LEAF) != 0) {
            into.add(child & ~LightHierarchy.LEAF);
            return;
        }
        leaves(tree, tree.left(child), into);
        leaves(tree, tree.right(child), into);
    }

    @Test
    void mortonCodesInterleaveTheAxes() {
        assertEquals(1, LightHierarchy.morton(1, 0, 0));
        assertEquals(2, LightHierarchy.morton(0, 1, 0));
        assertEquals(4, LightHierarchy.morton(0, 0, 1));
        assertEquals(8, LightHierarchy.morton(2, 0, 0));
        assertEquals((1L << 30) - 1, LightHierarchy.morton(1023, 1023, 1023));
    }

    @Test
    void everyLightIsALeafOnceAndGroupsAddUp() {
        final LightHierarchy tree = new LightHierarchy();
        final SplittableRandom random = new SplittableRandom(7);
        final int count = 1000;
        for (int i = 0; i < count; ++i) {
            add(
                    tree,
                    (float) random.nextDouble(-50, 50),
                    (float) random.nextDouble(0, 10),
                    (float) random.nextDouble(-50, 50),
                    (float) random.nextDouble(0.1, 2),
                    false);
        }
        tree.build();
        assertEquals(count - 1, tree.getNodeCount());
        assertEquals(0, tree.getRoot(), "The first group made is the top");

        final List<Integer> all = new ArrayList<>();
        leaves(tree, tree.getRoot(), all);
        assertEquals(count, all.size());
        assertEquals(count, all.stream().distinct().count());

        for (int node = 0; node < tree.getNodeCount(); ++node) {
            final List<Integer> under = new ArrayList<>();
            leaves(tree, node, under);
            float total = 0;
            int brightest = under.getFirst();
            for (int light : under) {
                total += tree.power(light);
                if (tree.power(light) > tree.power(brightest)) {
                    brightest = light;
                }
            }
            assertEquals(total, tree.intensity(node), total * 1e-4f, "Group " + node);
            assertEquals(
                    tree.power(brightest), tree.power(tree.representative(node)), "Group " + node);
            assertEquals(4, tree.range(node));
        }
    }

    @Test
    void mergedLightsReachWhereTheirLightsDo() {
        final LightHierarchy tree = new LightHierarchy();
        final float[][] places = {{0, 0, 0}, {3, 0, 1}, {-2, 5, 0}, {8, 1, -4}, {1, 1, 1}};
        for (float[] place : places) {
            add(tree, place[0], place[1], place[2], 1, false);
        }
        tree.build();
        for (int node = 0; node < tree.getNodeCount(); ++node) {
            final List<Integer> under = new ArrayList<>();
            leaves(tree, node, under);
            final float[] center = {
                tree.center(node, 0), tree.center(node, 1), tree.center(node, 2)
            };
            for (int light : under) {
                final float[] at = places[light];
                final double apart =
                        Math.sqrt(
                                Math.pow(at[0] - center[0], 2)
                                        + Math.pow(at[1] - center[1], 2)
                                        + Math.pow(at[2] - center[2], 2));
                assertTrue(apart + 4 <= tree.mergedRange(node) + 1e-4, "Group " + node);
                assertTrue(apart <= 2 * tree.radius(node) + 1e-4, "Group " + node);
            }
        }
    }

    @Test
    void farApartGroupsSplitFirst() {
        final LightHierarchy tree = new LightHierarchy();
        for (int i = 0; i < 8; ++i) {
            add(tree, i * 0.5f, 0, 0, 1, false);
            add(tree, 100 + i * 0.5f, 0, 0, 1, false);
        }
        tree.build();
        final List<Integer> first = new ArrayList<>();
        final List<Integer> second = new ArrayList<>();
        leaves(tree, tree.left(tree.getRoot()), first);
        leaves(tree, tree.right(tree.getRoot()), second);
        assertEquals(8, first.size());
        assertEquals(8, second.size());
        final boolean firstNear = first.getFirst() % 2 == 0;
        for (int light : first) {
            assertEquals(firstNear, light % 2 == 0, "Each side holds one row");
        }
    }

    @Test
    void groupsWithSpotlightsMustSplit() {
        final LightHierarchy tree = new LightHierarchy();
        add(tree, 0, 0, 0, 1, false);
        add(tree, 1, 0, 0, 1, false);
        add(tree, 50, 0, 0, 1, false);
        add(tree, 51, 0, 0, 1, true);
        tree.build();
        final int root = tree.getRoot();
        assertEquals(LightHierarchy.FLAG_MUST_SPLIT, tree.flags(root));
        int plain = tree.left(root);
        int spot = tree.right(root);
        final List<Integer> under = new ArrayList<>();
        leaves(tree, plain, under);
        if (under.contains(3)) {
            final int swap = plain;
            plain = spot;
            spot = swap;
        }
        assertEquals(0, tree.flags(plain));
        assertEquals(LightHierarchy.FLAG_MUST_SPLIT, tree.flags(spot));
    }

    @Test
    void oneLightIsALeafAndNoneIsEmpty() {
        final LightHierarchy tree = new LightHierarchy();
        tree.build();
        assertEquals(0, tree.getNodeCount());
        add(tree, 1, 2, 3, 1, false);
        tree.build();
        assertEquals(0, tree.getNodeCount());
        assertEquals(LightHierarchy.LEAF, tree.getRoot());

        tree.clear();
        for (int i = 0; i < 600; ++i) {
            add(tree, i, 0, 0, 1, false);
        }
        tree.build();
        assertEquals(599, tree.getNodeCount(), "Grows past its first arrays");
    }

    @Test
    void mergedLightsFollowTheRealOnes() {
        final LightHierarchy tree = new LightHierarchy();
        tree.add(
                new float[] {1, 2, 3},
                new double[] {0, 0, 0},
                4,
                1,
                new float[] {1, 0, 0},
                0,
                false);
        tree.add(
                new float[] {2, 2, 3},
                new double[] {1, 0, 0},
                6,
                3,
                new float[] {0, 0, 1},
                ShaderBindings.Light.LightStruct.FLAG_MOVED,
                false);
        tree.build();
        final int size = ShaderBindings.Light.LightStruct.SIZEOF;
        final ByteBuffer buffer = ByteBuffer.allocate(3 * size).order(ByteOrder.nativeOrder());
        tree.writeMergedLights(buffer);
        final int merged = 2 * size;
        assertEquals(4, buffer.getFloat(merged + ShaderBindings.Light.LightStruct.INTENSITY));
        assertEquals(0.25f, buffer.getFloat(merged + ShaderBindings.Light.LightStruct.COLOR), 1e-6);
        assertEquals(
                0.75f,
                buffer.getFloat(merged + ShaderBindings.Light.LightStruct.COLOR + 2 * Float.BYTES),
                1e-6);
        assertEquals(
                1.75f,
                buffer.getFloat(merged + ShaderBindings.Light.LightStruct.POSITION),
                1e-6,
                "Stands at the center weighted by intensity");
        assertEquals(-1, buffer.getInt(merged + ShaderBindings.Light.LightStruct.SHADOW_MAP));
        assertEquals(
                ShaderBindings.Light.LightStruct.FLAG_MOVED,
                buffer.getInt(merged + ShaderBindings.Light.LightStruct.FLAGS));
        // From 1.75, the brighter light at 2 reaches 6 past it, the dimmer at 1 only 4
        assertFalse(tree.mergedRange(0) < 6.25f, "Covers where the farther reaching light does");
    }
}
