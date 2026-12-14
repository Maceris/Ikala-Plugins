package com.ikalagaming.converter.modelgraph.recipe;

import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.PartList;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * What flows along a model graph's links. Each pin takes one kind, which its pin type names: grid
 * parts, which block nodes make and change; a signed distance field, which field nodes make and
 * combine; or a mesh, which Merge on grid makes from parts.
 */
public sealed interface Geometry permits Geometry.Parts, Geometry.Field, Geometry.Mesh {
    /**
     * What kind of value it is, as its pin type names it.
     *
     * @return The pin type.
     */
    String kind();

    /**
     * Grid parts, in order.
     *
     * @param parts The parts.
     */
    record Parts(@NonNull List<Part> parts) implements Geometry {
        /** No parts, as an input nothing is linked into gives. */
        public static final Parts NONE = new Parts(List.of());

        /**
         * Keep a copy of the list.
         *
         * @param parts The parts.
         */
        public Parts {
            parts = List.copyOf(parts);
        }

        @Override
        public String kind() {
            return ModelLibrary.PARTS;
        }
    }

    /**
     * A signed distance field in meters (see {@link Sdf}).
     *
     * @param sdf The field.
     */
    record Field(@NonNull Sdf sdf) implements Geometry {
        @Override
        public String kind() {
            return ModelLibrary.FIELD;
        }
    }

    /**
     * A mesh of triangles in meters, sorted by slot.
     *
     * @param data The vertices and triangles.
     * @param slots Each slot's run of triangles, in the model's slot order.
     * @param groups Named groups of points, like a character part's seam rings, each as x, y, z in
     *     meters, one after another.
     * @param grid How the mesh was made from grid parts, or null if it wasn't, so its vertices may
     *     be off the grid.
     */
    record Mesh(
            @NonNull MeshData data,
            @NonNull List<SlotSection.Slot> slots,
            @NonNull Map<String, float[]> groups,
            @Nullable OnGrid grid)
            implements Geometry {
        /**
         * Keep copies of the lists.
         *
         * @param data The vertices and triangles.
         * @param slots The slot ranges.
         * @param groups The point groups.
         * @param grid How it was made from grid parts, or null.
         */
        public Mesh {
            slots = List.copyOf(slots);
            groups = Collections.unmodifiableMap(new LinkedHashMap<>(groups));
        }

        /**
         * A mesh made from grid parts by the block mesher.
         *
         * @param built What the mesher made.
         * @param parts The parts it was made from.
         * @return The mesh.
         */
        public static Mesh onGrid(@NonNull BuiltMesh built, @NonNull PartList parts) {
            return new Mesh(built.mesh(), built.slots(), Map.of(), new OnGrid(built, parts));
        }

        /**
         * How many triangles it has.
         *
         * @return The count.
         */
        public int triangles() {
            return data.getIndices().length / 3;
        }

        @Override
        public String kind() {
            return ModelLibrary.MESH;
        }
    }

    /**
     * What the block mesher made a mesh from, which a block's report and pictures need.
     *
     * @param built What the mesher made, with its warnings and each part's triangles.
     * @param parts The parts, with the model's footprint.
     */
    record OnGrid(@NonNull BuiltMesh built, @NonNull PartList parts) {}
}
