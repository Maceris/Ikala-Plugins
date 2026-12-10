package com.ikalagaming.factory.render;

import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;
import org.joml.Vector3f;

import java.awt.image.BufferedImage;
import java.util.Arrays;

/**
 * Models made from an item's picture, for items lying in the world: a cube for each pixel that
 * isn't clear, one pixel thick, with only the faces that show. Every face of a pixel's cube is
 * textured with the middle of that pixel, so edges show its color and nothing bleeds in from its
 * neighbors at any filtering. Pure: nothing is uploaded.
 */
final class SpriteMesh {

    /**
     * How wide and tall the picture is in the model, in cells. Item models are drawn at a quarter
     * of their size ({@link ItemRenderer}), so a flat item is half a meter across and its pixels
     * 1/32 m, as in Minecraft.
     */
    static final float SPAN = 2;

    /** The middle of a cell, which items turn around. */
    static final float CENTER = 0.5f;

    /** Pixels less opaque than this are left out. */
    static final int CLEAR_ALPHA = 128;

    /** The floats in a vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Corners in a quad. */
    private static final int QUAD = 4;

    /** Indices in a quad's two triangles. */
    private static final int QUAD_INDICES = 6;

    /** The shift of alpha in a packed color. */
    private static final int ALPHA_SHIFT = 24;

    /** One channel. */
    private static final int CHANNEL_MASK = 0xFF;

    /** Not made. */
    private SpriteMesh() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Whether a pixel shows.
     *
     * @param image The picture.
     * @param x Its column, which may be outside the picture.
     * @param y Its row, from the top, which may be outside the picture.
     * @return Whether it is inside and opaque enough.
     */
    static boolean solid(@NonNull BufferedImage image, int x, int y) {
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
            return false;
        }
        return (image.getRGB(x, y) >>> ALPHA_SHIFT & CHANNEL_MASK) >= CLEAR_ALPHA;
    }

    /**
     * Make a picture's model: {@link #SPAN} cells across its longer side, standing upright in the
     * xy plane with its bottom at y = 0, centered on the middle of a cell in x and z, facing +z.
     *
     * @param image The picture.
     * @return The model, without a material, or null if every pixel is clear.
     */
    static MeshData extrude(@NonNull BufferedImage image) {
        final int width = image.getWidth();
        final int height = image.getHeight();
        final float pixel = SPAN / Math.max(width, height);
        final float left = CENTER - pixel * width / 2;
        final float back = CENTER - pixel / 2;
        final Builder builder = new Builder();
        for (int row = 0; row < height; ++row) {
            for (int column = 0; column < width; ++column) {
                if (!solid(image, column, row)) {
                    continue;
                }
                final float[] min = {left + column * pixel, (height - 1 - row) * pixel, back};
                final float[] max = {min[0] + pixel, min[1] + pixel, back + pixel};
                final float u = (column + CENTER) / width;
                final float v = (row + CENTER) / height;
                builder.face(2, 1, min, max, u, v);
                builder.face(2, -1, min, max, u, v);
                if (!solid(image, column - 1, row)) {
                    builder.face(0, -1, min, max, u, v);
                }
                if (!solid(image, column + 1, row)) {
                    builder.face(0, 1, min, max, u, v);
                }
                // Rows count down from the top
                if (!solid(image, column, row - 1)) {
                    builder.face(1, 1, min, max, u, v);
                }
                if (!solid(image, column, row + 1)) {
                    builder.face(1, -1, min, max, u, v);
                }
            }
        }
        if (builder.quads == 0) {
            return null;
        }
        return new MeshData(
                new Vector3f(left, 0, back),
                new Vector3f(left + pixel * width, pixel * height, back + pixel),
                builder.quads * QUAD,
                Arrays.copyOf(builder.vertices, builder.quads * QUAD * STRIDE),
                Arrays.copyOf(builder.indices, builder.quads * QUAD_INDICES),
                0,
                new byte[0]);
    }

    /** Vertices and indices, growing as faces are added. */
    private static final class Builder {
        /** The vertex data, with room to spare. */
        private float[] vertices = new float[QUAD * STRIDE * 64];

        /** The indices, with room to spare. */
        private int[] indices = new int[QUAD_INDICES * 64];

        /** The quads added so far. */
        private int quads;

        /**
         * Add one face of a box, counter-clockwise seen from outside, all its corners at one
         * texture coordinate.
         *
         * @param axis The axis it faces along.
         * @param sign 1 to face up the axis, -1 down it.
         * @param min The box's lowest corner.
         * @param max The box's highest corner.
         * @param u The texture coordinate across.
         * @param v The texture coordinate down.
         */
        void face(int axis, int sign, float[] min, float[] max, float u, float v) {
            if ((quads + 1) * QUAD * STRIDE > vertices.length) {
                vertices = Arrays.copyOf(vertices, vertices.length * 2);
                indices = Arrays.copyOf(indices, indices.length * 2);
            }
            // e1 x e2 is the axis, so (0,0), (1,0), (1,1), (0,1) is counter-clockwise from +axis
            final int e1 = (axis + 1) % AXES;
            final int e2 = (axis + 2) % AXES;
            final float plane = sign > 0 ? max[axis] : min[axis];
            final int[][] square = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
            final int first = quads * QUAD;
            for (int i = 0; i < QUAD; ++i) {
                // Reversed for faces pointing down the axis
                final int[] corner = square[sign > 0 ? i : QUAD - 1 - i];
                final int at = (first + i) * STRIDE;
                vertices[at + axis] = plane;
                vertices[at + e1] = corner[0] == 0 ? min[e1] : max[e1];
                vertices[at + e2] = corner[1] == 0 ? min[e2] : max[e2];
                // Normal, tangent and bitangent: the axis, then the face's two edges
                vertices[at + AXES + axis] = sign;
                vertices[at + 2 * AXES + e1] = 1;
                vertices[at + 3 * AXES + e2] = sign;
                vertices[at + 4 * AXES] = u;
                vertices[at + 4 * AXES + 1] = v;
            }
            final int at = quads * QUAD_INDICES;
            indices[at] = first;
            indices[at + 1] = first + 1;
            indices[at + 2] = first + 2;
            indices[at + 3] = first;
            indices[at + 4] = first + 2;
            indices[at + 5] = first + 3;
            ++quads;
        }
    }
}
