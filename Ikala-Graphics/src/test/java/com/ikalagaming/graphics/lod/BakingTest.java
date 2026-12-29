package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.vulkan.LodBakes;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.IntToDoubleFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Tests for building with far groups baked into texture tiles. */
class BakingTest {

    /** The tile's side, in texels. */
    private static final int TILE = 64;

    /**
     * Options that bake with texels as wide as the error, so baking starts while the sphere is
     * still fine enough for these tests' bounds on normals and texture coordinates.
     */
    private static final DagBuilder.Options OPTIONS =
            AttributesTest.OPTIONS.withBakeTile(TILE).withBakeDensity(1);

    /** A textured sphere with its far groups baked. Tests only read it. */
    private static LodDag dag;

    /**
     * A cluster drawn from its tile.
     *
     * @param cluster The cluster.
     * @param group The group that baked it.
     * @param width The tile's width, in texels.
     * @param height The tile's height.
     */
    private record Tiled(LodDag.Cluster cluster, LodDag.Group group, int width, int height) {}

    /** Build the sphere once. */
    @BeforeAll
    static void build() {
        dag = DagBuilder.build(List.of(AttributesTest.sphere()), OPTIONS);
    }

    /**
     * The baked clusters of a DAG, of which there must be some.
     *
     * @param dag The DAG.
     * @return The clusters with their tiles.
     */
    private static List<Tiled> baked(LodDag dag) {
        final List<Tiled> out = new ArrayList<>();
        for (LodDag.Group group : dag.groups()) {
            for (int i = 0; i < group.bakeTiles().length; ++i) {
                out.add(
                        new Tiled(
                                dag.clusters().get(group.outputs()[i]),
                                group,
                                LodDag.tileWidth(group.bakeTiles()[i]),
                                LodDag.tileHeight(group.bakeTiles()[i])));
            }
        }
        assertFalse(out.isEmpty(), "Nothing baked");
        return out;
    }

    /**
     * Check each baked cluster has the tile its layout needs, with texels as wide as asked unless
     * it took a tile larger than the options' to fit, by how large its triangles are in the tile.
     *
     * @param dag The DAG.
     * @param density How many texels across the error were asked for.
     */
    private static void assertTilesHoldTexels(LodDag dag, double density) {
        int measured = 0;
        for (Tiled tiled : baked(dag)) {
            final int width = tiled.width();
            final int height = tiled.height();
            assertTrue(
                    width > 0 && height > 0 && width <= 2 * TILE && height <= 2 * TILE,
                    width + " by " + height);
            final double texel = tiled.cluster().error() / density;
            final BakeLayout layout = BakeLayout.at(tiled.cluster().corners(), texel, 2 * TILE);
            assertEquals(layout.width(), width);
            assertEquals(layout.height(), height);
            if (Math.max(width, height) <= TILE) {
                assertEquals(texel, texelSize(tiled), 0.1 * texel, "Texels' size");
                ++measured;
            }
        }
        assertTrue(measured > 0, "Every cluster needed a larger tile");
    }

    /**
     * How much of the world a baked cluster's texels span, from its longest edges. A triangle
     * leaning away from its chart's plane is shortened in the tile, so the least of them is it.
     *
     * @param tiled The cluster.
     * @return The size, in world units.
     */
    private static double texelSize(Tiled tiled) {
        final double[] uv = places(tiled.cluster());
        double least = Double.POSITIVE_INFINITY;
        for (int t = 0; t < tiled.cluster().triangleCount(); ++t) {
            for (int c = 0; c < 3; ++c) {
                final double world =
                        corner(tiled.cluster(), t * 3 + c)
                                .distance(corner(tiled.cluster(), t * 3 + (c + 1) % 3));
                final int p = t * 6 + c * 2;
                final int q = t * 6 + (c + 1) % 3 * 2;
                final double texels =
                        Math.hypot(
                                (uv[p] - uv[q]) * tiled.width(),
                                (uv[p + 1] - uv[q + 1]) * tiled.height());
                // Short edges are lost in the coordinates' rounding
                if (texels > 1) {
                    least = Math.min(least, world / texels);
                }
            }
        }
        return least;
    }

    /**
     * Where a baked cluster's corners are in its tile.
     *
     * @param cluster The cluster.
     * @return Each corner's u and v, from 0 to 1.
     */
    private static double[] places(LodDag.Cluster cluster) {
        final double[] uv = new double[cluster.triangleCount() * 6];
        for (int corner = 0; corner < cluster.triangleCount() * 3; ++corner) {
            final float[] place =
                    Attributes.textureCoordinates(cluster.attributes(), attributesAt(corner));
            uv[corner * 2] = place[0];
            uv[corner * 2 + 1] = place[1];
        }
        return uv;
    }

    /**
     * Where a corner's attributes start.
     *
     * @param corner The corner, three to a triangle.
     * @return The index of its first value.
     */
    private static int attributesAt(int corner) {
        return corner / 3 * Attributes.PER_TRIANGLE + corner % 3 * Attributes.VALUES;
    }

    /** Far groups of a textured sphere bake, their texels as wide as each cluster's error. */
    @Test
    void testFarGroupsBakeIntoTiles() {
        assertTilesHoldTexels(dag, 1);
    }

    /** Baked clusters are laid out in their tiles inside the gaps and without overlapping. */
    @Test
    void testBakedTrianglesFitTheirTiles() {
        for (Tiled tiled : baked(dag)) {
            // Half floats near 1 are coarse, so allow a little
            final double marginU = (BakeLayout.GUTTER - 1e-3) / tiled.width() - 1e-3;
            final double marginV = (BakeLayout.GUTTER - 1e-3) / tiled.height() - 1e-3;
            final double[] uv = places(tiled.cluster());
            for (int i = 0; i < uv.length; i += 2) {
                assertTrue(uv[i] >= marginU && uv[i] <= 1 - marginU, "u " + uv[i]);
                assertTrue(uv[i + 1] >= marginV && uv[i + 1] <= 1 - marginV, "v " + uv[i + 1]);
            }
            for (int a = 0; a < uv.length; a += 6) {
                for (int b = a + 6; b < uv.length; b += 6) {
                    assertFalse(
                            BakeLayout.overlap(uv, a, uv, b),
                            "Cluster " + tiled.cluster().id() + " places " + a + " and " + b);
                }
            }
        }
    }

    /** Baked clusters' normals still point out from the sphere, their tangents across them. */
    @Test
    void testBakedClustersKeepTheirNormals() {
        final float[] normal = new float[3];
        final float[] tangent = new float[3];
        for (Tiled tiled : baked(dag)) {
            final int[] attributes = tiled.cluster().attributes();
            for (int corner = 0; corner < tiled.cluster().triangleCount() * 3; ++corner) {
                final int at = attributesAt(corner);
                Attributes.decodeDirection(attributes[at], normal);
                Attributes.decodeDirection(Attributes.tangentBits(attributes[at + 1]), tangent);
                final Vector3f n = new Vector3f(normal);
                final Vector3f outward = new Vector3f(corner(tiled.cluster(), corner)).normalize();
                assertTrue(n.dot(outward) > 0.8, "Normal off by " + n.dot(outward));
                final float across = n.dot(new Vector3f(tangent));
                assertTrue(Math.abs(across) < 0.05, "Tangent off by " + across);
            }
        }
    }

    /**
     * Two texels across the error lay each baked cluster out at half its error, in a tile up to
     * twice as wide, unless even that would be wider than the largest tile, and start baking no
     * sooner than one texel does.
     */
    @Test
    void testDensityHalvesTexels() {
        final LodDag dense =
                DagBuilder.build(List.of(AttributesTest.sphere()), OPTIONS.withBakeDensity(2));
        assertTilesHoldTexels(dense, 2);
        final int firstDense = firstBakedLevel(dense);
        final int firstSparse = firstBakedLevel(dag);
        assertTrue(firstDense >= firstSparse, firstDense + " before " + firstSparse);
    }

    /**
     * The lowest level a DAG has baked clusters at.
     *
     * @param dag The DAG.
     * @return The level of the group that baked them.
     */
    private static int firstBakedLevel(LodDag dag) {
        return baked(dag).stream().mapToInt(tiled -> tiled.group().level()).min().orElseThrow();
    }

    /**
     * Every texel of a baked tile stands for a point on one of its group's children, within the
     * group's error of the point on the baked triangle it lies on.
     */
    @Test
    void testTexelsMapToTheirChildren() {
        int mapped = 0;
        int texels = 0;
        for (Tiled tiled : baked(dag)) {
            final LodDag.Cluster cluster = tiled.cluster();
            final BakeTexels bake = dag.bakeOf(cluster.id());
            assertNotNull(bake);
            assertEquals(tiled.width(), bake.width());
            assertEquals(tiled.height(), bake.height());
            texels += bake.width() * bake.height();
            for (int texel = 0; texel < bake.width() * bake.height(); ++texel) {
                final int child = bake.childCluster(texel);
                if (child == BakeTexels.EMPTY) {
                    continue;
                }
                ++mapped;
                assertTrue(
                        IntStream.of(tiled.group().children()).anyMatch(c -> c == child),
                        "Texel " + texel + " maps outside its group");
                final Vector3d there = childPoint(bake, texel);
                final Vector3d here = ownPoint(cluster, bake, texel);
                // Gap texels reach a little past their triangle
                assertTrue(
                        there.distance(here) <= 2 * cluster.error() + 1e-3,
                        "Texel " + texel + " is " + there.distance(here) + " away");
            }
        }
        assertTrue(mapped > texels / 4, mapped + " of " + texels + " texels mapped");
    }

    /**
     * Where the child a texel stands for still has the sphere's own texture coordinates, they are
     * the sphere's mapping at the texel's point.
     */
    @Test
    void testTexelsKeepTheSpheresMapping() {
        final Set<Integer> bakedIds =
                baked(dag).stream().map(tiled -> tiled.cluster().id()).collect(Collectors.toSet());
        int checked = 0;
        for (Tiled tiled : baked(dag)) {
            final BakeTexels bake = dag.bakeOf(tiled.cluster().id());
            for (int texel = 0; texel < bake.width() * bake.height(); ++texel) {
                final int child = bake.childCluster(texel);
                if (child == BakeTexels.EMPTY || bakedIds.contains(child)) {
                    continue;
                }
                final Vector3d there = childPoint(bake, texel);
                if (nearPole(there)) {
                    continue;
                }
                double u = 0;
                for (int c = 0; c < 3; ++c) {
                    u +=
                            bake.childWeight(texel, c)
                                    * Attributes.textureCoordinates(
                                            dag.clusters().get(child).attributes(),
                                            attributesAt(bake.childTriangle(texel) * 3 + c))[0];
                }
                assertSphereU(there, u, "Texel " + texel);
                ++checked;
            }
        }
        assertTrue(checked > 0);
    }

    /**
     * Whether a point is near the sphere's poles, where its texture coordinates bunch up.
     *
     * @param point The point.
     * @return True if it is.
     */
    private static boolean nearPole(Vector3d point) {
        return Math.abs(point.y / point.length()) >= 0.9;
    }

    /**
     * Check a texture coordinate is about the sphere's own at a point.
     *
     * @param point The point.
     * @param u The coordinate.
     * @param what What it is of, for messages.
     */
    private static void assertSphereU(Vector3d point, double u, String what) {
        double expected = Math.atan2(point.z, point.x) / (2 * Math.PI);
        if (expected < 0) {
            expected += 1;
        }
        final double off = Math.abs(expected - u);
        assertTrue(Math.min(off, 1 - off) < 0.05, what + " u " + u + " for " + expected);
    }

    /**
     * Planning a world's bakes takes a texel over a baked child through to what the child's own
     * tile samples there, so every tile samples the sphere's own material, at the sphere's mapping
     * of the texel's point.
     */
    @Test
    void testBakesOverBakedChildrenSampleTheSource() {
        final MaterialCache cache = new MaterialCache();
        final LodBakes.Plan plan = LodBakes.plan(dag, cache);
        assertNotNull(plan);
        int checked = 0;
        for (LodBakes.Baked baked : plan.clusters().values()) {
            final LodDag.Cluster cluster = baked.cluster();
            final BakeTexels bake = dag.bakeOf(cluster.id());
            for (int texel = 0; texel < baked.width() * baked.height(); ++texel) {
                final int at = texel * LodBakes.RECORD_SIZE;
                final int slot = baked.records().getInt(at);
                if (slot == -1) {
                    continue;
                }
                assertSame(
                        cache.getMaterial(0),
                        baked.sources().get(slot),
                        "Texel " + texel + " samples something else");
                final int child = bake.childCluster(texel);
                if (plan.of(child) == null) {
                    continue;
                }
                final Vector3d here = ownPoint(cluster, bake, texel);
                if (nearPole(here)) {
                    continue;
                }
                assertSphereU(
                        here,
                        baked.records().getFloat(at + Integer.BYTES),
                        "Cluster " + cluster.id() + " texel " + texel);
                ++checked;
            }
        }
        assertTrue(checked > 0, "No texel over a baked child");
    }

    /** A baked cluster needs an emission page only when a material it samples gives off light. */
    @Test
    void testEmittingSourcesMakeEmissiveBakes() {
        final MaterialCache dark = new MaterialCache();
        final LodBakes.Plan darkPlan = LodBakes.plan(dag, dark);
        assertNotNull(darkPlan);
        for (LodBakes.Baked baked : darkPlan.clusters().values()) {
            assertFalse(baked.emissive(), "Cluster " + baked.cluster().id());
        }
        // The sphere's material, index 3, glowing
        final MaterialCache glowing = new MaterialCache();
        final Material material = addMaterial(glowing, 3);
        material.getEmissive().set(2, 1, 0);
        final LodBakes.Plan glowingPlan = LodBakes.plan(dag, glowing);
        assertNotNull(glowingPlan);
        for (LodBakes.Baked baked : glowingPlan.clusters().values()) {
            assertTrue(baked.emissive(), "Cluster " + baked.cluster().id());
            assertEquals(
                    (long) baked.width()
                            * baked.height()
                            * (LodBakes.BYTES_PER_TEXEL + LodBakes.EMISSION_BYTES_PER_TEXEL),
                    baked.bytes());
        }
    }

    /**
     * Small cubes floating just off the sphere, which simplification takes away, are laid onto the
     * baked tiles as splats: some sample the cubes' material, each covers some of its texel, and
     * splats are in order of texel.
     */
    @Test
    void testRemovedPartsAreSplatted() {
        final LodMesh.Builder cubes = LodMesh.builder(new double[3]);
        for (int i = 0; i < SPLAT_CUBES; ++i) {
            // Around the sphere's upper half, just off its surface
            final double theta = Math.PI * (0.15 + 0.3 * (i % 4) / 4.0);
            final double phi = 2 * Math.PI * i / SPLAT_CUBES;
            final double r = SPHERE_RADIUS + CUBE_LIFT;
            LodMeshes.cube(
                    cubes,
                    (float) (r * Math.sin(theta) * Math.cos(phi)) - CUBE_SIDE / 2,
                    (float) (r * Math.cos(theta)) - CUBE_SIDE / 2,
                    (float) (r * Math.sin(theta) * Math.sin(phi)) - CUBE_SIDE / 2,
                    CUBE_SIDE,
                    CUBE_MATERIAL);
        }
        final LodDag withCubes =
                DagBuilder.build(List.of(AttributesTest.sphere(), cubes.build()), OPTIONS);
        final MaterialCache cache = new MaterialCache();
        final Material material = addMaterial(cache, CUBE_MATERIAL);
        final LodBakes.Plan plan = LodBakes.plan(withCubes, cache);
        assertNotNull(plan);
        int cubeSplats = 0;
        for (LodBakes.Baked baked : plan.clusters().values()) {
            int last = -1;
            for (int s = 0; s < baked.splatCount(); ++s) {
                final int at = s * LodBakes.SPLAT_SIZE;
                final int texel = baked.splats().getInt(at);
                assertTrue(texel >= last, "Splats out of order");
                last = texel;
                assertTrue(baked.splats().getFloat(at + Integer.BYTES) > 0, "Empty splat");
                final int slot = baked.splats().getInt(at + 4 * Integer.BYTES);
                if (baked.sources().get(slot) == material) {
                    ++cubeSplats;
                }
            }
        }
        assertTrue(cubeSplats > 0, "No splat samples the cubes");
    }

    /** How many cubes float over the sphere. */
    private static final int SPLAT_CUBES = 24;

    /** The test sphere's radius. */
    private static final double SPHERE_RADIUS = 8;

    /** How far off the sphere the cubes float. */
    private static final double CUBE_LIFT = 0.05;

    /** The cubes' side. */
    private static final float CUBE_SIDE = 0.6f;

    /** The cubes' material. */
    private static final int CUBE_MATERIAL = 5;

    /**
     * Add materials to a cache until one has an index.
     *
     * @param cache The cache, new.
     * @param index The index, past the default material's.
     * @return The material there.
     */
    private static Material addMaterial(MaterialCache cache, int index) {
        Material material = null;
        for (int i = 1; i <= index; ++i) {
            material = new Material();
            cache.addMaterial(material);
        }
        assertEquals(index, cache.getMaterialIndex(material));
        return material;
    }

    /**
     * The point on its child a texel stands for.
     *
     * @param bake The mapping.
     * @param texel The texel.
     * @return The point.
     */
    private static Vector3d childPoint(BakeTexels bake, int texel) {
        return point(
                dag.clusters().get(bake.childCluster(texel)),
                bake.childTriangle(texel),
                c -> bake.childWeight(texel, c));
    }

    /**
     * The point on its own baked cluster a texel lies on.
     *
     * @param cluster The cluster.
     * @param bake The mapping.
     * @param texel The texel.
     * @return The point.
     */
    private static Vector3d ownPoint(LodDag.Cluster cluster, BakeTexels bake, int texel) {
        return point(cluster, bake.ownTriangle(texel), c -> bake.ownWeight(texel, c));
    }

    /**
     * Where a cluster's corner is.
     *
     * @param cluster The cluster.
     * @param corner The corner, three to a triangle.
     * @return Its position.
     */
    private static Vector3d corner(LodDag.Cluster cluster, int corner) {
        final float[] corners = cluster.corners();
        return new Vector3d(corners[corner * 3], corners[corner * 3 + 1], corners[corner * 3 + 2]);
    }

    /**
     * The point weights give on a triangle.
     *
     * @param cluster The triangle's cluster.
     * @param triangle The triangle.
     * @param weight Each corner's weight.
     * @return The point.
     */
    private static Vector3d point(
            LodDag.Cluster cluster, int triangle, IntToDoubleFunction weight) {
        final Vector3d out = new Vector3d();
        for (int c = 0; c < 3; ++c) {
            out.fma(weight.applyAsDouble(c), corner(cluster, triangle * 3 + c));
        }
        return out;
    }
}
