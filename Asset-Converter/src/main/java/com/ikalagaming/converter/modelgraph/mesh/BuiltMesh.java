package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What meshing a model made: the mesh, its triangles sorted by slot, the slot ranges, and anything
 * the recipe's author should hear about.
 *
 * @param mesh The mesh, in meters from the origin cell's low corner.
 * @param slots Each slot's run of triangles, in the model's slot order.
 * @param warnings Things that are allowed but are likely mistakes, like two parts overlapping on
 *     one face.
 * @param offGrid How many vertices are off the model's finest grid, by {@link
 *     com.ikalagaming.converter.scene.MeshExport}'s rule.
 * @param finestStep The finest grid step a part uses, in units: 4 for 1/16 m, or a finer voxel
 *     part's voxel.
 * @param partTriangles Each part's triangles, in part order. Where faces of several parts merge
 *     into one, the part of its first unit face counts them.
 */
public record BuiltMesh(
        @NonNull MeshData mesh,
        @NonNull List<SlotSection.Slot> slots,
        @NonNull List<String> warnings,
        int offGrid,
        int finestStep,
        @NonNull Map<String, Integer> partTriangles) {
    /**
     * Keep copies of the lists.
     *
     * @param mesh The mesh.
     * @param slots The slot ranges.
     * @param warnings The warnings.
     * @param offGrid Vertices off the grid.
     * @param finestStep The finest grid step.
     * @param partTriangles Each part's triangles.
     */
    public BuiltMesh {
        slots = List.copyOf(slots);
        warnings = List.copyOf(warnings);
        partTriangles = Collections.unmodifiableMap(new LinkedHashMap<>(partTriangles));
    }

    /**
     * How many triangles the mesh has.
     *
     * @return The count.
     */
    public int triangles() {
        return mesh.getIndices().length / 3;
    }

    /**
     * The parts that cost the most triangles, most first; ties keep part order.
     *
     * @param count How many to give at most.
     * @return The part names.
     */
    public List<String> costliest(int count) {
        final List<Map.Entry<String, Integer>> entries = new ArrayList<>(partTriangles.entrySet());
        entries.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        final List<String> names = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : entries) {
            if (names.size() == count || entry.getValue() == 0) {
                break;
            }
            names.add(entry.getKey() + " (" + entry.getValue() + ")");
        }
        return names;
    }
}
