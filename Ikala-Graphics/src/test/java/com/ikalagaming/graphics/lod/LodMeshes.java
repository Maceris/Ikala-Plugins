package com.ikalagaming.graphics.lod;

import java.util.function.IntBinaryOperator;

/** Simple meshes the level of detail tests build from. */
final class LodMeshes {

    /** Quads along each side of a {@link #hills} section. */
    static final int SECTION = LodFixtures.SECTION;

    /** A single material, 0, everywhere. */
    static final IntBinaryOperator PLAIN = (x, z) -> 0;

    /** What to change in a copy of a mesh, see {@link #changed}. */
    enum Change {
        /** Its first triangle's material. */
        MATERIAL,
        /** Its first triangle is left out. */
        TRIANGLE_GONE,
        /** Its first vertex is locked. */
        VERTEX_LOCKED
    }

    /** The height of a surface at a grid point. */
    @FunctionalInterface
    interface Height {
        /**
         * The height at a point.
         *
         * @param x The x.
         * @param z The z.
         * @return The y.
         */
        double at(int x, int z);
    }

    private LodMeshes() {}

    /**
     * Add a square grid of unit quads over the xz plane, two triangles each, facing up.
     *
     * @param builder Where it goes.
     * @param size Quads along each side.
     * @param height The height at each grid point.
     * @param material Each quad's material, by its x and z.
     */
    static void surface(
            LodMesh.Builder builder, int size, Height height, IntBinaryOperator material) {
        final int[][] index = new int[size + 1][size + 1];
        for (int x = 0; x <= size; ++x) {
            for (int z = 0; z <= size; ++z) {
                index[x][z] = builder.vertex(x, (float) height.at(x, z), z);
            }
        }
        for (int x = 0; x < size; ++x) {
            for (int z = 0; z < size; ++z) {
                final int m = material.applyAsInt(x, z);
                builder.triangle(index[x][z], index[x][z + 1], index[x + 1][z], m);
                builder.triangle(index[x + 1][z], index[x][z + 1], index[x + 1][z + 1], m);
            }
        }
    }

    /**
     * A flat square grid of unit quads on the xz plane.
     *
     * @param size Quads along each side.
     * @param material Each quad's material, by its x and z.
     * @return The mesh.
     */
    static LodMesh flat(int size, IntBinaryOperator material) {
        final LodMesh.Builder builder = LodMesh.builder(new double[3]);
        surface(builder, size, (x, z) -> 0, material);
        return builder.build();
    }

    /**
     * The hills' height at a point in the world.
     *
     * @param amplitude How high they reach.
     * @param x The x.
     * @param z The z.
     * @return The height.
     */
    static double hillHeight(double amplitude, double x, double z) {
        return amplitude * Math.sin(x * 0.31) * Math.cos(z * 0.23);
    }

    /**
     * Start one section of smooth hills that go on from section to section.
     *
     * @param sectionX The section's x, in sections.
     * @param sectionZ The section's z.
     * @param amplitude How high the hills reach.
     * @param material Each quad's material, by its x and z in the world.
     * @return The section, to add more to or build.
     */
    static LodMesh.Builder hills(
            int sectionX, int sectionZ, double amplitude, IntBinaryOperator material) {
        final int originX = sectionX * SECTION;
        final int originZ = sectionZ * SECTION;
        final LodMesh.Builder builder = LodMesh.builder(new double[] {originX, 0, originZ});
        surface(
                builder,
                SECTION,
                (x, z) -> hillHeight(amplitude, originX + x, originZ + z),
                (x, z) -> material.applyAsInt(originX + x, originZ + z));
        return builder;
    }

    /**
     * Add a closed axis-aligned box, facing out.
     *
     * @param builder Where it goes.
     * @param min The minimum corner.
     * @param max The maximum corner.
     * @param material Its material.
     */
    static void box(LodMesh.Builder builder, float[] min, float[] max, int material) {
        final int[] v = new int[8];
        for (int i = 0; i < v.length; ++i) {
            v[i] =
                    builder.vertex(
                            (i & 1) == 0 ? min[0] : max[0],
                            (i & 2) == 0 ? min[1] : max[1],
                            (i & 4) == 0 ? min[2] : max[2]);
        }
        final int[][] quads = {
            {0, 4, 6, 2}, {1, 3, 7, 5}, {0, 1, 5, 4}, {2, 6, 7, 3}, {0, 2, 3, 1}, {4, 5, 7, 6}
        };
        for (int[] q : quads) {
            builder.triangle(v[q[0]], v[q[1]], v[q[2]], material);
            builder.triangle(v[q[0]], v[q[2]], v[q[3]], material);
        }
    }

    /**
     * Add a closed cube, facing out.
     *
     * @param builder Where it goes.
     * @param x Its lowest x.
     * @param y Its lowest y.
     * @param z Its lowest z.
     * @param side Its side.
     * @param material Its material.
     */
    static void cube(LodMesh.Builder builder, float x, float y, float z, float side, int material) {
        box(builder, new float[] {x, y, z}, new float[] {x + side, y + side, z + side}, material);
    }

    /**
     * A copy of a mesh with one thing changed.
     *
     * @param mesh The mesh.
     * @param change What to change.
     * @return The copy.
     */
    static LodMesh changed(LodMesh mesh, Change change) {
        final LodMesh.Builder builder = LodMesh.builder(mesh.getOrigin().clone());
        for (int v = 0; v < mesh.getVertexCount(); ++v) {
            final int copy =
                    builder.vertex(mesh.position(v, 0), mesh.position(v, 1), mesh.position(v, 2));
            if (mesh.isLocked(v) || (change == Change.VERTEX_LOCKED && v == 0)) {
                builder.lock(copy);
            }
        }
        for (int t = change == Change.TRIANGLE_GONE ? 1 : 0; t < mesh.getTriangleCount(); ++t) {
            builder.triangle(
                    mesh.corner(t, 0),
                    mesh.corner(t, 1),
                    mesh.corner(t, 2),
                    mesh.material(t) + (change == Change.MATERIAL && t == 0 ? 1 : 0),
                    mesh.visibility(t));
        }
        return builder.build();
    }
}
