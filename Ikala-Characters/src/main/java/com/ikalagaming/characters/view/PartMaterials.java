package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.scene.LightUnits;

import java.util.List;

/**
 * What a character's parts are drawn with: the renderer's materials made from its files', and which
 * tint colors a part's mask takes.
 *
 * @author Ches Burks
 */
final class PartMaterials {
    /** The private constructor so this utility class isn't instantiated. */
    private PartMaterials() {}

    /**
     * Make a material from the file's.
     *
     * @param data The file's material.
     * @param imageTextures The loaded images, by index, null where one couldn't be decoded.
     * @return The material.
     */
    static Material material(
            ImportedCharacter.MaterialData data, List<TextureHandle> imageTextures) {
        Material material = new Material();
        float[] color = data.baseColor();
        // Materials hold sRGB colors, glTF's factors are linear
        material.getBaseColor().set(encode(color[0]), encode(color[1]), encode(color[2]), color[3]);
        material.setMetallic(data.metallic());
        material.setRoughness(data.roughness());
        material.setSubsurface(data.shading().subsurface());
        material.setSheen(data.shading().sheen());
        material.setSheenTint(data.shading().sheenTint());
        material.setTexture(image(imageTextures, data.image()));
        material.setNormalMap(image(imageTextures, data.normalImage()));
        material.setOcclusionRoughnessMetal(image(imageTextures, data.ormImage()));
        material.setPackedOcclusion(data.packedOcclusion());
        material.setEmissiveMap(image(imageTextures, data.emissiveImage()));
        float[] emissive = data.emissive();
        // Parts give emission at the scale the renderer was tuned at, as imported models do
        material.getEmissive()
                .set(emissive[0], emissive[1], emissive[2])
                .mul(LightUnits.physical(1));
        return material;
    }

    /**
     * A loaded image.
     *
     * @param imageTextures The loaded images, by index, null where one couldn't be decoded.
     * @param index The image's index, or -1 for none.
     * @return Its texture, or null for none.
     */
    private static TextureHandle image(List<TextureHandle> imageTextures, int index) {
        return index >= 0 && index < imageTextures.size() ? imageTextures.get(index) : null;
    }

    /**
     * Which tint slot each of a part's mask channels takes. A part with a mask takes them all as
     * mapped. A part without one takes its red channel's color all over if it is untextured; a
     * textured part without a mask isn't tinted, since one color over a painted texture only
     * muddies it. Slots past the instance's tint colors are left out.
     *
     * @param channels The tint slot each mask channel (r, g, b, a) takes, or -1; null for none.
     * @param masked Whether it has a tint mask.
     * @param textured Whether its material has a texture.
     * @return The packed slots, see {@link SkinnedPart#slots}.
     */
    static int tintSlots(int[] channels, boolean masked, boolean textured) {
        if (channels == null || channels[0] < 0 && !masked) {
            return SkinnedPart.NO_TINT;
        }
        if (masked) {
            return SkinnedPart.slots(
                    slot(channels[0]), slot(channels[1]), slot(channels[2]), slot(channels[3]));
        }
        return textured ? SkinnedPart.NO_TINT : SkinnedPart.slots(slot(channels[0]), -1, -1, -1);
    }

    /**
     * A channel's tint slot, if the instance has one for it.
     *
     * @param channel The channel's position, or -1.
     * @return The slot, or -1.
     */
    private static int slot(int channel) {
        return channel < Skins.TINT_SLOTS ? channel : -1;
    }

    /**
     * Encode a linear value with the sRGB curve.
     *
     * @param linear The linear value, 0 to 1.
     * @return The encoded value.
     */
    private static float encode(float linear) {
        float value = Math.clamp(linear, 0, 1);
        return value <= 0.003_130_8f
                ? value * 12.92f
                : (float) (1.055 * Math.pow(value, 1 / 2.4) - 0.055);
    }
}
