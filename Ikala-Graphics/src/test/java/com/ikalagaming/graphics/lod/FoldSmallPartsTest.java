package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests for free standing small parts in level of detail: what their absence costs. */
class FoldSmallPartsTest {

    /**
     * Options for a test build, on two threads, with no visibility and no virtual edges, which
     * would join the parts to the ground instead, as large scenes like Bistro build.
     */
    private static final DagBuilder.Options OPTIONS = new DagBuilder.Options(0, false, 2, false, 0);

    /** Sections along each side of the test field. */
    private static final int COLUMNS = 4;

    /** Cells along each side of a section. */
    private static final int SECTION = LodMeshes.SECTION;

    /** How high the field's bumps reach. */
    static final double HEIGHT = 8;

    /** How far above the ground the parts float. */
    private static final float LIFT = 1;

    /** The cubes' side, in meters. */
    private static final float CUBE = 0.5f;

    /** Cells between parts, along each axis. */
    private static final int SPACING = 3;

    /** The ground's material. */
    private static final int GROUND = 0;

    /** The parts' material. */
    private static final int PARTS = 1;

    /**
     * How much more error a group may come to with the parts than the bare field's: their size, or
     * their lift above ground that is itself as far off as the bare field's error. A part grouped
     * away from the ground under it, charged by its distance to what was left, measured over 30 m.
     */
    private static final double PARTS_ERROR = 5;

    /** What stands on the field. */
    enum Shape {
        /** Nothing. */
        NONE,
        /** Small cubes. */
        CUBES
    }

    /**
     * A bumpy field cut into sections, with a small part floating free over it every few cells.
     *
     * @param shape What the parts are.
     * @return The sections.
     */
    static List<LodMesh> field(Shape shape) {
        final List<LodMesh> meshes = new ArrayList<>();
        for (int sx = 0; sx < COLUMNS; ++sx) {
            for (int sz = 0; sz < COLUMNS; ++sz) {
                final LodMesh.Builder builder = LodMeshes.hills(sx, sz, HEIGHT, (x, z) -> GROUND);
                if (shape == Shape.CUBES) {
                    addCubes(builder, sx * SECTION, sz * SECTION);
                }
                meshes.add(builder.build());
            }
        }
        return meshes;
    }

    /**
     * Add small cubes floating over a section's ground.
     *
     * @param builder The section.
     * @param originX Its lowest x.
     * @param originZ Its lowest z.
     */
    private static void addCubes(LodMesh.Builder builder, int originX, int originZ) {
        for (int x = 1; x < SECTION; x += SPACING) {
            for (int z = 1; z < SECTION; z += SPACING) {
                final double ground =
                        LodMeshes.hillHeight(HEIGHT, originX + x + 0.5, originZ + z + 0.5);
                LodMeshes.cube(builder, x + 0.25f, (float) ground + LIFT, z + 0.25f, CUBE, PARTS);
            }
        }
    }

    /**
     * The largest error of any cluster.
     *
     * @param dag The DAG.
     * @return The error.
     */
    private static double largestError(LodDag dag) {
        double most = 0;
        for (LodDag.Cluster cluster : dag.clusters()) {
            most = Math.max(most, cluster.error());
        }
        return most;
    }

    /**
     * A part sharing nothing with the ground costs no more than its width once it is gone, however
     * far it ends up grouped from the ground near it.
     */
    @Test
    void testFreePartsMeasuredAgainstWhatIsNear() {
        final double bare = largestError(DagBuilder.build(field(Shape.NONE), OPTIONS));
        final double withParts = largestError(DagBuilder.build(field(Shape.CUBES), OPTIONS));
        assertTrue(
                withParts <= bare + PARTS_ERROR,
                "Largest error " + withParts + " with the parts, " + bare + " without");
    }
}
