package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/** Makes one mesh of many blocks. */
final class BlockMesh {

    /** The outward direction, right and up of each side of a box. */
    private static final float[][] SIDES = {
        {0, 0, 1, 1, 0, 0, 0, 1, 0},
        {0, 0, -1, -1, 0, 0, 0, 1, 0},
        {1, 0, 0, 0, 0, -1, 0, 1, 0},
        {-1, 0, 0, 0, 0, 1, 0, 1, 0},
        {0, 1, 0, 1, 0, 0, 0, 0, -1},
        {0, -1, 0, 1, 0, 0, 0, 0, 1}
    };

    /** Each corner of a side, as steps to the right and up. */
    private static final int[][] CORNERS = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};

    /** The corners of a side's two triangles. */
    private static final int[] TRIANGLES = {0, 1, 2, 0, 2, 3};

    /** Numbers for each corner: place, normal, tangent, bitangent and texture coordinates. */
    private static final int STRIDE = 14;

    /**
     * Make a mesh.
     *
     * @param blocks The blocks, at least one.
     * @param material What they are drawn with.
     * @return The mesh.
     */
    static MeshData of(@NonNull List<Block> blocks, @NonNull Material material) {
        final int corners = blocks.size() * SIDES.length * CORNERS.length;
        final float[] data = new float[corners * STRIDE];
        final int[] indices = new int[blocks.size() * SIDES.length * TRIANGLES.length];
        final Vector3f low = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f high = new Vector3f(Float.NEGATIVE_INFINITY);
        final Quaternionf turn = new Quaternionf();
        int at = 0;
        int corner = 0;
        int index = 0;
        for (Block block : blocks) {
            final Vector3f middle = new Vector3f(block.middle());
            final Vector3f half = new Vector3f(block.half());
            turn.rotationY((float) -Math.toRadians(block.turn()));
            for (float[] side : SIDES) {
                final Vector3f normal = new Vector3f(side[0], side[1], side[2]);
                final Vector3f right = new Vector3f(side[3], side[4], side[5]);
                final Vector3f up = new Vector3f(side[6], side[7], side[8]);
                for (int triangle : TRIANGLES) {
                    indices[index++] = corner + triangle;
                }
                for (int[] step : CORNERS) {
                    final Vector3f place =
                            new Vector3f(normal)
                                    .add(new Vector3f(right).mul(step[0]))
                                    .add(new Vector3f(up).mul(step[1]))
                                    .mul(half)
                                    .rotate(turn)
                                    .add(middle);
                    low.min(place);
                    high.max(place);
                    at = put(data, at, place);
                    at = put(data, at, new Vector3f(normal).rotate(turn));
                    at = put(data, at, new Vector3f(right).rotate(turn));
                    at = put(data, at, new Vector3f(up).rotate(turn));
                    data[at++] = (step[0] + 1) / 2f;
                    data[at++] = (1 - step[1]) / 2f;
                    ++corner;
                }
            }
        }
        final MeshData out = new MeshData(low, high, corners, data, indices, 0, new byte[0]);
        out.setMaterial(material);
        return out;
    }

    private static int put(float @NonNull [] data, int at, @NonNull Vector3f value) {
        data[at] = value.x;
        data[at + 1] = value.y;
        data[at + 2] = value.z;
        return at + 3;
    }

    private BlockMesh() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
