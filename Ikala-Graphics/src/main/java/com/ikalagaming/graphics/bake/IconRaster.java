package com.ikalagaming.graphics.bake;

import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;

/**
 * Draws a model in a 1 m cell into a small picture on the CPU, like an item slot's icon or a build
 * tool's thumbnail: seen from above, the south and east sides showing, with no perspective, each
 * texel sharp and each face shaded by the way it points. The cell fills the picture whatever the
 * model's size, so a slab or a tuft of grass looks as small beside a full block as it does in the
 * world.
 */
public final class IconRaster {

    /**
     * One part of a model: some of its triangles, and what covers them.
     *
     * @param mesh The model's vertices and triangles, unturned, in meters within a cell.
     * @param firstTriangle The part's first triangle.
     * @param triangleCount How many triangles it has.
     * @param texture Its texture, sRGB, or null to fill it with {@code color}.
     * @param color Its color without a texture, as sRGB 0xAARRGGBB.
     * @param repeat Whether texture coordinates past 0 and 1 wrap around, as generated models' do,
     *     rather than clamp to the edge.
     */
    public record Part(
            @NonNull MeshData mesh,
            int firstTriangle,
            int triangleCount,
            BufferedImage texture,
            int color,
            boolean repeat) {}

    /** How many samples a pixel has along each side, smoothing the edges. */
    static final int SUPERSAMPLE = 2;

    /** How much empty space is left around the cell, as a part of the picture's size. */
    static final float MARGIN = 0.06f;

    /**
     * How far the view looks down, in degrees. 30 rather than the 35.26 of true isometric, so the
     * top doesn't crowd out the sides.
     */
    static final double PITCH_DEGREES = 30;

    /** Texels less opaque than this are holes, like the gaps around a tuft's blades. */
    static final int HOLE_ALPHA = 128;

    /** How bright faces pointing up are. */
    static final float UP_LIGHT = 1.0f;

    /** How bright faces pointing down are. */
    static final float DOWN_LIGHT = 0.5f;

    /** How bright faces pointing along z are: the south side. */
    static final float Z_LIGHT = 0.8f;

    /** How bright faces pointing along x are: the east side. */
    static final float X_LIGHT = 0.6f;

    /** Where positions start in a vertex. */
    private static final int POSITION_OFFSET = 0;

    /** Where the normal starts in a vertex. */
    private static final int NORMAL_OFFSET = 3;

    /** Where texture coordinates start in a vertex. */
    private static final int UV_OFFSET = 12;

    /** The shift of alpha in a packed color. */
    private static final int ALPHA_SHIFT = 24;

    /** The shift of red in a packed color. */
    private static final int RED_SHIFT = 16;

    /** The shift of green in a packed color. */
    private static final int GREEN_SHIFT = 8;

    /** The largest channel value. */
    private static final int CHANNEL_MAX = 255;

    /** The middle of a cell, which the view turns around. */
    private static final float CENTER = 0.5f;

    /** Not made. */
    private IconRaster() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Draw a model.
     *
     * @param parts The model's parts.
     * @param size The picture's width and height, in pixels.
     * @return The picture, rows down from the top, as sRGB 0xAARRGGBB with straight alpha; clear
     *     where nothing is drawn.
     */
    public static int[] draw(@NonNull List<Part> parts, int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("An icon needs a size above zero, not " + size);
        }
        final int fine = size * SUPERSAMPLE;
        final int[] color = new int[fine * fine];
        final float[] depth = new float[fine * fine];
        Arrays.fill(depth, Float.POSITIVE_INFINITY);
        final View view = new View(fine);
        for (Part part : parts) {
            drawPart(part, view, fine, color, depth);
        }
        return shrink(color, fine, size);
    }

    /**
     * Show a flat item's picture: scaled to fit, pixels kept sharp, centered.
     *
     * @param image The picture.
     * @param size The icon's width and height, in pixels.
     * @return The icon, rows down from the top, as sRGB 0xAARRGGBB with straight alpha; clear where
     *     the picture is clear, and around a picture that isn't square.
     */
    public static int[] picture(@NonNull BufferedImage image, int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("An icon needs a size above zero, not " + size);
        }
        final int width = image.getWidth();
        final int height = image.getHeight();
        final int[] pixels = new int[size * size];
        final float scale = (float) size / Math.max(width, height);
        final float left = (size - width * scale) / 2;
        final float top = (size - height * scale) / 2;
        for (int y = 0; y < size; ++y) {
            final int row = (int) Math.floor((y + CENTER - top) / scale);
            if (row < 0 || row >= height) {
                continue;
            }
            for (int x = 0; x < size; ++x) {
                final int column = (int) Math.floor((x + CENTER - left) / scale);
                if (column >= 0 && column < width) {
                    pixels[y * size + x] = image.getRGB(column, row);
                }
            }
        }
        return pixels;
    }

    /**
     * The view: screen axes, the way it looks, and the scale that fits a cell in the picture.
     *
     * @param right The screen's right, in the world.
     * @param up The screen's up.
     * @param forward The way the view looks, away from the viewer.
     * @param scale Pixels per meter.
     * @param offsetX Where the cell's middle lands across.
     * @param offsetY Where it lands down.
     */
    private record View(
            float[] right, float[] up, float[] forward, float scale, float offsetX, float offsetY) {

        /**
         * The view for a picture.
         *
         * @param size The picture's size in samples.
         */
        View(int size) {
            this(size, axes());
        }

        /**
         * The view for a picture, from its axes.
         *
         * @param size The picture's size in samples.
         * @param axes Right, up and forward.
         */
        private View(int size, float[][] axes) {
            this(axes[0], axes[1], axes[2], fit(size, axes), size / 2.0f, size / 2.0f);
        }

        /**
         * The view's axes: looking down at the pitch toward -x and -z, so the top, the east (+x)
         * and the south (+z) sides show.
         *
         * @return Right, up and forward, each 1 long.
         */
        private static float[][] axes() {
            final double pitch = Math.toRadians(PITCH_DEGREES);
            final double flat = Math.cos(pitch) / Math.sqrt(2);
            final float[] forward = {(float) -flat, (float) -Math.sin(pitch), (float) -flat};
            final float[] right = {(float) (1 / Math.sqrt(2)), 0, (float) (-1 / Math.sqrt(2))};
            // up = right x forward
            final float[] up = {
                right[1] * forward[2] - right[2] * forward[1],
                right[2] * forward[0] - right[0] * forward[2],
                right[0] * forward[1] - right[1] * forward[0]
            };
            return new float[][] {right, up, forward};
        }

        /**
         * The scale that fits a whole cell inside the picture, less the margin.
         *
         * @param size The picture's size in samples.
         * @param axes Right, up and forward.
         * @return Samples per meter.
         */
        private static float fit(int size, float[][] axes) {
            float across = 0;
            float down = 0;
            for (int corner = 0; corner < 8; ++corner) {
                final float x = (corner & 1) - CENTER;
                final float y = (corner >> 1 & 1) - CENTER;
                final float z = (corner >> 2 & 1) - CENTER;
                across = Math.max(across, Math.abs(dot(axes[0], x, y, z)));
                down = Math.max(down, Math.abs(dot(axes[1], x, y, z)));
            }
            final float usable = size * (1 - 2 * MARGIN) / 2;
            return usable / Math.max(across, down);
        }

        /**
         * A vector's length along an axis.
         *
         * @param axis The axis.
         * @param x The vector's x.
         * @param y Its y.
         * @param z Its z.
         * @return The dot product.
         */
        static float dot(float[] axis, float x, float y, float z) {
            return axis[0] * x + axis[1] * y + axis[2] * z;
        }
    }

    /**
     * Draw one part's triangles into the samples.
     *
     * @param part The part.
     * @param view The view.
     * @param fine The samples' width and height.
     * @param color The samples' colors.
     * @param depth The samples' depths, nearer being smaller.
     */
    private static void drawPart(
            @NonNull Part part, @NonNull View view, int fine, int[] color, float[] depth) {
        final float[] vertices = part.mesh().getVertexData();
        final int[] indices = part.mesh().getIndices();
        final int stride = MeshData.VERTEX_SIZE_IN_FLOATS;
        final int start = Math.max(0, part.firstTriangle() * 3);
        final int end = Math.min(indices.length, (part.firstTriangle() + part.triangleCount()) * 3);
        final float[] sx = new float[3];
        final float[] sy = new float[3];
        final float[] sz = new float[3];
        final float[] u = new float[3];
        final float[] v = new float[3];
        for (int t = start; t + 2 < end; t += 3) {
            float nx = 0;
            float ny = 0;
            float nz = 0;
            for (int k = 0; k < 3; ++k) {
                final int at = indices[t + k] * stride;
                final float x = vertices[at + POSITION_OFFSET] - CENTER;
                final float y = vertices[at + POSITION_OFFSET + 1] - CENTER;
                final float z = vertices[at + POSITION_OFFSET + 2] - CENTER;
                sx[k] = view.offsetX() + view.scale() * View.dot(view.right(), x, y, z);
                sy[k] = view.offsetY() - view.scale() * View.dot(view.up(), x, y, z);
                sz[k] = View.dot(view.forward(), x, y, z);
                u[k] = vertices[at + UV_OFFSET];
                v[k] = vertices[at + UV_OFFSET + 1];
                nx += vertices[at + NORMAL_OFFSET];
                ny += vertices[at + NORMAL_OFFSET + 1];
                nz += vertices[at + NORMAL_OFFSET + 2];
            }
            final float light = light(nx, ny, nz);
            fill(part, sx, sy, sz, u, v, light, fine, color, depth);
        }
    }

    /**
     * How bright a face is, from the way it points: a blend of the lights along each axis, so
     * slopes fall between.
     *
     * @param nx The normal's x, any length.
     * @param ny Its y.
     * @param nz Its z.
     * @return The brightness, 0 to 1.
     */
    static float light(float nx, float ny, float nz) {
        final float lengthSquared = nx * nx + ny * ny + nz * nz;
        if (lengthSquared <= 0) {
            return UP_LIGHT;
        }
        return (nx * nx * X_LIGHT + ny * ny * (ny > 0 ? UP_LIGHT : DOWN_LIGHT) + nz * nz * Z_LIGHT)
                / lengthSquared;
    }

    /**
     * Fill one triangle on screen, testing depth, both sides drawn.
     *
     * @param part The part it is from.
     * @param sx The corners across, in samples.
     * @param sy The corners down.
     * @param sz The corners' depths.
     * @param u The corners' texture coordinates across.
     * @param v Down.
     * @param light How bright the face is.
     * @param fine The samples' width and height.
     * @param color The samples' colors.
     * @param depth The samples' depths.
     */
    private static void fill(
            @NonNull Part part,
            float[] sx,
            float[] sy,
            float[] sz,
            float[] u,
            float[] v,
            float light,
            int fine,
            int[] color,
            float[] depth) {
        final float area = (sx[1] - sx[0]) * (sy[2] - sy[0]) - (sx[2] - sx[0]) * (sy[1] - sy[0]);
        if (Math.abs(area) < 1e-6f) {
            // Edge on: nothing shows
            return;
        }
        final int minX = Math.max(0, (int) Math.floor(Math.min(sx[0], Math.min(sx[1], sx[2]))));
        final int maxX =
                Math.min(fine - 1, (int) Math.ceil(Math.max(sx[0], Math.max(sx[1], sx[2]))));
        final int minY = Math.max(0, (int) Math.floor(Math.min(sy[0], Math.min(sy[1], sy[2]))));
        final int maxY =
                Math.min(fine - 1, (int) Math.ceil(Math.max(sy[0], Math.max(sy[1], sy[2]))));
        for (int py = minY; py <= maxY; ++py) {
            final float cy = py + CENTER;
            for (int px = minX; px <= maxX; ++px) {
                final float cx = px + CENTER;
                // Barycentric weights, the same sign as the area inside
                final float w0 = ((sx[1] - cx) * (sy[2] - cy) - (sx[2] - cx) * (sy[1] - cy)) / area;
                final float w1 = ((sx[2] - cx) * (sy[0] - cy) - (sx[0] - cx) * (sy[2] - cy)) / area;
                final float w2 = 1 - w0 - w1;
                if (w0 < 0 || w1 < 0 || w2 < 0) {
                    continue;
                }
                final int at = py * fine + px;
                final float z = w0 * sz[0] + w1 * sz[1] + w2 * sz[2];
                if (z >= depth[at]) {
                    continue;
                }
                final int texel;
                if (part.texture() == null) {
                    texel = part.color();
                } else {
                    texel =
                            sample(
                                    part.texture(),
                                    w0 * u[0] + w1 * u[1] + w2 * u[2],
                                    w0 * v[0] + w1 * v[1] + w2 * v[2],
                                    part.repeat());
                }
                if ((texel >>> ALPHA_SHIFT) < HOLE_ALPHA) {
                    continue;
                }
                depth[at] = z;
                color[at] = shade(texel, light);
            }
        }
    }

    /**
     * The nearest texel to some texture coordinates.
     *
     * @param texture The texture.
     * @param u Across, 0 to 1 over the texture.
     * @param v Down.
     * @param repeat Whether coordinates outside wrap around rather than clamp.
     * @return The texel, 0xAARRGGBB.
     */
    static int sample(@NonNull BufferedImage texture, float u, float v, boolean repeat) {
        final int width = texture.getWidth();
        final int height = texture.getHeight();
        int x = (int) Math.floor(u * width);
        int y = (int) Math.floor(v * height);
        if (repeat) {
            x = Math.floorMod(x, width);
            y = Math.floorMod(y, height);
        } else {
            x = Math.clamp(x, 0, width - 1);
            y = Math.clamp(y, 0, height - 1);
        }
        return texture.getRGB(x, y);
    }

    /**
     * A texel shaded by a face's brightness, made opaque.
     *
     * @param texel The texel, 0xAARRGGBB.
     * @param light The brightness, 0 to 1.
     * @return The shaded color.
     */
    private static int shade(int texel, float light) {
        final int red = Math.round(((texel >> RED_SHIFT) & CHANNEL_MAX) * light);
        final int green = Math.round(((texel >> GREEN_SHIFT) & CHANNEL_MAX) * light);
        final int blue = Math.round((texel & CHANNEL_MAX) * light);
        return CHANNEL_MAX << ALPHA_SHIFT | red << RED_SHIFT | green << GREEN_SHIFT | blue;
    }

    /**
     * Average each pixel's samples, weighting colors by how much of the pixel they cover.
     *
     * @param samples The samples.
     * @param fine Their width and height.
     * @param size The picture's width and height.
     * @return The picture.
     */
    private static int[] shrink(int[] samples, int fine, int size) {
        final int[] out = new int[size * size];
        final int count = SUPERSAMPLE * SUPERSAMPLE;
        for (int y = 0; y < size; ++y) {
            for (int x = 0; x < size; ++x) {
                int covered = 0;
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int dy = 0; dy < SUPERSAMPLE; ++dy) {
                    for (int dx = 0; dx < SUPERSAMPLE; ++dx) {
                        final int sample =
                                samples[(y * SUPERSAMPLE + dy) * fine + x * SUPERSAMPLE + dx];
                        if ((sample >>> ALPHA_SHIFT) == 0) {
                            continue;
                        }
                        ++covered;
                        red += (sample >> RED_SHIFT) & CHANNEL_MAX;
                        green += (sample >> GREEN_SHIFT) & CHANNEL_MAX;
                        blue += sample & CHANNEL_MAX;
                    }
                }
                if (covered == 0) {
                    continue;
                }
                final int alpha = CHANNEL_MAX * covered / count;
                out[y * size + x] =
                        alpha << ALPHA_SHIFT
                                | red / covered << RED_SHIFT
                                | green / covered << GREEN_SHIFT
                                | blue / covered;
            }
        }
        return out;
    }
}
