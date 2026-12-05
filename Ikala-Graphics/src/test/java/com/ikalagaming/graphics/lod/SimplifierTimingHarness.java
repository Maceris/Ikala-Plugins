package com.ikalagaming.graphics.lod;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Random;

/**
 * Logs how long the simplifier takes. Asserts nothing, so it is a measurement harness: run it with
 * the measure task.
 */
@Tag("measure")
class SimplifierTimingHarness {

    /**
     * How long simplifying takes, logged rather than asserted: a bumpy height field, and a scatter
     * of separate boxes that only merge through virtual edges.
     */
    @Test
    void simplifyTimes() {
        final LodMesh field = SimplifierTest.grid(128, SimplifierTest.bumps(128, 3), false);
        // Warm up, then time
        Simplifier.simplify(field, Simplifier.Options.toCount(field.getTriangleCount() / 2, 0));
        long start = System.nanoTime();
        Simplifier.Result result =
                Simplifier.simplify(
                        field, Simplifier.Options.toCount(field.getTriangleCount() / 2, 0));
        System.out.printf(
                "Height field: %d to %d triangles in %.1f ms, error %.4f%n",
                field.getTriangleCount(),
                result.mesh().getTriangleCount(),
                (System.nanoTime() - start) / 1e6,
                result.error());

        LodMesh.Builder builder = LodMesh.builder(new double[3]);
        Random random = new Random(3);
        for (int i = 0; i < 1000; ++i) {
            final float x = random.nextInt(40);
            final float y = random.nextInt(4);
            final float z = random.nextInt(40);
            SimplifierTest.box(
                    builder,
                    new float[] {x, y, z},
                    new float[] {x + 0.6f, y + 0.6f, z + 0.6f},
                    i % 3);
        }
        final LodMesh scatter = builder.build();
        start = System.nanoTime();
        result =
                Simplifier.simplify(
                        scatter, Simplifier.Options.toCount(scatter.getTriangleCount() / 2, 0.25));
        System.out.printf(
                "Scatter: %d to %d triangles, %d virtual edges, in %.1f ms, error %.4f%n",
                scatter.getTriangleCount(),
                result.mesh().getTriangleCount(),
                result.virtualEdges(),
                (System.nanoTime() - start) / 1e6,
                result.error());
        start = System.nanoTime();
        Correspondence.assignMaterials(scatter, result);
        System.out.printf(
                "Scatter materials mapped in %.1f ms%n", (System.nanoTime() - start) / 1e6);
    }
}
