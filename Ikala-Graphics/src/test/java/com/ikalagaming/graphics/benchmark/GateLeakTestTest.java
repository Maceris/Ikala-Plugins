package com.ikalagaming.graphics.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.graphics.bake.BakeSource;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.Map;

/** The light leak scene: a closed hut, a torch a block of wall away and one a roof away. */
class GateLeakTestTest {

    private static final BakeSource[] SOURCES = BlockMeshes.sources(BlockMeshes.create());

    /**
     * The block holding a point.
     *
     * @param world The world.
     * @param at The point.
     * @return The block there.
     */
    private static byte blockAt(SyntheticTerrain world, Vector3d at) {
        return world.block((int) Math.floor(at.x), (int) Math.floor(at.y), (int) Math.floor(at.z));
    }

    /** Off unless set, and nothing is laid. */
    @Test
    void testOff() {
        final GateOptions options = new GateOptions();
        final SyntheticTerrain huts =
                new SyntheticTerrain(SyntheticTerrain.Recipe.HUTS, 7, SOURCES);
        assertNull(GateLeakTest.hut(options, huts));
        options.putAll(Map.of(GateLeakTest.OPTION, "false"));
        assertNull(GateLeakTest.hut(options, huts));
    }

    /**
     * The torches stand in air with only a plank wall or roof a block thick between each and the
     * camera's room, which the roof closes.
     */
    @Test
    void testLayout() {
        final GateOptions options = new GateOptions();
        options.putAll(Map.of(GateLeakTest.OPTION, "true"));
        final SyntheticTerrain huts =
                new SyntheticTerrain(SyntheticTerrain.Recipe.HUTS, 7, SOURCES);
        GateLeakTest.addRoof(options, huts);
        final int[] hut = GateLeakTest.hut(options, huts);
        assertNotNull(hut);
        final Vector3d wall = GateLeakTest.wallTorch(hut);
        final Vector3d roof = GateLeakTest.roofTorch(hut);
        final Vector3d camera = GateLeakTest.camera(hut);
        assertEquals(SyntheticTerrain.AIR, blockAt(huts, wall));
        assertEquals(SyntheticTerrain.AIR, blockAt(huts, roof));
        assertEquals(SyntheticTerrain.AIR, blockAt(huts, camera));
        // A block of wall west of the wall torch, then the room
        assertEquals(SyntheticTerrain.PLANKS, blockAt(huts, new Vector3d(wall).sub(1, 0, 0)));
        assertEquals(SyntheticTerrain.AIR, blockAt(huts, new Vector3d(wall).sub(2, 0, 0)));
        // A block of roof under the roof torch, then the room
        assertEquals(SyntheticTerrain.PLANKS, blockAt(huts, new Vector3d(roof).sub(0, 1, 0)));
        assertEquals(SyntheticTerrain.AIR, blockAt(huts, new Vector3d(roof).sub(0, 2, 0)));
        // Walls on both sides of the camera's row, so it is inside
        assertEquals(SyntheticTerrain.PLANKS, blockAt(huts, new Vector3d(camera).sub(1, 0, 0)));
    }
}
