package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;

import org.joml.Vector3f;

import java.util.List;

/** Models with no geometry of their own, for tests of what is kept about them. */
public final class Models {

    private Models() {}

    /**
     * A mesh that isn't registered.
     *
     * @return The mesh.
     */
    public static MeshData mesh() {
        return mesh(new Vector3f(), new Vector3f());
    }

    /**
     * A registered mesh.
     *
     * @param handle What it is registered as.
     * @return The mesh, with the handle's bounds.
     */
    public static MeshData mesh(MeshHandle handle) {
        final MeshData mesh = mesh(new Vector3f(handle.aabbMin()), new Vector3f(handle.aabbMax()));
        mesh.setMesh(handle);
        return mesh;
    }

    private static MeshData mesh(Vector3f min, Vector3f max) {
        return new MeshData(min, max, 0, new float[0], new int[0], 0, new byte[0]);
    }

    /**
     * A model.
     *
     * @param id Its name.
     * @param meshes Its meshes.
     * @return The model.
     */
    public static Model of(String id, MeshData... meshes) {
        final Model model = new Model(id);
        model.getMeshDataList().addAll(List.of(meshes));
        return model;
    }
}
