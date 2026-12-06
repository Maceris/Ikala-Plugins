package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.util.List;

/**
 * What meshing a model made: the mesh, its triangles sorted by slot, the slot ranges, and anything
 * the recipe's author should hear about.
 *
 * @param mesh The mesh, in meters from the origin cell's low corner.
 * @param slots Each slot's run of triangles, in the model's slot order.
 * @param warnings Things that are allowed but are likely mistakes, like two parts overlapping on
 *     one face.
 * @param offGrid How many vertices are off the 1/16 m grid, by {@link
 *     com.ikalagaming.converter.scene.MeshExport}'s rule.
 */
public record BuiltMesh(
        @NonNull MeshData mesh,
        @NonNull List<SlotSection.Slot> slots,
        @NonNull List<String> warnings,
        int offGrid) {
    /**
     * Keep copies of the lists.
     *
     * @param mesh The mesh.
     * @param slots The slot ranges.
     * @param warnings The warnings.
     * @param offGrid Vertices off the grid.
     */
    public BuiltMesh {
        slots = List.copyOf(slots);
        warnings = List.copyOf(warnings);
    }

    /**
     * How many triangles the mesh has.
     *
     * @return The count.
     */
    public int triangles() {
        return mesh.getIndices().length / 3;
    }
}
