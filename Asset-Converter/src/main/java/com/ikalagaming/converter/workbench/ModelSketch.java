package com.ikalagaming.converter.workbench;

import com.ikalagaming.graphics.Srgb;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.util.List;

/**
 * A small picture of a mesh for a model graph node, drawn on the CPU: seen from above the front
 * right corner, flat shaded by a light from above the front left, each slot in its own color, sized
 * so the model's whole footprint fits, so every node's picture is at the same scale. Drawn at twice
 * the size and averaged down, to soften the edges.
 */
public final class ModelSketch {
    /** Each slot's color, sRGB, by its place in the model's list, wrapping round. */
    private static final float[][] SLOT_COLORS = {
        {0.8f, 0.8f, 0.8f}, {0.75f, 0.55f, 0.35f}, {0.45f, 0.65f, 0.4f}, {0.45f, 0.55f, 0.75f},
        {0.75f, 0.45f, 0.45f}, {0.7f, 0.65f, 0.4f}, {0.6f, 0.5f, 0.7f}, {0.4f, 0.65f, 0.65f}
    };

    /** The background, linear. */
    private static final float BACKGROUND = 0.02f;

    /** How much of a face's color shows when it faces away from the light. */
    private static final float AMBIENT = 0.35f;

    /** The light's direction, toward it: above, front and left. */
    private static final float[] LIGHT = normalize(-0.4f, 0.8f, 0.45f);

    /** Not made. */
    private ModelSketch() {}

    /**
     * Draw a mesh.
     *
     * @param mesh The mesh, in meters.
     * @param slots Each slot's run of triangles.
     * @param footprint The model's cells along x, y and z, which the picture fits.
     * @param size The picture's width and height in pixels.
     * @return Linear red, green, blue and alpha per pixel, rows from the top.
     */
    public static float[] draw(
            @NonNull MeshData mesh,
            @NonNull List<SlotSection.Slot> slots,
            int @NonNull [] footprint,
            int size) {
        return draw(
                mesh,
                slots,
                new float[3],
                new float[] {footprint[0], footprint[1], footprint[2]},
                size);
    }

    /**
     * Draw a mesh fitting a box rather than a footprint, as for a part off the grid.
     *
     * @param mesh The mesh, in meters.
     * @param slots Each slot's run of triangles.
     * @param low The box's low corner, which the picture fits.
     * @param high Its high corner.
     * @param size The picture's width and height in pixels.
     * @return Linear red, green, blue and alpha per pixel, rows from the top.
     */
    public static float[] draw(
            @NonNull MeshData mesh,
            @NonNull List<SlotSection.Slot> slots,
            float @NonNull [] low,
            float @NonNull [] high,
            int size) {
        final int big = size * 2;
        final float[] color = new float[big * big * 3];
        final float[] depth = new float[big * big];
        java.util.Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        java.util.Arrays.fill(color, BACKGROUND);
        // Fit the box's eight corners
        float minX = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (int c = 0; c < 8; ++c) {
            final float[] p =
                    project(
                            (c & 1) == 0 ? low[0] : high[0],
                            (c >> 1 & 1) == 0 ? low[1] : high[1],
                            (c >> 2) == 0 ? low[2] : high[2]);
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]);
            maxY = Math.max(maxY, p[1]);
        }
        final float scale = big * 0.94f / Math.max(maxX - minX, maxY - minY);
        final float offsetX = big / 2f - (minX + maxX) / 2 * scale;
        final float offsetY = big / 2f + (minY + maxY) / 2 * scale;
        final float[] v = mesh.getVertexData();
        final int[] indices = mesh.getIndices();
        final int stride = MeshData.VERTEX_SIZE_IN_FLOATS;
        final float[][] screen = new float[3][];
        for (int s = 0; s < slots.size(); ++s) {
            final float[] srgb = SLOT_COLORS[s % SLOT_COLORS.length];
            final SlotSection.Slot slot = slots.get(s);
            for (int t = slot.firstTriangle();
                    t < slot.firstTriangle() + slot.triangleCount();
                    ++t) {
                final int a = indices[t * 3] * stride;
                final float light =
                        AMBIENT
                                + (1 - AMBIENT)
                                        * Math.max(
                                                0,
                                                v[a + 3] * LIGHT[0]
                                                        + v[a + 4] * LIGHT[1]
                                                        + v[a + 5] * LIGHT[2]);
                final float r = Srgb.decodeByte(Math.round(srgb[0] * 255)) * light;
                final float g = Srgb.decodeByte(Math.round(srgb[1] * 255)) * light;
                final float b = Srgb.decodeByte(Math.round(srgb[2] * 255)) * light;
                for (int i = 0; i < 3; ++i) {
                    final int at = indices[t * 3 + i] * stride;
                    final float[] p = project(v[at], v[at + 1], v[at + 2]);
                    screen[i] = new float[] {offsetX + p[0] * scale, offsetY - p[1] * scale, p[2]};
                }
                fill(screen, big, color, depth, r, g, b);
            }
        }
        final float[] out = new float[size * size * 4];
        for (int y = 0; y < size; ++y) {
            for (int x = 0; x < size; ++x) {
                for (int c = 0; c < 3; ++c) {
                    float sum = 0;
                    for (int dy = 0; dy < 2; ++dy) {
                        for (int dx = 0; dx < 2; ++dx) {
                            sum += color[((y * 2 + dy) * big + x * 2 + dx) * 3 + c];
                        }
                    }
                    out[(y * size + x) * 4 + c] = sum / 4;
                }
                out[(y * size + x) * 4 + 3] = 1;
            }
        }
        return out;
    }

    /**
     * Fill a triangle, keeping the nearest surface at each pixel. Faces seen from behind are
     * skipped, as a closed mesh's always are hidden; two-sided planes have a face each way.
     *
     * @param p The corners on the picture, x right, y down, and depth, larger nearer.
     * @param size The picture's width and height.
     * @param color The picture's colors.
     * @param depth The picture's depths.
     * @param r The red to fill with.
     * @param g The green.
     * @param b The blue.
     */
    private static void fill(
            float[][] p, int size, float[] color, float[] depth, float r, float g, float b) {
        final float area = edge(p[0], p[1], p[2][0], p[2][1]);
        // Counter-clockwise seen from the front is clockwise with y down
        if (area >= 0) {
            return;
        }
        final int minX =
                Math.max(0, (int) Math.floor(Math.min(p[0][0], Math.min(p[1][0], p[2][0]))));
        final int maxX =
                Math.min(size - 1, (int) Math.ceil(Math.max(p[0][0], Math.max(p[1][0], p[2][0]))));
        final int minY =
                Math.max(0, (int) Math.floor(Math.min(p[0][1], Math.min(p[1][1], p[2][1]))));
        final int maxY =
                Math.min(size - 1, (int) Math.ceil(Math.max(p[0][1], Math.max(p[1][1], p[2][1]))));
        for (int y = minY; y <= maxY; ++y) {
            for (int x = minX; x <= maxX; ++x) {
                final float px = x + 0.5f;
                final float py = y + 0.5f;
                final float w0 = edge(p[1], p[2], px, py) / area;
                final float w1 = edge(p[2], p[0], px, py) / area;
                final float w2 = edge(p[0], p[1], px, py) / area;
                if (w0 < 0 || w1 < 0 || w2 < 0) {
                    continue;
                }
                final float z = w0 * p[0][2] + w1 * p[1][2] + w2 * p[2][2];
                final int at = y * size + x;
                if (z > depth[at]) {
                    depth[at] = z;
                    color[at * 3] = r;
                    color[at * 3 + 1] = g;
                    color[at * 3 + 2] = b;
                }
            }
        }
    }

    /**
     * Twice the signed area of a triangle of two corners and a point.
     *
     * @param a The first corner.
     * @param b The second corner.
     * @param x The point's x.
     * @param y The point's y.
     * @return The area, doubled.
     */
    private static float edge(float[] a, float[] b, float x, float y) {
        return (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]);
    }

    /**
     * A point as seen: turned 45 degrees about y so the front right corner faces the viewer, then
     * tipped 30 degrees down.
     *
     * @param x Along x, in meters.
     * @param y Along y.
     * @param z Along z.
     * @return Across, up, and toward the viewer.
     */
    static float[] project(float x, float y, float z) {
        final float c = (float) Math.sqrt(0.5);
        // Looking from +x +z toward the origin: right is (c, 0, -c), toward the viewer (c, 0, c)
        final float across = c * x - c * z;
        final float toward = c * x + c * z;
        final float tipCos = (float) Math.cos(Math.toRadians(30));
        final float tipSin = (float) Math.sin(Math.toRadians(30));
        return new float[] {across, y * tipCos - toward * tipSin, toward * tipCos + y * tipSin};
    }

    /**
     * A unit direction.
     *
     * @param x Along x.
     * @param y Along y.
     * @param z Along z.
     * @return It, made one long.
     */
    private static float[] normalize(float x, float y, float z) {
        final float length = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[] {x / length, y / length, z / length};
    }
}
