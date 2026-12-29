package com.ikalagaming.graphics.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.bake.Faces;
import com.ikalagaming.graphics.bake.SectionBaker;

import org.junit.jupiter.api.Test;

/** The benchmark's made-up world. */
class SyntheticTerrainTest {

    private static final BakeSource[] SOURCES = BlockMeshes.sources(BlockMeshes.create());

    private static SyntheticTerrain terrain(SyntheticTerrain.Recipe recipe, long seed) {
        return new SyntheticTerrain(recipe, seed, SOURCES);
    }

    @Test
    void hutsStandOnFlatGroundWithADoorFacingNegativeZ() {
        SyntheticTerrain huts = terrain(SyntheticTerrain.Recipe.HUTS, 7);
        final int[] hut = huts.hutNear(0, 0, 1);
        assertEquals(1, hut[1]);
        final int x = hut[0];
        final int z = hut[2];
        // Flat grass all around, air in the middle, walls on every side but the door
        assertEquals(SyntheticTerrain.GRASS, huts.block(x + 5, 0, z - 5));
        assertEquals(SyntheticTerrain.AIR, huts.block(x + 5, 1, z - 5));
        assertEquals(SyntheticTerrain.AIR, huts.block(x, 1, z));
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x + 2, 1, z));
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x - 2, 2, z));
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x, 3, z + 2));
        assertEquals(SyntheticTerrain.AIR, huts.block(x, 1, z - 2));
        assertEquals(SyntheticTerrain.STAIRS, huts.block(x, 1, z - 3));
        // Open on top
        assertEquals(SyntheticTerrain.AIR, huts.block(x + 2, 4, z));
    }

    @Test
    void theSameSeedMakesTheSameWorld() {
        SyntheticTerrain a = terrain(SyntheticTerrain.Recipe.TERRAIN, 7);
        SyntheticTerrain b = terrain(SyntheticTerrain.Recipe.TERRAIN, 7);
        SyntheticTerrain other = terrain(SyntheticTerrain.Recipe.TERRAIN, 8);
        int differences = 0;
        for (int x = -40; x < 40; x += 3) {
            for (int y = -20; y < 30; y += 2) {
                for (int z = -40; z < 40; z += 3) {
                    assertEquals(a.block(x, y, z), b.block(x, y, z));
                    if (a.block(x, y, z) != other.block(x, y, z)) {
                        ++differences;
                    }
                }
            }
        }
        assertNotEquals(0, differences, "Another seed makes another world");
    }

    @Test
    void skyAndBedrockSectionsAreEmpty() {
        SyntheticTerrain terrain = terrain(SyntheticTerrain.Recipe.TERRAIN, 1);
        assertEquals(0, terrain.placements(0, 10, 0).count(), "High in the sky");
        assertEquals(0, terrain.placements(0, -10, 0).count(), "Deep in solid rock");
        final int surfaceSection =
                Math.floorDiv((int) Math.floor(terrain.height(0, 0)), SyntheticTerrain.SECTION);
        assertTrue(terrain.placements(0, surfaceSection, 0).count() > 0, "At the surface");
    }

    @Test
    void placementsMatchTheirNeighborsAcrossBorders() {
        SyntheticTerrain terrain = terrain(SyntheticTerrain.Recipe.TERRAIN, 3);
        final int size = SyntheticTerrain.SECTION;
        int placed = 0;
        for (int sectionY = -1; sectionY <= 1; ++sectionY) {
            SyntheticTerrain.Placements placements = terrain.placements(2, sectionY, -1);
            placed += placements.count();
            for (int i = 0; i < placements.count(); ++i) {
                final int x = 2 * size + SectionBaker.unpack(placements.packedPositions()[i], 0);
                final int y =
                        sectionY * size + SectionBaker.unpack(placements.packedPositions()[i], 1);
                final int z = -size + SectionBaker.unpack(placements.packedPositions()[i], 2);
                final byte block = placements.blocks()[i];
                assertEquals(terrain.block(x, y, z), block);
                // The mask from the world's own blocks, borders included
                BakeSource[] neighbors = new BakeSource[Face.ALL.length];
                for (Face face : Face.ALL) {
                    int[] step = new int[3];
                    step[face.getAxis()] = face.getSign();
                    byte neighbor = terrain.block(x + step[0], y + step[1], z + step[2]);
                    neighbors[face.ordinal()] =
                            neighbor == SyntheticTerrain.AIR ? null : SOURCES[neighbor];
                }
                final int expected = Faces.hiddenFaces(SOURCES[block], 0, neighbors, new int[6]);
                assertEquals(
                        expected,
                        placements.faceMasks()[i] & 0xFF,
                        "Mask at " + x + ", " + y + ", " + z);
                // Buried cubes are left out entirely
                assertNotEquals(0b111111, expected, "A buried cube was placed");
            }
        }
        assertTrue(placed > 0, "Nothing placed");
    }

    @Test
    void theJumbleMixesEveryShapeEvenlyOverTheHills() {
        SyntheticTerrain jumble = terrain(SyntheticTerrain.Recipe.JUMBLE, 5);
        SyntheticTerrain hills = terrain(SyntheticTerrain.Recipe.HILLS, 5);
        final int[] counts = new int[SyntheticTerrain.BLOCK_TYPES];
        int jumbled = 0;
        for (int x = -60; x < 60; ++x) {
            for (int z = -60; z < 60; ++z) {
                final int surface = (int) Math.floor(jumble.height(x, z));
                for (int y = surface - 3; y <= surface; ++y) {
                    final byte block = jumble.block(x, y, z);
                    // The same land as the hills: open where they are, but for their plants and
                    // slabs on the ground
                    final byte hill = hills.block(x, y, z);
                    assertEquals(
                            hill == SyntheticTerrain.AIR
                                    || hill == SyntheticTerrain.PLANT
                                    || hill == SyntheticTerrain.SLAB,
                            block == SyntheticTerrain.AIR,
                            "Shape at " + x + ", " + y + ", " + z);
                    if (block != SyntheticTerrain.AIR && block != SyntheticTerrain.WATER) {
                        ++counts[block];
                        ++jumbled;
                    }
                }
            }
        }
        for (int block = 1; block < SyntheticTerrain.BLOCK_TYPES; ++block) {
            final boolean mixed =
                    block == SyntheticTerrain.STONE
                            || block == SyntheticTerrain.LEAVES
                            || block == SyntheticTerrain.GLASS
                            || block == SyntheticTerrain.TINTED_GLASS
                            // The door panels are the gate's thin walls scene's, not the jumble's
                            || block >= SyntheticTerrain.STONE_SLAB
                                    && block < SyntheticTerrain.PANEL_FIRST;
            assertEquals(mixed, counts[block] > 0, SyntheticTerrain.name(block));
        }
        // Each of the eight kinds about an eighth
        final int stairs =
                java.util.Arrays.stream(
                                counts,
                                SyntheticTerrain.STAIRS_FIRST,
                                SyntheticTerrain.STAIRS_FIRST + SyntheticTerrain.STAIR_VARIANTS)
                        .sum();
        assertEquals(1 / 8.0, stairs / (double) jumbled, 0.02, "Stairs");
        assertEquals(1 / 8.0, counts[SyntheticTerrain.LEAVES] / (double) jumbled, 0.02, "Leaves");
    }

    @Test
    void theCheckerboardHidesNothing() {
        SyntheticTerrain terrain = terrain(SyntheticTerrain.Recipe.CHECKERBOARD, 1);
        SyntheticTerrain.Placements placements = terrain.placements(0, 0, 0);
        final int size = SyntheticTerrain.SECTION;
        assertEquals(size * size * size / 2, placements.count());
        for (byte mask : placements.faceMasks()) {
            assertEquals(0, mask);
        }
    }

    @Test
    void aRoofStandsOnPillarsAndRaisesTheTop() {
        SyntheticTerrain huts = terrain(SyntheticTerrain.Recipe.HUTS, 7);
        final int[] hut = huts.hutNear(0, 0, 1);
        // Between four huts, clear of their walls
        final int x = hut[0] + 6;
        final int z = hut[2] + 6;
        final int half = 3;
        huts.addRoof(x, 16, z, half);
        assertEquals(16, huts.maxY());
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x, 16, z));
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x + half, 16, z - half));
        assertEquals(SyntheticTerrain.AIR, huts.block(x + half + 1, 16, z));
        // Pillars at the corners down to the ground, open under the middle
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x - half, 1, z + half));
        assertEquals(SyntheticTerrain.PLANKS, huts.block(x - half, 15, z + half));
        assertEquals(SyntheticTerrain.GRASS, huts.block(x - half, 0, z + half));
        assertEquals(SyntheticTerrain.AIR, huts.block(x, 1, z));
        assertEquals(16, huts.top(x, z));
    }
}
