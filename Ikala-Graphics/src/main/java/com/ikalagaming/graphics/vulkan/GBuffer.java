package com.ikalagaming.graphics.vulkan;

import lombok.NonNull;

import java.util.Arrays;
import java.util.Objects;

/**
 * The gBuffer textures.
 *
 * @param textures Base color, normal, tangent, material, emission and motion textures.
 * @param depth The depth buffer.
 * @param width Width of the buffers.
 * @param height Height of the buffers.
 */
public record GBuffer(
        @NonNull TextureInfoVulkan @NonNull [] textures,
        @NonNull TextureInfoVulkan depth,
        int width,
        int height) {

    /** Index of the base color texture. */
    public static final int BASE_COLOR = 0;

    /** Index of the normal texture. */
    public static final int NORMAL = 1;

    /** Index of the tangent texture. */
    public static final int TANGENT = 2;

    /** Index of the material index texture. */
    public static final int MATERIAL = 3;

    /**
     * Index of the emission texture: the light a surface gives off, linear, and how much ambient
     * light reaches it in alpha.
     */
    public static final int EMISSION = 4;

    /**
     * Index of the motion texture: how far each pixel's surface moved on its own since last frame,
     * beyond what the camera's move gives, as seen from last frame's camera. Its x and y are in
     * normalized device coordinates, z is the change in distance from the camera in meters. Only
     * meshes that can move write it (instances and skinned meshes); it is cleared to 0, still,
     * everywhere else.
     */
    public static final int MOTION = 5;

    /** The number of textures, not counting depth. */
    public static final int TEXTURE_COUNT = 6;

    @Override
    public String toString() {
        return "GBuffer{"
                + "textures="
                + Arrays.toString(textures)
                + ", depth="
                + depth
                + ", width="
                + width
                + ", height="
                + height
                + '}';
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        GBuffer gBuffer = (GBuffer) o;
        return width == gBuffer.width
                && height == gBuffer.height
                && Objects.equals(depth, gBuffer.depth)
                && Objects.deepEquals(textures, gBuffer.textures);
    }

    @Override
    public int hashCode() {
        return Objects.hash(Arrays.hashCode(textures), depth, width, height);
    }
}
