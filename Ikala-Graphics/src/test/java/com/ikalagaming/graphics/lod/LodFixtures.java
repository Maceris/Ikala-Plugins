package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.benchmark.BlockMeshes;
import com.ikalagaming.graphics.benchmark.SyntheticSections;
import com.ikalagaming.graphics.benchmark.SyntheticTerrain;

import lombok.NonNull;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * What the LOD tests share: synthetic terrain baked into sections, stores over them, the views cuts
 * are taken from, and the checks on DAGs and cuts. Fast tests use these too, so they live here
 * rather than in a slow test class.
 */
final class LodFixtures {

    /** Section size. */
    static final int SECTION = SyntheticTerrain.SECTION;

    /** Screen pixels per unit at distance 1: 1080 pixels high, 60 degrees. */
    static final double PIXELS = 1080 / (2 * Math.tan(Math.toRadians(30)));

    /** Options for a test build, on two threads, without visibility to keep it quick. */
    static final DagBuilder.Options OPTIONS = new DagBuilder.Options(0.5, false, 2, false, 0);

    /** The seed for the synthetic terrain. */
    private static final long SEED = 12_345;

    /** How many random cuts {@link #assertCutsCrackFree} checks. */
    private static final int CRACK_CUTS = 200;

    private LodFixtures() {}

    /**
     * The block sources, built without a GPU the first time they are asked for, so tests that only
     * use the other fixtures don't pay for them.
     */
    private static final class Sources {
        /** The sources. */
        static final BakeSource[] SOURCES = BlockMeshes.sources(BlockMeshes.create());

        private Sources() {}
    }

    /**
     * Bake some columns of synthetic terrain into one opaque mesh per section.
     *
     * @param columns Columns along x and z.
     * @return The meshes, each with its section's origin.
     */
    static List<LodMesh> terrain(int columns) {
        return blocks(SyntheticTerrain.Recipe.TERRAIN, columns);
    }

    /**
     * Bake some columns of a synthetic recipe into one opaque mesh per section, each block type its
     * own material.
     *
     * @param recipe The recipe.
     * @param columns Columns along x and z.
     * @return The meshes, each with its section's origin.
     */
    static List<LodMesh> blocks(SyntheticTerrain.@NonNull Recipe recipe, int columns) {
        final int[] materials = new int[SyntheticTerrain.BLOCK_TYPES];
        for (int block = 0; block < materials.length; ++block) {
            materials[block] = block;
        }
        return SyntheticSections.bake(recipe, SEED, columns, Sources.SOURCES, materials);
    }

    /**
     * Where a section mesh is.
     *
     * @param mesh The mesh.
     * @return Its position, in sections.
     */
    static LodStore.SectionPos position(LodMesh mesh) {
        final double[] origin = mesh.getOrigin();
        return new LodStore.SectionPos(
                Math.floorDiv((int) origin[0], SECTION),
                Math.floorDiv((int) origin[1], SECTION),
                Math.floorDiv((int) origin[2], SECTION));
    }

    /**
     * A store of sections in one-section cells, not yet built.
     *
     * @param sections The sections.
     * @param cache The cache, or null.
     * @return The store.
     */
    static LodStore store(List<LodMesh> sections, LodCache cache) {
        final LodStore store = new LodStore(new double[3], SECTION, 1, 4, OPTIONS, cache);
        for (LodMesh mesh : sections) {
            store.put(position(mesh), mesh);
        }
        return store;
    }

    /**
     * The highest level each cluster of a DAG stands at: its consuming group's level, or the top
     * level for a root.
     *
     * @param dag The DAG.
     * @return The levels, by cluster.
     */
    static int[] highestLevels(LodDag dag) {
        final int[] highest = new int[dag.clusters().size()];
        for (int i = 0; i < highest.length; ++i) {
            final int group = dag.consumer(i);
            highest[i] = group < 0 ? dag.getLevels() - 1 : dag.groups().get(group).level();
        }
        return highest;
    }

    /**
     * Each cluster's coverage volume.
     *
     * @param dag The DAG.
     * @return The volumes, by cluster, null where a cluster has none.
     */
    static List<CoverageVolume> volumes(LodDag dag) {
        final List<CoverageVolume> volumes = new ArrayList<>(dag.clusters().size());
        for (int i = 0; i < dag.clusters().size(); ++i) {
            volumes.add(dag.volumeOf(i));
        }
        return volumes;
    }

    /**
     * A view from around and above terrain: anywhere from a size before it to a size past it along
     * x and z, and up to a size above the ground.
     *
     * @param random The randomness.
     * @param size The terrain's size along x and z.
     * @return The view.
     */
    static LodCut.View viewAbove(Random random, double size) {
        return new LodCut.View(
                (random.nextDouble() * 3 - 1) * size,
                random.nextDouble() * size,
                (random.nextDouble() * 3 - 1) * size,
                PIXELS);
    }

    /**
     * A view from anywhere around terrain, above or below its ground.
     *
     * @param random The randomness.
     * @param size The terrain's size along x and z.
     * @return The view.
     */
    static LodCut.View viewAround(Random random, double size) {
        return new LodCut.View(
                random.nextDouble() * 3 * size - size,
                random.nextDouble() * 3 * size - size / 2,
                random.nextDouble() * 3 * size - size,
                PIXELS);
    }

    /**
     * Check 200 random cuts of a DAG for cracks, from views around, above and below it.
     *
     * @param dag The DAG.
     * @param columns Columns of sections it covers along x and z.
     */
    static void assertCutsCrackFree(LodDag dag, int columns) {
        final double size = columns * SECTION;
        final CrackCheck check = new CrackCheck(dag);
        Random random = new Random(99);
        for (int cut = 0; cut < CRACK_CUTS; ++cut) {
            final LodCut.View view = viewAround(random, size);
            final double threshold = 0.25 + random.nextDouble() * 16;
            assertCrackFree(check, LodCut.select(dag, view, threshold), "Cut " + cut);
        }
    }

    /**
     * Check a cut has no cracks and draws nothing twice.
     *
     * @param check The check for its DAG.
     * @param drawn Whether each cluster is drawn.
     * @param what Which cut it is, for messages.
     */
    static void assertCrackFree(CrackCheck check, boolean[] drawn, String what) {
        final CrackCheck.Result result = check.check(drawn);
        assertTrue(
                result.isClean(),
                () ->
                        what
                                + ": "
                                + result.openEdges().size()
                                + " cracks, "
                                + result.overdrawnEdges().size()
                                + " edges drawn twice");
    }

    /**
     * Check a group's error is at least each of its children's, and its sphere holds theirs.
     *
     * @param dag The DAG.
     */
    static void assertSaturated(LodDag dag) {
        assertFalse(dag.groups().isEmpty(), "Nothing was simplified");
        for (LodDag.Group group : dag.groups()) {
            for (int child : group.children()) {
                final LodDag.Cluster cluster = dag.clusters().get(child);
                assertTrue(group.error() >= cluster.error(), "Group " + group.id());
                final double[] outer = group.bound();
                final double[] inner = cluster.bound();
                final double apart =
                        Vector3d.distance(
                                outer[0], outer[1], outer[2], inner[0], inner[1], inner[2]);
                assertTrue(apart + inner[3] <= outer[3] + 1e-6, "Group " + group.id() + " sphere");
            }
        }
    }

    /**
     * Check two DAGs are the same in every field a file keeps.
     *
     * @param expected One DAG.
     * @param actual The other.
     */
    static void assertSameDag(LodDag expected, LodDag actual) {
        assertSameBuild(expected, actual);
        for (int i = 0; i < expected.groups().size(); ++i) {
            assertEquals(
                    expected.groups().get(i).buildNanos(), actual.groups().get(i).buildNanos());
        }
    }

    /**
     * Check two builds came out the same in everything but how long they took.
     *
     * @param expected One DAG.
     * @param actual The other.
     */
    static void assertSameBuild(LodDag expected, LodDag actual) {
        assertArrayEquals(expected.getOrigin(), actual.getOrigin());
        assertEquals(expected.getLeafEdge(), actual.getLeafEdge());
        assertEquals(expected.getStopReason(), actual.getStopReason());
        assertEquals(expected.clusters().size(), actual.clusters().size());
        for (int i = 0; i < expected.clusters().size(); ++i) {
            final LodDag.Cluster a = expected.clusters().get(i);
            final LodDag.Cluster b = actual.clusters().get(i);
            assertEquals(a.id(), b.id());
            assertEquals(a.level(), b.level());
            assertArrayEquals(a.corners(), b.corners());
            assertArrayEquals(a.materials(), b.materials());
            assertArrayEquals(a.visibility(), b.visibility());
            assertArrayEquals(a.attributes(), b.attributes());
            assertEquals(a.error(), b.error());
            assertArrayEquals(a.bound(), b.bound());
            assertArrayEquals(a.tight(), b.tight());
            assertEquals(a.producer(), b.producer());
            assertEquals(a.section(), b.section());
            assertEquals(expected.consumer(i), actual.consumer(i));
        }
        assertEquals(expected.groups().size(), actual.groups().size());
        for (int i = 0; i < expected.groups().size(); ++i) {
            final LodDag.Group a = expected.groups().get(i);
            final LodDag.Group b = actual.groups().get(i);
            assertEquals(a.id(), b.id());
            assertEquals(a.level(), b.level());
            assertArrayEquals(a.children(), b.children());
            assertArrayEquals(a.outputs(), b.outputs());
            assertArrayEquals(a.bakeTiles(), b.bakeTiles());
            assertEquals(a.error(), b.error());
            assertArrayEquals(a.bound(), b.bound());
            assertEquals(a.simplifyError(), b.simplifyError());
            assertEquals(a.quadricError(), b.quadricError());
            assertEquals(a.trianglesIn(), b.trianglesIn());
            assertEquals(a.trianglesOut(), b.trianglesOut());
            assertEquals(a.borderEdges(), b.borderEdges());
            assertEquals(a.edges(), b.edges());
            assertEquals(a.virtualEdges(), b.virtualEdges());
            assertEquals(a.rejectedFlips(), b.rejectedFlips());
            assertEquals(a.rejectedLinks(), b.rejectedLinks());
        }
    }
}
