package com.ikalagaming.graphics.benchmark;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.ikalagaming.graphics.SurfaceLayer;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.lod.LodStore;

import org.junit.jupiter.api.Test;

/** The gate's prints and the roof it presses them on. */
class GateStampsTest {

    /** How close points must be. */
    private static final double EPSILON = 1e-9;

    private static final BakeSource[] SOURCES = BlockMeshes.sources(BlockMeshes.create());

    /** Points are read in order, and a bad one drops them all. */
    @Test
    void testParsePoints() {
        assertArrayEquals(
                new double[] {1, 2.5, -3, 4, 5, 6},
                GateStamps.parsePoints("1,2.5,-3; 4,5,6"),
                EPSILON);
        assertEquals(0, GateStamps.parsePoints(null).length);
        assertEquals(0, GateStamps.parsePoints("1,2").length);
        assertEquals(0, GateStamps.parsePoints("1,2,3;a,b,c").length);
    }

    /**
     * A roof a section up holds its own snow over the ground's: the column under it has a surface
     * in each section, so prints can tell them apart.
     */
    @Test
    void testStackedSurfaces() {
        final SyntheticTerrain huts =
                new SyntheticTerrain(SyntheticTerrain.Recipe.HUTS, 7, SOURCES);
        final int[] hut = huts.hutNear(0, 0, 1);
        final int x = hut[0] + 6;
        final int z = hut[2] + 6;
        final int size = SyntheticTerrain.SECTION;
        huts.addRoof(x, size, z, GateStamps.ROOF_HALF);
        final GateSurfaces snow = new GateSurfaces(0.25f);
        final int sectionX = Math.floorDiv(x, size);
        final int sectionZ = Math.floorDiv(z, size);
        final int column = SurfaceLayer.index(Math.floorMod(x, size), Math.floorMod(z, size));
        final int steps = GateSurfaces.STEPS_PER_METER;
        final SurfaceLayer ground =
                snow.layer(huts, new LodStore.SectionPos(sectionX, 0, sectionZ, 0));
        final SurfaceLayer roof =
                snow.layer(huts, new LodStore.SectionPos(sectionX, 1, sectionZ, 0));
        assertNotNull(ground);
        assertNotNull(roof);
        // The ground's snow on the floor at y = 0, the roof's on the roof at the section's bottom
        assertEquals(steps + steps / 4, ground.tops()[column]);
        assertEquals(steps + steps / 4, roof.tops()[column]);
        assertEquals(steps / 4, roof.depths()[column]);
    }
}
