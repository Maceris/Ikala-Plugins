package com.ikalagaming.graphics.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.VoxelizeMath;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

/**
 * The occupancy cells the gate's blocks mark, as the voxelizer marks them: the gaps light gets
 * through in stairs, and the thin door panels.
 */
class BlockCellsTest {

    /** Cells along each side of a voxel. Matches OccupancyVolume.CELLS. */
    private static final int CELLS = 4;

    /** Floats before a vertex's normal: its position. */
    private static final int NORMAL_OFFSET = 3;

    private static final MeshData[] MESHES = BlockMeshes.create();

    /**
     * The cells a block's mesh marks, in the voxel at the origin.
     *
     * @param block The block type.
     * @return Each marked cell, as x, y and z joined by commas.
     */
    private static Set<String> cells(int block) {
        final MeshData mesh = MESHES[block];
        final float[] data = mesh.getVertexData();
        final int stride = data.length / mesh.getVertexCount();
        final int[] indices = mesh.getIndices();
        final Set<String> out = new HashSet<>();
        for (int i = 0; i + 2 < indices.length; i += 3) {
            final Vector3f[] corners = new Vector3f[3];
            final Vector3f normal = new Vector3f();
            for (int k = 0; k < 3; ++k) {
                final int at = indices[i + k] * stride;
                corners[k] = new Vector3f(data[at], data[at + 1], data[at + 2]);
                normal.add(
                        data[at + NORMAL_OFFSET],
                        data[at + NORMAL_OFFSET + 1],
                        data[at + NORMAL_OFFSET + 2]);
            }
            for (int[] cell :
                    VoxelizeMath.cells(corners[0], corners[1], corners[2], normal, CELLS)) {
                assertTrue(
                        cell[0] >= 0 && cell[0] < CELLS && cell[1] >= 0 && cell[1] < CELLS,
                        "Cell outside the block");
                out.add(cell[0] + "," + cell[1] + "," + cell[2]);
            }
        }
        return out;
    }

    /**
     * Whether a row of cells along z, at one x and y, has any marked: whether a ray along z there
     * is stopped.
     */
    private static boolean rowBlocked(Set<String> cells, int x, int y) {
        for (int z = 0; z < CELLS; ++z) {
            if (cells.contains(x + "," + y + "," + z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Stairs turned a quarter leave the top of one half open from front to back: a tunnel a quarter
     * of the block's face, once another block sits on top.
     */
    @Test
    void testTurnedStairsLeaveATunnel() {
        final Set<String> cells =
                cells(SyntheticTerrain.stairs(SyntheticTerrain.STAIRS_STRAIGHT, false, 1));
        int open = 0;
        for (int y = 0; y < CELLS; ++y) {
            for (int x = 0; x < CELLS; ++x) {
                if (!rowBlocked(cells, x, y)) {
                    ++open;
                    // Only the top of the +x half
                    assertTrue(x >= CELLS / 2 && y >= CELLS / 2, x + "," + y);
                }
            }
        }
        assertEquals(CELLS * CELLS / 4, open);
    }

    /** Stairs climbing along z leave no way through along z. */
    @Test
    void testStairsFacingTheRayCloseIt() {
        final Set<String> cells =
                cells(SyntheticTerrain.stairs(SyntheticTerrain.STAIRS_STRAIGHT, false, 0));
        for (int y = 0; y < CELLS; ++y) {
            for (int x = 0; x < CELLS; ++x) {
                assertTrue(rowBlocked(cells, x, y), x + "," + y);
            }
        }
    }

    /** A door panel marks one layer of cells against its edge, and only that layer. */
    @Test
    void testPanelMarksOneLayer() {
        final Set<String> cells = cells(SyntheticTerrain.PANEL_FIRST);
        assertFalse(cells.isEmpty());
        for (String cell : cells) {
            assertEquals("0", cell.split(",")[2], cell);
        }
        for (int y = 0; y < CELLS; ++y) {
            for (int x = 0; x < CELLS; ++x) {
                assertTrue(cells.contains(x + "," + y + ",0"), x + "," + y);
            }
        }
    }
}
