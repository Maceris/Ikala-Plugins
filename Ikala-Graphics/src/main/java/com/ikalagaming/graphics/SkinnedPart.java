package com.ikalagaming.graphics;

import com.ikalagaming.graphics.graph.Material;

import lombok.NonNull;

/**
 * One mesh a skinned instance draws, the material it is drawn with, and how its instance's tint
 * colors color it.
 *
 * <p>A tint mask is a texture whose four channels say how much of a tint color each texel takes.
 * {@code tintSlots} maps each mask channel to one of the instance's {@value Skins#TINT_SLOTS} tint
 * colors (see {@link Skins#setTints}), or to none. The surface's color is multiplied, in linear
 * light, by each mapped color, as much as its channel says: {@code color *= mix(white, tint,
 * mask)}. A part with slots but no mask takes the red channel's color everywhere, so plain parts
 * can be tinted whole.
 *
 * <p>A part that takes decals shows its instance's decal where it lies in the decal's box (see
 * {@link SkinnedDecal}), like a shirt or a bare chest under an emblem.
 *
 * <p>A tint color left unset (see {@link Skins#UNSET}) gives each part its own color for that
 * channel instead, its fallback: so parts sharing a slot keep their own colors until the slot is
 * set, like two garments in one palette channel that no one has colored yet.
 *
 * <p>A part whose material has fur (see {@link Material#hasFur()}) can scale its fur's length per
 * joint of its instance's skeleton, blended by each vertex's skin weights, so clothing over some of
 * its bones presses the fur there down: a sleeve over the upper and lower arm, and a bare paw.
 *
 * @param mesh The skinned mesh.
 * @param material The material, which must be in the scene's material cache, or null for the
 *     default material.
 * @param tintMask The tint mask, linear rather than sRGB, or null for none.
 * @param tintSlots Which tint color each mask channel takes, from {@link #slots}, or {@link
 *     #NO_TINT}.
 * @param fallbacks The color each mask channel (r, g, b, a) takes where its slot's tint is unset,
 *     packed sRGB with red in the low byte (see {@link #pack}); white changes nothing.
 *     <p>A shadow-only part is left out of what the camera sees but still casts shadows, like a
 *     first-person player's own head, so their shadow is whole.
 * @param decals Whether it shows its instance's decal.
 * @param shadowOnly Whether it only casts shadows, unseen by the camera.
 * @param furScales How much of its fur's length each joint of the skeleton keeps, 0 to 1, by the
 *     joint's index in the palette; joints past the end keep all of it. Null for all of it
 *     everywhere.
 * @see Skins#setParts(SkinnedInstanceHandle, java.util.List)
 */
public record SkinnedPart(
        @NonNull SkinnedMeshHandle mesh,
        Material material,
        TextureHandle tintMask,
        int tintSlots,
        int @NonNull [] fallbacks,
        boolean decals,
        boolean shadowOnly,
        float[] furScales) {
    /** Slots that take no tint for any channel. */
    public static final int NO_TINT = 0xFFFF_FFFF;

    /** A packed color that changes nothing. */
    public static final int WHITE = 0xFFFF_FFFF;

    /** How many mask channels a part has, each with a fallback color. */
    public static final int CHANNELS = 4;

    /**
     * Check the fallbacks and fur scales.
     *
     * @throws IllegalArgumentException If there isn't one fallback per mask channel, or a fur scale
     *     is outside 0 to 1.
     */
    public SkinnedPart {
        if (fallbacks.length != CHANNELS) {
            throw new IllegalArgumentException("A part has one fallback color per mask channel");
        }
        fallbacks = fallbacks.clone();
        if (furScales != null) {
            for (float scale : furScales) {
                if (!(scale >= 0 && scale <= 1)) {
                    throw new IllegalArgumentException("Fur scales run from 0 to 1");
                }
            }
            furScales = furScales.clone();
        }
    }

    /**
     * A part with its fur at full length.
     *
     * @param mesh The skinned mesh.
     * @param material The material, which must be in the scene's material cache, or null for the
     *     default material.
     * @param tintMask The tint mask, linear rather than sRGB, or null for none.
     * @param tintSlots Which tint color each mask channel takes, from {@link #slots}, or {@link
     *     #NO_TINT}.
     * @param fallbacks The color each mask channel takes where its slot's tint is unset.
     * @param decals Whether it shows its instance's decal.
     * @param shadowOnly Whether it only casts shadows, unseen by the camera.
     */
    public SkinnedPart(
            @NonNull SkinnedMeshHandle mesh,
            Material material,
            TextureHandle tintMask,
            int tintSlots,
            int @NonNull [] fallbacks,
            boolean decals,
            boolean shadowOnly) {
        this(mesh, material, tintMask, tintSlots, fallbacks, decals, shadowOnly, null);
    }

    /**
     * A part the camera sees.
     *
     * @param mesh The skinned mesh.
     * @param material The material, which must be in the scene's material cache, or null for the
     *     default material.
     * @param tintMask The tint mask, linear rather than sRGB, or null for none.
     * @param tintSlots Which tint color each mask channel takes, from {@link #slots}, or {@link
     *     #NO_TINT}.
     * @param fallbacks The color each mask channel takes where its slot's tint is unset.
     * @param decals Whether it shows its instance's decal.
     */
    public SkinnedPart(
            @NonNull SkinnedMeshHandle mesh,
            Material material,
            TextureHandle tintMask,
            int tintSlots,
            int @NonNull [] fallbacks,
            boolean decals) {
        this(mesh, material, tintMask, tintSlots, fallbacks, decals, false);
    }

    /**
     * This part, shadow-only or seen.
     *
     * @param only Whether it only casts shadows.
     * @return The part, this one if it already is.
     */
    public SkinnedPart withShadowOnly(boolean only) {
        return only == shadowOnly
                ? this
                : new SkinnedPart(
                        mesh, material, tintMask, tintSlots, fallbacks, decals, only, furScales);
    }

    /**
     * This part with its fur's length scaled per joint.
     *
     * @param scales How much of its fur's length each joint keeps, 0 to 1, by the joint's index in
     *     the palette, or null for all of it everywhere.
     * @return The part.
     * @throws IllegalArgumentException If a scale is outside 0 to 1.
     */
    public SkinnedPart withFurScales(float[] scales) {
        return new SkinnedPart(
                mesh, material, tintMask, tintSlots, fallbacks, decals, shadowOnly, scales);
    }

    /**
     * How much of its fur's length each joint keeps.
     *
     * @return A copy of the scales, or null for all of it everywhere.
     */
    @Override
    public float[] furScales() {
        return furScales == null ? null : furScales.clone();
    }

    /**
     * How many joints have their own fur scale, without copying them, for packing each frame.
     *
     * @return The count, 0 for none.
     */
    public int furScaleCount() {
        return furScales == null ? 0 : furScales.length;
    }

    /**
     * How much of its fur's length a joint keeps, without copying the scales.
     *
     * @param joint The joint's index in the palette.
     * @return The scale, 0 to 1, 1 for joints without one.
     */
    public float furScale(int joint) {
        return furScales == null || joint < 0 || joint >= furScales.length ? 1 : furScales[joint];
    }

    /**
     * A part that shows no decal.
     *
     * @param mesh The skinned mesh.
     * @param material The material, which must be in the scene's material cache, or null for the
     *     default material.
     * @param tintMask The tint mask, linear rather than sRGB, or null for none.
     * @param tintSlots Which tint color each mask channel takes, from {@link #slots}, or {@link
     *     #NO_TINT}.
     * @param fallbacks The color each mask channel takes where its slot's tint is unset.
     */
    public SkinnedPart(
            @NonNull SkinnedMeshHandle mesh,
            Material material,
            TextureHandle tintMask,
            int tintSlots,
            int @NonNull [] fallbacks) {
        this(mesh, material, tintMask, tintSlots, fallbacks, false);
    }

    /**
     * A part tinted by its instance's colors, white where they are unset.
     *
     * @param mesh The skinned mesh.
     * @param material The material, which must be in the scene's material cache, or null for the
     *     default material.
     * @param tintMask The tint mask, linear rather than sRGB, or null for none.
     * @param tintSlots Which tint color each mask channel takes, from {@link #slots}, or {@link
     *     #NO_TINT}.
     */
    public SkinnedPart(
            @NonNull SkinnedMeshHandle mesh,
            Material material,
            TextureHandle tintMask,
            int tintSlots) {
        this(mesh, material, tintMask, tintSlots, new int[] {WHITE, WHITE, WHITE, WHITE});
    }

    /** The slot number that means a channel takes no tint. */
    private static final int NO_SLOT = 0xFF;

    /** Bits per channel's slot in packed slots. */
    private static final int SLOT_BITS = 8;

    /**
     * A part drawn as its material says, with no tint.
     *
     * @param mesh The skinned mesh.
     * @param material The material, which must be in the scene's material cache, or null for the
     *     default material.
     */
    public SkinnedPart(@NonNull SkinnedMeshHandle mesh, Material material) {
        this(mesh, material, null, NO_TINT);
    }

    /**
     * Pack an sRGB color as tint colors are packed, with red in the low byte.
     *
     * @param red Red, 0 to 1.
     * @param green Green, 0 to 1.
     * @param blue Blue, 0 to 1.
     * @return The packed color.
     */
    public static int pack(float red, float green, float blue) {
        return channel(red) | channel(green) << 8 | channel(blue) << 16 | 0xFF << 24;
    }

    /**
     * A color channel as a byte.
     *
     * @param value The channel, 0 to 1.
     * @return The byte, 0 to 255.
     */
    private static int channel(float value) {
        return Math.round(Math.clamp(value, 0, 1) * 255);
    }

    /**
     * Pack which tint color each mask channel takes.
     *
     * @param red The red channel's slot, 0 to {@value Skins#TINT_SLOTS} - 1, or -1 for none.
     * @param green The green channel's slot, or -1.
     * @param blue The blue channel's slot, or -1.
     * @param alpha The alpha channel's slot, or -1.
     * @return The packed slots.
     * @throws IllegalArgumentException If a slot is out of range.
     */
    public static int slots(int red, int green, int blue, int alpha) {
        return slot(red)
                | slot(green) << SLOT_BITS
                | slot(blue) << 2 * SLOT_BITS
                | slot(alpha) << 3 * SLOT_BITS;
    }

    /**
     * Check and encode one channel's slot.
     *
     * @param slot The slot, or -1 for none.
     * @return The encoded slot.
     */
    private static int slot(int slot) {
        if (slot < -1 || slot >= Skins.TINT_SLOTS) {
            throw new IllegalArgumentException(
                    "Tint slots go from 0 to " + (Skins.TINT_SLOTS - 1) + ", or -1 for none");
        }
        return slot < 0 ? NO_SLOT : slot;
    }
}
