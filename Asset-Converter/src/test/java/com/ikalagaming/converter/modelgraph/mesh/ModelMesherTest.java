package com.ikalagaming.converter.modelgraph.mesh;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.modelgraph.export.ModelExport;
import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.PartList;
import com.ikalagaming.converter.modelgraph.grid.Plane;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.MeshSection;
import com.ikalagaming.graphics.asset.Section;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.bake.FaceCoverage;
import com.ikalagaming.graphics.graph.MeshData;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Meshing models: golden meshes, culling, merging, cells, sealing, slots and determinism. */
class ModelMesherTest {
    /** Floats per vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** The one slot most tests use. */
    private static final List<String> MAIN = List.of("main");

    /**
     * Read a mesh from a fixture container.
     *
     * @param name The fixture's name.
     * @return The mesh.
     * @throws IOException If it can't be read.
     */
    private static MeshData fixture(String name) throws IOException {
        try (InputStream in =
                ModelMesherTest.class
                        .getClassLoader()
                        .getResourceAsStream("fixtures/modelgraph/" + name)) {
            assertNotNull(in, name);
            final AssetFile file = AssetFile.read(ByteBuffer.wrap(in.readAllBytes()));
            return MeshSection.decode(file.section(MeshSection.TAG).orElseThrow());
        }
    }

    /**
     * Round a value for comparing meshes.
     *
     * @param value The value.
     * @return It, to 4 decimal places, never negative zero.
     */
    private static String round(double value) {
        return String.format("%.4f", Math.rint(value * 1e4) / 1e4 + 0.0);
    }

    /**
     * The fractional part of a texture coordinate, so coordinates a whole tile apart match.
     *
     * @param value The coordinate.
     * @return Its fraction, rounded.
     */
    private static String tile(double value) {
        final double rounded = Math.rint(value * 1e4) / 1e4;
        return round(rounded - Math.floor(rounded));
    }

    /**
     * A mesh described so that two meshes with the same faces compare equal however their triangles
     * are ordered or split: for each direction a face points, its vertices (position, normal,
     * tangent, bitangent and texture coordinates up to whole tiles) and its total area. Every
     * triangle's winding is checked against its normal on the way.
     *
     * @param mesh The mesh.
     * @return The description.
     */
    private static Map<String, String> faces(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        final Map<String, TreeSet<String>> vertices = new TreeMap<>();
        final Map<String, Double> areas = new TreeMap<>();
        for (int t = 0; t < indices.length; t += 3) {
            final int a = indices[t] * STRIDE;
            final int b = indices[t + 1] * STRIDE;
            final int c = indices[t + 2] * STRIDE;
            final Vector3f pa = new Vector3f(v[a], v[a + 1], v[a + 2]);
            final Vector3f ab = new Vector3f(v[b], v[b + 1], v[b + 2]).sub(pa);
            final Vector3f ac = new Vector3f(v[c], v[c + 1], v[c + 2]).sub(pa);
            final Vector3f cross = ab.cross(ac, new Vector3f());
            final Vector3f normal = new Vector3f(v[a + 3], v[a + 4], v[a + 5]);
            assertTrue(cross.dot(normal) > 0, "triangle " + t / 3 + " winds against its normal");
            final String key = round(normal.x) + " " + round(normal.y) + " " + round(normal.z);
            areas.merge(key, cross.length() / 2.0, Double::sum);
            for (int corner : new int[] {a, b, c}) {
                final StringBuilder vertex = new StringBuilder();
                for (int i = 0; i < 12; ++i) {
                    vertex.append(round(v[corner + i])).append(' ');
                }
                vertex.append(tile(v[corner + 12])).append(' ').append(tile(v[corner + 13]));
                vertices.computeIfAbsent(key, k -> new TreeSet<>()).add(vertex.toString());
            }
        }
        final Map<String, String> faces = new TreeMap<>();
        vertices.forEach(
                (key, set) ->
                        faces.put(key, round(areas.get(key)) + " " + String.join(" | ", set)));
        return faces;
    }

    /**
     * A model of one cell.
     *
     * @param parts Its parts.
     * @return The list.
     */
    private static PartList model(Part... parts) {
        return model(Footprint.ONE, parts);
    }

    /**
     * A model.
     *
     * @param footprint Its cells.
     * @param parts Its parts.
     * @return The list.
     */
    private static PartList model(Footprint footprint, Part... parts) {
        final PartList list = new PartList(footprint);
        for (Part part : parts) {
            list.add(part);
        }
        return list;
    }

    /**
     * A box part.
     *
     * @param name Its name.
     * @param from Its near corner, in steps.
     * @param to Its far corner, in steps.
     * @return The part, in the main slot.
     */
    private static Part box(String name, int[] from, int[] to) {
        return Part.box(name, from, to, "main");
    }

    @Test
    void oneBoxIsTheShippedCube() throws IOException {
        final BuiltMesh built =
                ModelMesher.build(
                        model(box("cube", new int[] {0, 0, 0}, new int[] {16, 16, 16})), MAIN);
        assertEquals(12, built.triangles());
        assertEquals(faces(fixture("cube_all.ika")), faces(built.mesh()));
    }

    @Test
    void twoDiagonalPlanesAreTheShippedGrassTuft() throws IOException {
        final Plane first =
                Plane.diagonal(new int[] {0, 0}, new int[] {64, 64}, 0, 64, Plane.Facing.BOTH);
        final Plane second =
                Plane.diagonal(new int[] {64, 0}, new int[] {0, 64}, 0, 64, Plane.Facing.BOTH);
        final BuiltMesh built =
                ModelMesher.build(
                        model(Part.of("cross", first, "main"), Part.of("cross.2", second, "main")),
                        MAIN);
        assertEquals(8, built.triangles());
        assertEquals(faces(fixture("grass_tuft.ika")), faces(built.mesh()));
    }

    /**
     * Work out a mesh's face groups against the origin cell, as the game's baker does.
     *
     * @param built The mesh.
     * @return The bake source.
     */
    private static BakeSource bake(BuiltMesh built) {
        return BakeSource.derive(built.mesh(), new Vector3f(0, 0, 0), new Vector3f(1, 1, 1));
    }

    /**
     * Whether a face is fully covered.
     *
     * @param source The bake source.
     * @param face The face.
     * @return True if every cell of it is covered.
     */
    private static boolean covered(BakeSource source, Face face) {
        return Arrays.equals(FaceCoverage.full(), source.getCoverage(face).covers());
    }

    @Test
    void theBakerCullsWhatACellFaceHides() {
        final BakeSource full =
                bake(
                        ModelMesher.build(
                                model(box("cube", new int[] {0, 0, 0}, new int[] {16, 16, 16})),
                                MAIN));
        for (Face face : Face.ALL) {
            assertTrue(covered(full, face), face.toString());
        }

        final BakeSource slab =
                bake(
                        ModelMesher.build(
                                model(box("slab", new int[] {0, 0, 0}, new int[] {16, 8, 16})),
                                MAIN));
        for (Face face : Face.ALL) {
            assertEquals(face == Face.NEG_Y, covered(slab, face), face.toString());
        }

        final BakeSource ladder =
                bake(
                        ModelMesher.build(
                                model(
                                        box("rail", new int[] {2, 0, 14}, new int[] {4, 16, 16}),
                                        box(
                                                "rail.x",
                                                new int[] {12, 0, 14},
                                                new int[] {14, 16, 16}),
                                        box("rung.1", new int[] {4, 3, 15}, new int[] {12, 4, 16}),
                                        box(
                                                "rung.2",
                                                new int[] {4, 11, 15},
                                                new int[] {12, 12, 16})),
                                MAIN));
        assertFalse(covered(ladder, Face.POS_Z));
        assertFalse(FaceCoverage.isEmpty(ladder.getCoverage(Face.POS_Z).touches()));
    }

    @Test
    void touchingBoxesLeaveNoFaceBetweenThem() {
        final BuiltMesh built =
                ModelMesher.build(
                        model(
                                box("bottom", new int[] {0, 0, 0}, new int[] {16, 8, 16}),
                                box("top", new int[] {0, 8, 0}, new int[] {16, 16, 16})),
                        MAIN);
        // The same as one cube: the faces at y = 8 are hidden, the sides merge
        assertEquals(12, built.triangles());
    }

    @Test
    void sideBySideBoxesMergeIntoSixFaces() {
        final List<Part> slats = new ArrayList<>();
        for (int x = 0; x < 16; ++x) {
            slats.add(box("slat." + x, new int[] {x, 0, 0}, new int[] {x + 1, 1, 16}));
        }
        final BuiltMesh built = ModelMesher.build(model(slats.toArray(new Part[0])), MAIN);
        assertEquals(12, built.triangles());
    }

    @Test
    void aCheckerboardMakesNoMoreFacesThanItShows() {
        final VoxelGrid grid = new VoxelGrid(Box.steps(0, 0, 0, 4, 4, 8), 1);
        int filled = 0;
        for (int y = 0; y < 4; ++y) {
            for (int z = 0; z < 8; ++z) {
                for (int x = 0; x < 4; ++x) {
                    if ((x + y + z) % 2 == 0) {
                        grid.set(x, y, z, 1);
                        ++filled;
                    }
                }
            }
        }
        assertEquals(64, filled);
        final BuiltMesh built = ModelMesher.build(model(Part.of("checks", grid, "main")), MAIN);
        // No two filled voxels share a face, so every face of every voxel shows: 6 each, 2
        // triangles
        assertEquals(64 * 6 * 2, built.triangles());
    }

    @Test
    void noFaceCrossesACellBoundary() {
        final BuiltMesh built =
                ModelMesher.build(
                        model(
                                new Footprint(1, 2, 1),
                                box("post", new int[] {6, 0, 6}, new int[] {10, 30, 10})),
                        MAIN);
        final float[] v = built.mesh().getVertexData();
        final int[] indices = built.mesh().getIndices();
        for (int t = 0; t < indices.length; t += 3) {
            float low = Float.POSITIVE_INFINITY;
            float high = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < 3; ++i) {
                final float y = v[indices[t + i] * STRIDE + 1];
                low = Math.min(low, y);
                high = Math.max(high, y);
            }
            assertFalse(low < 1 && high > 1, "a triangle crosses y = 1 m");
        }
        // Four sides, each split in two at the cell boundary, plus the top and bottom
        assertEquals((4 * 2 + 2) * 2, built.triangles());
    }

    /**
     * Count vertices that lie inside an edge of another triangle in the same plane.
     *
     * @param mesh The mesh.
     * @return How many such T-junctions there are.
     */
    private static int tJunctions(MeshData mesh) {
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        int found = 0;
        for (int t = 0; t < indices.length; t += 3) {
            for (int e = 0; e < 3; ++e) {
                final int a = indices[t + e] * STRIDE;
                final int b = indices[t + (e + 1) % 3] * STRIDE;
                for (int p = 0; p < mesh.getVertexCount(); ++p) {
                    final int at = p * STRIDE;
                    // Only vertices facing the same way share the plane's surface
                    if (v[at + 3] != v[a + 3] || v[at + 4] != v[a + 4] || v[at + 5] != v[a + 5]) {
                        continue;
                    }
                    if (strictlyBetween(v, a, b, at)) {
                        ++found;
                    }
                }
            }
        }
        return found;
    }

    /**
     * Whether a point lies on a segment, not at its ends.
     *
     * @param v The vertex data.
     * @param a The segment's start.
     * @param b Its end.
     * @param p The point.
     * @return True if strictly between.
     */
    private static boolean strictlyBetween(float[] v, int a, int b, int p) {
        final Vector3f start = new Vector3f(v[a], v[a + 1], v[a + 2]);
        final Vector3f edge = new Vector3f(v[b], v[b + 1], v[b + 2]).sub(start);
        final Vector3f to = new Vector3f(v[p], v[p + 1], v[p + 2]).sub(start);
        if (to.cross(edge, new Vector3f()).lengthSquared() > 1e-12f) {
            return false;
        }
        final float along = to.dot(edge) / edge.lengthSquared();
        return along > 1e-6f && along < 1 - 1e-6f;
    }

    @Test
    void sealingLeavesNoTJunction() {
        final PartList stairs =
                model(
                        box("bottom", new int[] {0, 0, 0}, new int[] {16, 8, 16}),
                        box("top", new int[] {0, 8, 8}, new int[] {16, 16, 16}));
        assertTrue(
                tJunctions(ModelMesher.build(stairs, MAIN, new ModelMesher.Options(false)).mesh())
                        > 0,
                "the check finds T-junctions in an unsealed mesh");
        assertEquals(0, tJunctions(ModelMesher.build(stairs, MAIN).mesh()));
    }

    @Test
    void slotsCoverEveryTriangleOnceInOrder() {
        final List<String> slots = List.of("frame", "cushion", "unused");
        final BuiltMesh built =
                ModelMesher.build(
                        model(
                                Part.box(
                                        "cushion",
                                        new int[] {2, 8, 2},
                                        new int[] {14, 10, 14},
                                        "cushion"),
                                Part.box(
                                        "seat",
                                        new int[] {2, 6, 2},
                                        new int[] {14, 8, 14},
                                        "frame")),
                        slots);
        assertEquals(
                List.of("frame", "cushion", "unused"),
                built.slots().stream().map(SlotSection.Slot::name).toList());
        int next = 0;
        for (SlotSection.Slot slot : built.slots()) {
            assertEquals(next, slot.firstTriangle());
            next += slot.triangleCount();
        }
        assertEquals(built.triangles(), next);
        assertEquals(0, built.slots().get(2).triangleCount());

        final AssetFile file = AssetFile.read(ModelExport.encode(built, "chair.model.yml", "1"));
        final Section slotSection = file.section(SlotSection.TAG).orElseThrow();
        assertFalse(slotSection.isRequired(), "readers that only know MESH skip it");
        assertEquals(built.slots(), SlotSection.decode(slotSection));
        final MeshData read = MeshSection.decode(file.section(MeshSection.TAG).orElseThrow());
        assertArrayEquals(built.mesh().getIndices(), read.getIndices());
    }

    @Test
    void everyVertexIsOnTheGridAndEveryUvSurvivesAHalfFloat() {
        final BuiltMesh built =
                ModelMesher.build(
                        model(
                                new Footprint(1, 2, 1),
                                box("seat", new int[] {2, 6, 2}, new int[] {14, 8, 14}),
                                box("back", new int[] {2, 8, 12}, new int[] {14, 27, 14}),
                                box("leg", new int[] {3, 0, 3}, new int[] {5, 6, 5})),
                        MAIN);
        assertEquals(0, built.offGrid());
        final float[] v = built.mesh().getVertexData();
        assertTrue(v.length > 0);
        for (int at = 12; at < v.length; at += STRIDE) {
            for (int i = 0; i < 2; ++i) {
                final float uv = v[at + i];
                assertEquals(uv, Float.float16ToFloat(Float.floatToFloat16(uv)));
                assertEquals(0, (uv * 16) % 1, 0.0, "a texture coordinate off 1/16");
            }
        }
    }

    @Test
    void buildingTwiceGivesTheSameBytes() {
        final ByteBuffer first =
                ModelExport.encode(
                        ModelMesher.build(
                                model(
                                        box("seat", new int[] {2, 6, 2}, new int[] {14, 8, 14}),
                                        box("leg", new int[] {3, 0, 3}, new int[] {5, 6, 5})),
                                MAIN),
                        "chair.model.yml",
                        "1");
        final ByteBuffer second =
                ModelExport.encode(
                        ModelMesher.build(
                                model(
                                        box("seat", new int[] {2, 6, 2}, new int[] {14, 8, 14}),
                                        box("leg", new int[] {3, 0, 3}, new int[] {5, 6, 5})),
                                MAIN),
                        "chair.model.yml",
                        "1");
        assertEquals(first, second);
    }

    @Test
    void aSlotTheModelLacksIsRefusedByPart() {
        final GridException missing =
                assertThrows(
                        GridException.class,
                        () ->
                                ModelMesher.build(
                                        model(
                                                Part.box(
                                                        "seat",
                                                        new int[] {0, 0, 0},
                                                        new int[] {16, 8, 16},
                                                        "cushion")),
                                        MAIN));
        assertTrue(
                missing.getMessage().startsWith("part seat: slot cushion"), missing.getMessage());
    }

    @Test
    void overlappingFacesWarn() {
        final BuiltMesh built =
                ModelMesher.build(
                        model(
                                box("a", new int[] {0, 0, 0}, new int[] {8, 8, 8}),
                                box("b", new int[] {0, 0, 0}, new int[] {8, 4, 8})),
                        MAIN);
        assertFalse(built.warnings().isEmpty());
    }
}
