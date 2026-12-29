package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.bake.SurfaceColumns;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The surfaces' columns: what is handed over for them and what counts as a change. */
class SurfaceRegistryTest {

    /**
     * Replacing a section's layer notes the columns whose top moved on the same bottom, and a
     * surface new to a column as rising from its bottom; one standing on something new, a first
     * layer, or one that didn't change, notes nothing.
     */
    @Test
    void testRegistryChanges() {
        final SurfaceRegistry registry = new SurfaceRegistry();
        final Vector3d origin = new Vector3d(16, 32, -16);
        registry.put(1, "a", origin, layer(new int[][] {{2, 3, 20, 4}, {5, 3, 18, 2}}));
        final List<SurfaceRegistry.Change> changes = new ArrayList<>();
        registry.drainChanges(changes);
        assertTrue(changes.isEmpty());
        // (2, 3) a step deeper; (5, 3) on a new bottom; (7, 7) new; (9, 9) gone
        registry.put(
                1, "a", origin, layer(new int[][] {{2, 3, 21, 5}, {5, 3, 19, 2}, {7, 7, 17, 1}}));
        registry.drainChanges(changes);
        assertEquals(
                List.of(
                        new SurfaceRegistry.Change(18, -13, 33.0f, 33.25f, 33.3125f, 0),
                        new SurfaceRegistry.Change(23, -9, 33.0f, 33.0f, 33.0625f, 0)),
                changes);
        changes.clear();
        registry.drainChanges(changes);
        assertTrue(changes.isEmpty());
        registry.setBlendTime(4, 2.5f);
        assertEquals(2.5f, registry.blendTime(4));
        assertEquals(0, registry.blendTime(5));
    }

    /**
     * A layer with the given columns.
     *
     * @param columns Each column's x, z, top and depth, in sixteenths.
     * @return The layer.
     */
    private static SurfaceColumns layer(int[][] columns) {
        final short[] tops = new short[SurfaceColumns.COLUMNS];
        Arrays.fill(tops, SurfaceColumns.NONE);
        final short[] depths = new short[SurfaceColumns.COLUMNS];
        for (int[] column : columns) {
            final int index = SurfaceColumns.index(column[0], column[1]);
            tops[index] = (short) column[2];
            depths[index] = (short) column[3];
        }
        return new SurfaceColumns(16, tops, depths, new int[SurfaceColumns.COLUMNS]);
    }

    /** Putting in the same layer again changes nothing, so it doesn't count as a new version. */
    @Test
    void testSameLayerKeepsTheVersion() {
        final SurfaceRegistry registry = new SurfaceRegistry();
        final Vector3d origin = new Vector3d(16, 32, -16);
        final int[][] columns = {{2, 3, 20, 4}};
        registry.put(1, "a", origin, layer(columns));
        final long version = registry.version();
        registry.put(1, "a", origin, layer(columns));
        registry.put(2, "a", origin, null);
        assertEquals(version, registry.version());
        // Any difference does
        registry.put(1, "a", origin, layer(new int[][] {{2, 3, 20, 5}}));
        assertEquals(version + 1, registry.version());
        registry.put(1, "a", new Vector3d(32, 32, -16), layer(new int[][] {{2, 3, 20, 5}}));
        assertEquals(version + 2, registry.version());
        registry.put(1, "a", origin, null);
        assertEquals(version + 3, registry.version());
        registry.put(1, "a", origin, null);
        assertEquals(version + 3, registry.version());
    }

    /**
     * The registry hands over each column's surfaces highest first, in world meters, with their
     * material's refill rate unless the column has its own and their material, and forgets a
     * removed section's.
     */
    @Test
    void testRegistry() {
        final short[] tops = new short[SurfaceColumns.COLUMNS];
        Arrays.fill(tops, SurfaceColumns.NONE);
        final short[] depths = new short[SurfaceColumns.COLUMNS];
        final int[] materials = new int[SurfaceColumns.COLUMNS];
        final float[] refill = new float[SurfaceColumns.COLUMNS];
        Arrays.fill(refill, Float.NaN);
        tops[SurfaceColumns.index(2, 3)] = 20;
        depths[SurfaceColumns.index(2, 3)] = 4;
        materials[SurfaceColumns.index(2, 3)] = 7;
        tops[SurfaceColumns.index(5, 3)] = 18;
        depths[SurfaceColumns.index(5, 3)] = 2;
        refill[SurfaceColumns.index(5, 3)] = 0.5f;
        final SurfaceRegistry registry = new SurfaceRegistry();
        registry.setRefillRate(7, 0.01f);
        // A section at (16, 32, -16): a roof over the ground in another at y 16
        registry.put(
                1,
                "a",
                new Vector3d(16, 32, -16),
                new SurfaceColumns(16, tops, depths, materials, refill, null));
        registry.put(
                2, "a", new Vector3d(16, 16, -16), new SurfaceColumns(16, tops, depths, materials));
        final List<String> found = new ArrayList<>();
        registry.fill(
                16,
                -16,
                16,
                16,
                (x, z, slot, top, bottom, rate, flags, material) ->
                        found.add(
                                x + "," + z + "," + slot + "," + top + "," + bottom + "," + rate
                                        + "," + material));
        assertEquals(
                List.of(
                        "18,-13,0,33.25,33.0,0.01,7",
                        "18,-13,1,17.25,17.0,0.01,7",
                        "21,-13,0,33.125,33.0,0.5,0",
                        "21,-13,1,17.125,17.0,0.0,0"),
                found);
        final long version = registry.version();
        registry.remove(1);
        assertTrue(registry.version() > version);
        found.clear();
        registry.fill(
                18,
                -13,
                1,
                1,
                (x, z, slot, top, bottom, rate, flags, material) -> found.add("" + top));
        assertEquals(List.of("17.25"), found);
        registry.removeOwner("a");
        found.clear();
        registry.fill(
                16, -16, 16, 16, (x, z, slot, top, bottom, rate, flags, material) -> found.add(""));
        assertTrue(found.isEmpty());
    }
}
