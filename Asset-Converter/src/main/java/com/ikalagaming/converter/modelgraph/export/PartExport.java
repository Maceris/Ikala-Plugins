package com.ikalagaming.converter.modelgraph.export;

import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Writes a character part a graph made as the .glb partgen fits as a hand-made part: one mesh in
 * the mannequin's space, a material for each slot that has triangles, named after it and colored as
 * the part output says, so each becomes a tint group when baked; and the mannequin's seam rings as
 * point groups in the scene's extras, which importers leave out of the mesh.
 */
public final class PartExport {
    /** Each slot material's roughness. */
    public static final float ROUGHNESS = 0.8f;

    /** Floats per vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Where a vertex's normal starts. */
    private static final int NORMAL = 3;

    /** Not made. */
    private PartExport() {}

    /**
     * A part's .glb.
     *
     * @param part The part.
     * @param name The mesh's name.
     * @return The file's bytes.
     */
    public static byte[] glb(@NonNull ModelEvaluator.PartModel part, @NonNull String name) {
        final MeshData data = part.mesh().data();
        final float[] vertices = data.getVertexData();
        final int count = data.getVertexCount();
        final float[] positions = new float[count * 3];
        final float[] normals = new float[count * 3];
        for (int v = 0; v < count; ++v) {
            System.arraycopy(vertices, v * STRIDE, positions, v * 3, 3);
            System.arraycopy(vertices, v * STRIDE + NORMAL, normals, v * 3, 3);
        }
        final Glb.Writer writer = new Glb.Writer();
        final List<Glb.Primitive> primitives = new ArrayList<>();
        final int[] indices = data.getIndices();
        for (int s = 0; s < part.mesh().slots().size(); ++s) {
            final SlotSection.Slot slot = part.mesh().slots().get(s);
            if (slot.triangleCount() == 0) {
                continue;
            }
            final int material =
                    writer.material(
                            new Glb.Material(
                                    slot.name(),
                                    part.colors().get(slotIndex(part, slot)),
                                    ROUGHNESS));
            primitives.add(
                    new Glb.Primitive(
                            Glb.TRIANGLES,
                            Arrays.copyOfRange(
                                    indices,
                                    slot.firstTriangle() * 3,
                                    (slot.firstTriangle() + slot.triangleCount()) * 3),
                            material));
        }
        writer.mesh(name, positions, normals, primitives);
        if (!part.mesh().groups().isEmpty()) {
            writer.pointGroups(part.mesh().groups());
        }
        return writer.bytes();
    }

    /**
     * A slot's place among the part's slots.
     *
     * @param part The part.
     * @param slot The slot.
     * @return Its index.
     */
    private static int slotIndex(ModelEvaluator.PartModel part, SlotSection.Slot slot) {
        final int index = part.slots().indexOf(slot.name());
        return Math.max(index, 0);
    }
}
