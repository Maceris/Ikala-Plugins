package com.ikalagaming.rpg.client.scene;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.Arrays;

/**
 * Triangles that are all painted the same. Texture coordinates are in meters, and whoever draws
 * them knows how many meters a texture covers.
 */
public final class Shapes {

    /** The numbers for each corner: place, normal, tangent, bitangent and texture coordinates. */
    public static final int CORNER = 14;

    private float[] corners = new float[CORNER * 64];
    private int[] indices = new int[96];
    private int cornerCount;
    private int indexCount;

    /**
     * Add a flat piece with four corners, seen from one side.
     *
     * @param a Its bottom left corner, as seen.
     * @param b Its bottom right one.
     * @param c Its top right one.
     * @param d Its top left one.
     * @param u How far along the texture the left side is, in meters.
     * @param v How far down the texture the bottom is.
     * @return This.
     */
    public Shapes quad(
            @NonNull Vector3f a,
            @NonNull Vector3f b,
            @NonNull Vector3f c,
            @NonNull Vector3f d,
            float u,
            float v) {
        final Vector3f right = new Vector3f(b).sub(a);
        final Vector3f up = new Vector3f(d).sub(a);
        final Vector3f normal = new Vector3f(right).cross(up).normalize();
        final float across = right.length();
        final float high = up.length();
        right.normalize();
        up.normalize();
        final int first = cornerCount;
        corner(a, normal, right, up, u, v);
        corner(b, normal, right, up, u + across, v);
        corner(c, normal, right, up, u + across, v - high);
        corner(d, normal, right, up, u, v - high);
        triangle(first, first + 1, first + 2);
        triangle(first, first + 2, first + 3);
        return this;
    }

    /**
     * Add a level triangle, whose texture lies along the world's axes.
     *
     * @param a A corner.
     * @param b The next.
     * @param c The last.
     * @param faceUp Whether it is seen from above rather than from below. The order of the corners
     *     doesn't matter.
     * @return This.
     */
    public Shapes level(
            @NonNull Vector3f a, @NonNull Vector3f b, @NonNull Vector3f c, boolean faceUp) {
        final Vector3f normal = new Vector3f(0, faceUp ? 1 : -1, 0);
        final Vector3f right = new Vector3f(1, 0, 0);
        final Vector3f up = new Vector3f(0, 0, -1);
        final int first = cornerCount;
        for (Vector3f at : new Vector3f[] {a, b, c}) {
            corner(at, normal, right, up, at.x, at.z);
        }
        final boolean isUp = new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).y > 0;
        if (isUp == faceUp) {
            triangle(first, first + 1, first + 2);
        } else {
            triangle(first, first + 2, first + 1);
        }
        return this;
    }

    /**
     * Add a box that stands upright.
     *
     * @param start The middle of one end, at the height that {@code low} and {@code high} count
     *     from.
     * @param along Which way it goes, level and 1 long.
     * @param from Where along that it begins.
     * @param to Where it ends.
     * @param low Its underside.
     * @param high Its top.
     * @param half Half of how thick it is.
     * @param top What gets its top, which can be painted differently.
     * @return This.
     */
    public Shapes box(
            @NonNull Vector3f start,
            @NonNull Vector3f along,
            float from,
            float to,
            float low,
            float high,
            float half,
            @NonNull Shapes top) {
        // To the right of the way it goes, as seen from above
        final Vector3f side = new Vector3f(-along.z, 0, along.x).mul(half);
        final Vector3f[] at = new Vector3f[8];
        for (int i = 0; i < at.length; ++i) {
            at[i] =
                    new Vector3f(along)
                            .mul((i & 1) == 0 ? from : to)
                            .add(start)
                            .add(0, (i & 2) == 0 ? low : high, 0);
            if ((i & 4) == 0) {
                at[i].sub(side);
            } else {
                at[i].add(side);
            }
        }
        quad(at[4], at[5], at[7], at[6], from, -low);
        quad(at[1], at[0], at[2], at[3], -to, -low);
        quad(at[5], at[1], at[3], at[7], -half, -low);
        quad(at[0], at[4], at[6], at[2], -half, -low);
        quad(at[0], at[1], at[5], at[4], from, half);
        top.quad(at[6], at[7], at[3], at[2], from, half);
        return this;
    }

    private void corner(
            @NonNull Vector3f at,
            @NonNull Vector3f normal,
            @NonNull Vector3f right,
            @NonNull Vector3f up,
            float u,
            float v) {
        int next = cornerCount * CORNER;
        if (next == corners.length) {
            corners = Arrays.copyOf(corners, corners.length * 2);
        }
        for (Vector3f part : new Vector3f[] {at, normal, right, up}) {
            corners[next++] = part.x;
            corners[next++] = part.y;
            corners[next++] = part.z;
        }
        corners[next++] = u;
        corners[next] = v;
        cornerCount += 1;
    }

    private void triangle(int a, int b, int c) {
        if (indexCount == indices.length) {
            indices = Arrays.copyOf(indices, indices.length * 2);
        }
        indices[indexCount++] = a;
        indices[indexCount++] = b;
        indices[indexCount++] = c;
    }

    /**
     * Whether there is nothing in it.
     *
     * @return True if so.
     */
    public boolean isEmpty() {
        return indexCount == 0;
    }

    /**
     * The corners.
     *
     * @return {@link #CORNER} numbers for each.
     */
    public float[] corners() {
        return Arrays.copyOf(corners, cornerCount * CORNER);
    }

    /**
     * The triangles.
     *
     * @return The numbers of their corners, three for each.
     */
    public int[] indices() {
        return Arrays.copyOf(indices, indexCount);
    }
}
