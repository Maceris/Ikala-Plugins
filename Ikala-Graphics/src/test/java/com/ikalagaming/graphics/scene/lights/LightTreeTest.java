package com.ikalagaming.graphics.scene.lights;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.IntPredicate;

/** How the light tree is built and how its cut spends a shadow map budget. */
class LightTreeTest {

    private static final Vector3d EYE = new Vector3d(0, 2, 0);

    /** For when no light has a map yet. */
    private static final IntPredicate NONE = slot -> false;

    private static final double SHARE = 2;

    /** A room of torches close together, and lone lamps spread out. */
    private static LightTree scene() {
        final LightTree tree = new LightTree();
        int slot = 0;
        // Four torches within a meter of each other, 10 m away
        for (int i = 0; i < 4; ++i) {
            tree.add(slot++, 10 + i * 0.3, 2, 0.2 * i, 1, 8);
        }
        // Lamps 20 m apart, out to 120 m
        for (int i = 1; i <= 6; ++i) {
            tree.add(slot++, -20.0 * i, 3, 5, 2, 10);
        }
        tree.build();
        return tree;
    }

    @Test
    void everyLightIsInExactlyOneLeafAndNodesHoldTheirChildren() {
        final LightTree tree = scene();
        int leaves = 0;
        for (LightTree.Node node : tree.nodes()) {
            if (node.isLeaf()) {
                leaves += 1;
                assertEquals(1, node.getLightCount());
            } else {
                final int children =
                        tree.nodes().get(node.getLeft()).getLightCount()
                                + tree.nodes().get(node.getRight()).getLightCount();
                assertEquals(node.getLightCount(), children);
            }
        }
        assertEquals(tree.lights().size(), leaves);
        assertEquals(tree.lights().size(), tree.nodes().getFirst().getLightCount());
    }

    @Test
    void representativesAreTheBrightestAndMapsReachEveryLight() {
        final LightTree tree = scene();
        for (LightTree.Node node : tree.nodes()) {
            final LightTree.Light center = node.getRepresentative();
            for (int i = 0; i < node.getLightCount(); ++i) {
                final LightTree.Light light = tree.light(node, i);
                assertTrue(light.getIntensity() <= center.getIntensity());
                final double distance =
                        Math.sqrt(
                                Math.pow(light.getX() - center.getX(), 2)
                                        + Math.pow(light.getY() - center.getY(), 2)
                                        + Math.pow(light.getZ() - center.getZ(), 2));
                assertTrue(distance + light.getRange() <= node.getRange() + 1e-9);
            }
        }
    }

    @Test
    void aTightGroupSharesAMapWhenTheBudgetIsShort() {
        final LightTree tree = scene();
        final List<LightTree.Node> cut = tree.cut(EYE, 2, SHARE, NONE);
        assertEquals(2, cut.size());
        // The torches are the nearest and brightest group, sharing one map
        assertEquals(4, cut.getFirst().getLightCount());
        for (LightTree.Node node : cut) {
            assertTrue(node.isLeaf() || node.extent() <= SHARE);
        }
    }

    @Test
    void spareBudgetGivesSharedLightsTheirOwnMaps() {
        final LightTree tree = scene();
        final List<LightTree.Node> cut = tree.cut(EYE, 20, SHARE, NONE);
        assertEquals(tree.lights().size(), cut.size());
        for (LightTree.Node node : cut) {
            assertTrue(node.isLeaf());
        }
    }

    @Test
    void theCutNeverOverlapsOrExceedsTheBudget() {
        final Random random = new Random(3);
        final LightTree tree = new LightTree();
        for (int i = 0; i < 300; ++i) {
            tree.add(
                    i,
                    random.nextDouble() * 200 - 100,
                    random.nextDouble() * 10,
                    random.nextDouble() * 200 - 100,
                    0.5f + random.nextFloat(),
                    4 + random.nextFloat() * 10);
        }
        tree.build();
        for (int budget : new int[] {1, 4, 8, 16}) {
            final List<LightTree.Node> cut = tree.cut(EYE, budget, SHARE, NONE);
            assertTrue(cut.size() <= budget);
            assertFalse(cut.isEmpty(), "Nothing for " + budget);
            final Set<Integer> seen = new HashSet<>();
            for (LightTree.Node node : cut) {
                assertTrue(node.isLeaf() || node.extent() <= SHARE);
                for (int i = 0; i < node.getLightCount(); ++i) {
                    final int slot = tree.light(node, i).getSlot();
                    assertTrue(seen.add(slot), "Light " + slot + " in two maps");
                }
            }
            // Most important first
            for (int i = 1; i < cut.size(); ++i) {
                assertTrue(
                        LightTree.importance(cut.get(i - 1), EYE) * LightTree.HYSTERESIS
                                >= LightTree.importance(cut.get(i), EYE));
            }
        }
    }

    @Test
    void keptMapsWinCloseCalls() {
        final LightTree tree = new LightTree();
        tree.add(0, 10, 2, 0, 1, 8);
        tree.add(1, -10.5, 2, 0, 1, 8);
        tree.build();
        assertEquals(0, slotOf(tree.cut(EYE, 1, SHARE, NONE)));
        // The farther one keeps its map while it is close enough
        assertEquals(1, slotOf(tree.cut(EYE, 1, SHARE, slot -> slot == 1)));
    }

    private static int slotOf(List<LightTree.Node> cut) {
        return cut.getFirst().getRepresentative().getSlot();
    }

    /** A cleared tree starts over, however many lights it had before. */
    @Test
    void aTreeCanBeBuiltAgain() {
        final LightTree tree = scene();
        tree.cut(EYE, 20, SHARE, NONE);
        tree.clear();
        tree.add(7, 1, 2, 3, 1, 8);
        tree.build();
        assertEquals(1, tree.nodes().size());
        assertEquals(7, slotOf(tree.cut(EYE, 20, SHARE, NONE)));
        tree.clear();
        tree.build();
        assertTrue(tree.cut(EYE, 20, SHARE, NONE).isEmpty());
    }
}
