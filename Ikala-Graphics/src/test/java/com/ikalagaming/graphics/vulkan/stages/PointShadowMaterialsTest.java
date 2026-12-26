package com.ikalagaming.graphics.vulkan.stages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for which materials cut holes in the point light shadows of what moves. */
class PointShadowMaterialsTest {

    private final MaterialCache cache = new MaterialCache();

    private Material material(float red) {
        final Material material = new Material();
        material.getBaseColor().set(red, 0, 0, 1);
        cache.addMaterial(material);
        return material;
    }

    @Test
    void withoutOverridesTheModelsOwnListIsShared() {
        final List<Integer> own = List.of(3, 4);

        assertSame(own, InstanceDrawUpdate.materialsOf(List.of(0, 1), own, new Material[2], cache));
    }

    @Test
    void overridesReplaceTheMeshTheyAreFor() {
        final Material red = material(0.5f);
        // The model's second mesh isn't a standard one, so the list skips it
        final Material[] overrides = {null, material(0.25f), red};

        assertEquals(
                List.of(7, cache.getMaterialIndex(red)),
                InstanceDrawUpdate.materialsOf(List.of(0, 2), List.of(7, 8), overrides, cache));
    }

    @Test
    void overridesNotInTheCacheCountAsNone() {
        final Material unknown = new Material();
        unknown.getBaseColor().set(0, 1, 0, 1);

        assertEquals(
                List.of(7),
                InstanceDrawUpdate.materialsOf(
                        List.of(0), List.of(7), new Material[] {unknown}, cache));
    }
}
