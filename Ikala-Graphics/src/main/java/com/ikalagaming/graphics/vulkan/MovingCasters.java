package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.MeshKind;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;

import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Everything that moves and casts point light shadows: the instances of models with standard meshes
 * that aren't animated. What describes them is reused from frame to frame, so once there has been
 * room for them all, gathering them makes nothing. Render thread only.
 */
public final class MovingCasters {

    /** One model's standard meshes. */
    private static final class Meshes {
        /** The meshes. */
        private final List<MeshHandle> handles = new ArrayList<>();

        /** Where each mesh is in the model. */
        private int[] indices = new int[4];

        /** Each mesh's own material index. */
        private int[] materials = new int[4];

        /** How far they reach from the model's origin, in meters. */
        private double reach;

        /**
         * Add a mesh.
         *
         * @param handle The mesh.
         * @param index Where it is in the model.
         * @param material Its own material index.
         */
        private void add(@NonNull MeshHandle handle, int index, int material) {
            final int at = handles.size();
            if (at == indices.length) {
                indices = Arrays.copyOf(indices, 2 * at);
                materials = Arrays.copyOf(materials, 2 * at);
            }
            handles.add(handle);
            indices[at] = index;
            materials[at] = material;
            reach = Math.max(reach, Math.max(handle.aabbMin().length(), handle.aabbMax().length()));
        }
    }

    /**
     * Something that moves, to draw into a map's dynamic layer. Only good until they are gathered
     * again.
     */
    public static final class Dynamic {
        private int slot;
        private final Vector3d position = new Vector3d();
        private double radius;
        private List<MeshHandle> meshes = List.of();
        private int[] materials;

        /** Room for the materials, for when some are overridden. */
        private int[] ownMaterials = new int[0];

        /**
         * Its instance slot, for its model matrix.
         *
         * @return The slot.
         */
        public int slot() {
            return slot;
        }

        /**
         * Where it is, in the world.
         *
         * @return The position.
         */
        public Vector3dc position() {
            return position;
        }

        /**
         * How far its meshes reach from its position.
         *
         * @return The radius, in meters.
         */
        public double radius() {
            return radius;
        }

        /**
         * Its standard meshes.
         *
         * @return The meshes. Don't modify them.
         */
        public List<MeshHandle> meshes() {
            return meshes;
        }

        /**
         * What a mesh is drawn with, whose texture can cut holes in its shadow.
         *
         * @param mesh Where the mesh is in {@link #meshes()}.
         * @return The material index.
         */
        public int material(int mesh) {
            return materials[mesh];
        }
    }

    /** The meshes of each model gathered, more than are used if there were more before. */
    private final List<Meshes> models = new ArrayList<>();

    /** Every instance made so far, the ones gathered first. */
    private final List<Dynamic> made = new ArrayList<>();

    /** The instances gathered. */
    private final List<Dynamic> gathered = new ArrayList<>();

    /** The model being gathered, and what looks up its instances' materials. */
    private Meshes current;

    private MaterialCache currentCache;

    /** Adds one instance of the current model, kept so gathering makes none. */
    private final InstanceRegistry.PlacedVisitor adder = this::add;

    /**
     * Gather this frame's.
     *
     * @param counts The models with instances.
     * @param registry The instances.
     * @param cache Looks up material indices.
     * @return The instances, good until this is called again.
     */
    public List<Dynamic> gather(
            @NonNull List<InstanceTable.ModelCount> counts,
            @NonNull InstanceRegistry registry,
            @NonNull MaterialCache cache) {
        clear();
        currentCache = cache;
        int used = 0;
        for (int m = 0; m < counts.size(); ++m) {
            final InstanceTable.ModelCount count = counts.get(m);
            final Model model = count.model();
            if (count.instanceCount() == 0 || model.isAnimated()) {
                continue;
            }
            if (used == models.size()) {
                models.add(new Meshes());
            }
            current = models.get(used);
            final List<MeshData> data = model.getMeshDataList();
            for (int i = 0; i < data.size(); ++i) {
                final MeshHandle handle = data.get(i).getMesh();
                if (handle != null && handle.kind() == MeshKind.STANDARD) {
                    current.add(handle, i, cache.getMaterialIndex(data.get(i).getMaterial()));
                }
            }
            if (current.handles.isEmpty()) {
                continue;
            }
            ++used;
            registry.visitPlaced(model, adder);
        }
        current = null;
        currentCache = null;
        return gathered;
    }

    /** Let go of what was gathered, so an unloaded plugin's meshes can go. */
    public void clear() {
        for (int i = 0; i < gathered.size(); ++i) {
            gathered.get(i).meshes = List.of();
        }
        gathered.clear();
        for (int i = 0; i < models.size(); ++i) {
            models.get(i).handles.clear();
            models.get(i).reach = 0;
        }
    }

    private void add(
            int slot,
            @NonNull Vector3d position,
            float scale,
            @NonNull Material @NonNull [] overrides) {
        final int at = gathered.size();
        if (at == made.size()) {
            made.add(new Dynamic());
        }
        final Dynamic dynamic = made.get(at);
        final int count = current.handles.size();
        dynamic.slot = slot;
        dynamic.position.set(position);
        dynamic.radius = current.reach * scale;
        dynamic.meshes = current.handles;
        if (dynamic.ownMaterials.length < count) {
            dynamic.ownMaterials = new int[count];
        }
        dynamic.materials =
                materialsOf(
                        current.indices,
                        current.materials,
                        count,
                        overrides,
                        currentCache,
                        dynamic.ownMaterials);
        gathered.add(dynamic);
    }

    /**
     * The material index each of an instance's meshes is drawn with: its override, or the mesh's
     * own where it has none.
     *
     * @param meshIndices Where each mesh is in the model.
     * @param own Each mesh's own material index.
     * @param count How many meshes there are.
     * @param overrides The instance's override for each of the model's meshes, null for none.
     * @param cache Looks up material indices.
     * @param out Where the indices go if any is overridden.
     * @return The indices; {@code own} itself if nothing is overridden.
     */
    static int[] materialsOf(
            int @NonNull [] meshIndices,
            int @NonNull [] own,
            int count,
            @NonNull Material[] overrides,
            @NonNull MaterialCache cache,
            int @NonNull [] out) {
        int[] result = own;
        for (int i = 0; i < count; ++i) {
            final int mesh = meshIndices[i];
            // As cull.comp does, an override that isn't in the cache counts as none
            final int index = mesh < overrides.length ? cache.getMaterialIndex(overrides[mesh]) : 0;
            if (index != 0) {
                if (result == own) {
                    System.arraycopy(own, 0, out, 0, count);
                    result = out;
                }
                result[i] = index;
            }
        }
        return result;
    }
}
