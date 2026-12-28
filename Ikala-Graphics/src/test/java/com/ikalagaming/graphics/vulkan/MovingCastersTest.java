package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.MeshKind;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for what moves and casts point light shadows, and what cuts holes in them. */
class MovingCastersTest {

    private final MaterialCache cache = new MaterialCache();

    private Material material(float red) {
        final Material material = new Material();
        material.getBaseColor().set(red, 0, 0, 1);
        cache.addMaterial(material);
        return material;
    }

    @Test
    void withoutOverridesTheModelsOwnListIsShared() {
        final int[] own = {3, 4};

        assertSame(
                own,
                MovingCasters.materialsOf(
                        new int[] {0, 1}, own, 2, new Material[2], cache, new int[2]));
    }

    @Test
    void overridesReplaceTheMeshTheyAreFor() {
        final Material red = material(0.5f);
        // The model's second mesh isn't a standard one, so the list skips it
        final Material[] overrides = {null, material(0.25f), red};

        assertArrayEquals(
                new int[] {7, cache.getMaterialIndex(red)},
                MovingCasters.materialsOf(
                        new int[] {0, 2}, new int[] {7, 8}, 2, overrides, cache, new int[2]));
    }

    @Test
    void overridesNotInTheCacheCountAsNone() {
        final Material unknown = new Material();
        unknown.getBaseColor().set(0, 1, 0, 1);

        assertArrayEquals(
                new int[] {7},
                MovingCasters.materialsOf(
                        new int[] {0},
                        new int[] {7},
                        1,
                        new Material[] {unknown},
                        cache,
                        new int[1]));
    }

    private static Model model(String id, int slot, float reach) {
        final Model model = new Model(id);
        final MeshData data =
                new MeshData(
                        new Vector3f(),
                        new Vector3f(),
                        0,
                        new float[0],
                        new int[0],
                        0,
                        new byte[0]);
        data.setMesh(
                new MeshHandle(
                        slot,
                        0,
                        3,
                        3,
                        new Vector3f(),
                        new Vector3f(reach, 0, 0),
                        MeshKind.STANDARD));
        model.getMeshDataList().add(data);
        return model;
    }

    @Test
    void gatheringAgainReusesWhatWasMade() {
        final InstanceRegistry registry = new InstanceRegistry();
        final Model big = model("big", 1, 4);
        final Model small = model("small", 2, 1);
        registry.place("p", big, new Vector3d(1, 2, 3), new Quaternionf(), 2);
        registry.place("p", small, new Vector3d(5, 0, 0), new Quaternionf(), 3);
        final MovingCasters casters = new MovingCasters();

        final List<MovingCasters.Dynamic> first =
                casters.gather(
                        List.of(
                                new InstanceTable.ModelCount(big, 1),
                                new InstanceTable.ModelCount(small, 1)),
                        registry,
                        cache);
        assertEquals(2, first.size());
        assertEquals(new Vector3d(1, 2, 3), first.get(0).position());
        assertEquals(8, first.get(0).radius());
        assertEquals(List.of(big.getMeshDataList().get(0).getMesh()), first.get(0).meshes());
        assertEquals(3, first.get(1).radius());
        assertEquals(List.of(small.getMeshDataList().get(0).getMesh()), first.get(1).meshes());

        // The small model takes the place the big one had, and nothing of it is left
        final MovingCasters.Dynamic made = first.get(0);
        final List<MovingCasters.Dynamic> second =
                casters.gather(
                        List.of(
                                new InstanceTable.ModelCount(big, 0),
                                new InstanceTable.ModelCount(small, 1)),
                        registry,
                        cache);
        assertEquals(1, second.size());
        assertSame(made, second.get(0));
        assertEquals(new Vector3d(5, 0, 0), made.position());
        assertEquals(3, made.radius());
        assertEquals(List.of(small.getMeshDataList().get(0).getMesh()), made.meshes());

        casters.clear();
        assertTrue(second.isEmpty());
        assertTrue(made.meshes().isEmpty());
    }
}
