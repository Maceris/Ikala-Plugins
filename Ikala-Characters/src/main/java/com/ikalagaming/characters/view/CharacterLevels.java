package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.lod.SkinnedSimplifier;

import lombok.NonNull;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A built character's reduced levels of detail: each part simplified to a share of its triangles,
 * once per built look, after what its worn parts hide is dropped and layers are pushed out, so the
 * levels are of what is actually drawn. A character is drawn at the level its size on screen calls
 * for (see {@link #choose}), and all of a level's parts swap together.
 *
 * <p>Past the reduced levels, the whole character is one mesh in one material ({@link Far}), so it
 * is one draw: each part reduced further, merged, and colored by its average look, with the look's
 * tints applied. The averages are texels of two small palette images, a part's vertices all at the
 * middle of its texel: their texture coordinates don't change across a triangle, so the GPU always
 * samples the full size image and never a mip level that blends parts together.
 *
 * @author Ches Burks
 */
public final class CharacterLevels {
    /** The share of each part's triangles each reduced level keeps, finest first. */
    static final float[] SHARES = {0.4f, 0.15f};

    /** The share of each part's triangles the merged far level keeps. */
    static final float FAR_SHARE = 0.06f;

    /**
     * How much of the view's height a character's bounds' sphere spans, below which each coarser
     * level is drawn: about 180, 70 and 30 pixels tall at 1080 lines. The last is the far level's.
     */
    static final float[] SIZES = {0.1f, 0.04f, 0.016f};

    /**
     * How far past a level's size a character must grow before the finer level comes back, so one
     * on the line doesn't flicker between them.
     */
    static final float MARGIN = 1.2f;

    /** Parts with fewer triangles than this aren't reduced: there is little to take. */
    static final int MIN_TRIANGLES = 64;

    /**
     * The system property that draws every character at one level, for checking how the levels look
     * up close: 0 for full detail, 1 for the first reduced level and so on, the far level last.
     */
    public static final String FORCED_LEVEL = "ikala.characters.level";

    /** The level every character is drawn at, from {@link #FORCED_LEVEL}, or -1 to choose. */
    private static final int FORCED = Integer.getInteger(FORCED_LEVEL, -1);

    /** Floats per vertex. */
    private static final int FLOATS = SkinnedSimplifier.FLOATS;

    /** Where a vertex's texture coordinates start. */
    private static final int UV = 12;

    /** Bones per vertex. */
    private static final int BONES = SkinnedSimplifier.BONES;

    /** Bytes per palette texel. */
    private static final int TEXEL_BYTES = 4;

    /** The most a byte holds. */
    private static final int BYTE_MAX = 0xFF;

    /** Bits in a byte. */
    private static final int BYTE_BITS = 8;

    /** A slot byte that takes no tint, see {@link SkinnedPart#slots}. */
    private static final int NO_SLOT = 0xFF;

    /**
     * One reduced level's meshes.
     *
     * @param parts Each part's mesh at this level, by the part's index; the full part where it
     *     isn't reduced.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     */
    public record Level(@NonNull List<ImportedCharacter.Part> parts, List<int[]> regions) {}

    /**
     * The far level: the whole character as one mesh.
     *
     * @param mesh Every part reduced and merged, each vertex's texture coordinates at the middle of
     *     its part's palette texels.
     * @param colors Each part's average base color, sRGB, one texel each in a row.
     * @param looks Each part's average roughness in green and metalness in blue, linear, laid out
     *     as the colors are.
     */
    public record Far(
            ImportedCharacter.@NonNull Part mesh,
            ShownCharacter.@NonNull DecodedImage colors,
            ShownCharacter.@NonNull DecodedImage looks) {}

    /**
     * A character's levels.
     *
     * @param reduced The reduced levels, finest first.
     * @param far The far level, or null for none.
     */
    public record Levels(@NonNull List<Level> reduced, Far far) {
        /** No levels: always drawn in full. */
        public static final Levels NONE = new Levels(List.of(), null);

        /**
         * How many levels past full detail there are.
         *
         * @return The count, the far level included.
         */
        public int count() {
            return reduced.size() + (far == null ? 0 : 1);
        }
    }

    /**
     * What a look shows a part as, for averaging it.
     *
     * @param materials The character's materials.
     * @param images The character's images decoded, by index, null for any that couldn't be.
     * @param channels For each part, the tint slot each tint mask channel takes, or null.
     * @param fallbacks For each part, each tint mask channel's color while its slot is unset, or
     *     null.
     * @param tints The look's tint slots' colors, sRGB, three floats each, NaN for unset.
     */
    public record Look(
            @NonNull List<ImportedCharacter.MaterialData> materials,
            @NonNull List<ShownCharacter.DecodedImage> images,
            List<int[]> channels,
            List<int[]> fallbacks,
            float @NonNull [] tints) {}

    private CharacterLevels() {}

    /**
     * Make a character's levels.
     *
     * @param character The character, as built.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     * @param look What its parts look like, for the far level's colors.
     * @return The levels: {@link #SHARES} reduced ones and a far one.
     */
    public static Levels make(
            @NonNull ImportedCharacter character, List<int[]> regions, @NonNull Look look) {
        List<Level> levels = new ArrayList<>(SHARES.length);
        for (float share : SHARES) {
            levels.add(reduce(character, regions, share));
        }
        return new Levels(
                Collections.unmodifiableList(levels),
                far(character, reduce(character, null, FAR_SHARE), look));
    }

    /**
     * Reduce each part to a share of its triangles.
     *
     * @param character The character.
     * @param regions Its parts' regions, or null.
     * @param share The share to keep.
     * @return The level.
     */
    private static Level reduce(ImportedCharacter character, List<int[]> regions, float share) {
        List<ImportedCharacter.Part> parts = new ArrayList<>();
        List<int[]> levelRegions = regions == null ? null : new ArrayList<>();
        for (int p = 0; p < character.parts().size(); ++p) {
            ImportedCharacter.Part part = character.parts().get(p);
            int[] partRegions = regions == null ? null : regions.get(p);
            final int triangles = part.indices().length / 3;
            if (triangles < MIN_TRIANGLES) {
                parts.add(part);
                if (levelRegions != null) {
                    levelRegions.add(partRegions);
                }
                continue;
            }
            SkinnedSimplifier.Mesh reduced =
                    SkinnedSimplifier.simplify(
                            new SkinnedSimplifier.Mesh(
                                    part.vertices(),
                                    part.joints(),
                                    part.weights(),
                                    partRegions,
                                    part.indices()),
                            Math.max(1, Math.round(triangles * share)));
            parts.add(
                    new ImportedCharacter.Part(
                            part.name(),
                            reduced.vertices(),
                            reduced.joints(),
                            reduced.weights(),
                            reduced.indices(),
                            part.material(),
                            part.min(),
                            part.max()));
            if (levelRegions != null) {
                levelRegions.add(reduced.regions());
            }
        }
        return new Level(
                Collections.unmodifiableList(parts),
                levelRegions == null ? null : Collections.unmodifiableList(levelRegions));
    }

    /**
     * Merge a reduced level into the far level.
     *
     * @param character The character, whose full parts are averaged.
     * @param reduced Its parts reduced for the far level.
     * @param look What its parts look like.
     * @return The far level.
     */
    private static Far far(ImportedCharacter character, Level reduced, Look look) {
        final int count = reduced.parts().size();
        int vertices = 0;
        int indices = 0;
        for (ImportedCharacter.Part part : reduced.parts()) {
            vertices += part.vertices().length / FLOATS;
            indices += part.indices().length;
        }
        final float[] mergedVertices = new float[vertices * FLOATS];
        final int[] mergedJoints = new int[vertices * BONES];
        final float[] mergedWeights = new float[vertices * BONES];
        final int[] mergedIndices = new int[indices];
        final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        final ByteBuffer colors = ByteBuffer.allocateDirect(count * TEXEL_BYTES);
        final ByteBuffer looks = ByteBuffer.allocateDirect(count * TEXEL_BYTES);
        final float[] average = new float[TEXEL_BYTES];
        int vertex = 0;
        int index = 0;
        for (int p = 0; p < count; ++p) {
            ImportedCharacter.Part part = reduced.parts().get(p);
            final int partVertices = part.vertices().length / FLOATS;
            System.arraycopy(
                    part.vertices(), 0, mergedVertices, vertex * FLOATS, partVertices * FLOATS);
            System.arraycopy(part.joints(), 0, mergedJoints, vertex * BONES, partVertices * BONES);
            System.arraycopy(
                    part.weights(), 0, mergedWeights, vertex * BONES, partVertices * BONES);
            final float u = (p + 0.5f) / count;
            for (int v = vertex; v < vertex + partVertices; ++v) {
                mergedVertices[v * FLOATS + UV] = u;
                mergedVertices[v * FLOATS + UV + 1] = 0.5f;
            }
            for (int i : part.indices()) {
                mergedIndices[index++] = vertex + i;
            }
            vertex += partVertices;
            min.min(part.min());
            max.max(part.max());

            averageLook(character.parts().get(p), p, look, average);
            for (int c = 0; c < 3; ++c) {
                colors.put((byte) Math.round(encode(average[c]) * BYTE_MAX));
            }
            colors.put((byte) BYTE_MAX);
            looks.put((byte) BYTE_MAX);
            looks.put((byte) Math.round(average[3] * BYTE_MAX));
            looks.put((byte) Math.round(metallic(character.parts().get(p), look) * BYTE_MAX));
            looks.put((byte) BYTE_MAX);
        }
        colors.flip();
        looks.flip();
        return new Far(
                new ImportedCharacter.Part(
                        "far",
                        mergedVertices,
                        mergedJoints,
                        mergedWeights,
                        mergedIndices,
                        -1,
                        min,
                        max),
                new ShownCharacter.DecodedImage(colors, count, 1),
                new ShownCharacter.DecodedImage(looks, count, 1));
    }

    /**
     * Average a part's base color, tints applied, in linear light, and its roughness, over its
     * surface: one sample in the middle of each triangle, weighed by its area.
     *
     * @param part The part.
     * @param index The part's index.
     * @param look What the parts look like.
     * @param out Receives red, green, blue and roughness.
     */
    static void averageLook(ImportedCharacter.Part part, int index, Look look, float[] out) {
        final ImportedCharacter.MaterialData material = materialOf(part, look);
        final ShownCharacter.DecodedImage image =
                material == null ? null : imageOf(look, material.image());
        final ShownCharacter.DecodedImage mask =
                material == null ? null : imageOf(look, material.tintMask());
        final ShownCharacter.DecodedImage orm =
                material == null ? null : imageOf(look, material.ormImage());
        final boolean textured = material != null && material.image() >= 0;
        final int slots =
                ShownCharacter.tintSlots(
                        look.channels() == null ? null : look.channels().get(index),
                        mask != null,
                        textured);
        final float[] tintColors = tintColors(index, slots, look);
        final float[] base =
                material == null ? new float[] {1, 1, 1, 1} : material.baseColor().clone();
        final float roughness = material == null ? 1 : material.roughness();
        final float[] v = part.vertices();
        final int[] indices = part.indices();
        final float[] texel = new float[TEXEL_BYTES];
        double red = 0;
        double green = 0;
        double blue = 0;
        double rough = 0;
        double total = 0;
        for (int t = 0; t < indices.length; t += 3) {
            final int a = indices[t] * FLOATS;
            final int b = indices[t + 1] * FLOATS;
            final int c = indices[t + 2] * FLOATS;
            final double area = area(v, a, b, c);
            if (area <= 0) {
                continue;
            }
            final float u = (v[a + UV] + v[b + UV] + v[c + UV]) / 3;
            final float w = (v[a + UV + 1] + v[b + UV + 1] + v[c + UV + 1]) / 3;
            float r;
            float g;
            float bl;
            if (image != null) {
                // A texture stands in for the base color factor, as the scene shader draws it
                sample(image, u, w, texel);
                r = decode(texel[0]);
                g = decode(texel[1]);
                bl = decode(texel[2]);
            } else {
                r = base[0];
                g = base[1];
                bl = base[2];
            }
            if (slots != SkinnedPart.NO_TINT) {
                if (mask != null) {
                    sample(mask, u, w, texel);
                } else {
                    texel[0] = 1;
                    texel[1] = 0;
                    texel[2] = 0;
                    texel[3] = 0;
                }
                for (int channel = 0; channel < SkinnedPart.CHANNELS; ++channel) {
                    final float share = texel[channel];
                    r *= 1 + (tintColors[channel * 3] - 1) * share;
                    g *= 1 + (tintColors[channel * 3 + 1] - 1) * share;
                    bl *= 1 + (tintColors[channel * 3 + 2] - 1) * share;
                }
            }
            float surfaceRoughness = roughness;
            if (orm != null) {
                sample(orm, u, w, texel);
                surfaceRoughness = texel[1];
            }
            red += area * r;
            green += area * g;
            blue += area * bl;
            rough += area * surfaceRoughness;
            total += area;
        }
        if (total <= 0) {
            out[0] = base[0];
            out[1] = base[1];
            out[2] = base[2];
            out[3] = roughness;
            return;
        }
        out[0] = (float) (red / total);
        out[1] = (float) (green / total);
        out[2] = (float) (blue / total);
        out[3] = (float) (rough / total);
    }

    /**
     * A part's metalness: its material's, or its packed texture's average where it has one.
     *
     * @param part The part.
     * @param look What the parts look like.
     * @return The metalness, 0 to 1.
     */
    private static float metallic(ImportedCharacter.Part part, Look look) {
        final ImportedCharacter.MaterialData material = materialOf(part, look);
        if (material == null) {
            return 0;
        }
        final ShownCharacter.DecodedImage orm = imageOf(look, material.ormImage());
        if (orm == null) {
            return material.metallic();
        }
        final float[] v = part.vertices();
        final int[] indices = part.indices();
        final float[] texel = new float[TEXEL_BYTES];
        double sum = 0;
        double total = 0;
        for (int t = 0; t < indices.length; t += 3) {
            final int a = indices[t] * FLOATS;
            final int b = indices[t + 1] * FLOATS;
            final int c = indices[t + 2] * FLOATS;
            final double area = area(v, a, b, c);
            sample(
                    orm,
                    (v[a + UV] + v[b + UV] + v[c + UV]) / 3,
                    (v[a + UV + 1] + v[b + UV + 1] + v[c + UV + 1]) / 3,
                    texel);
            sum += area * texel[2];
            total += area;
        }
        return total > 0 ? (float) (sum / total) : material.metallic();
    }

    /**
     * A part's material.
     *
     * @param part The part.
     * @param look What the parts look like.
     * @return The material, or null for none.
     */
    private static ImportedCharacter.MaterialData materialOf(
            ImportedCharacter.Part part, Look look) {
        final int m = part.material();
        return m >= 0 && m < look.materials().size() ? look.materials().get(m) : null;
    }

    /**
     * A decoded image.
     *
     * @param look What the parts look like.
     * @param index The image's index, or -1.
     * @return The image, or null for none.
     */
    private static ShownCharacter.DecodedImage imageOf(Look look, int index) {
        return index >= 0 && index < look.images().size() ? look.images().get(index) : null;
    }

    /**
     * Each tint mask channel's color in linear light, as the skinned shaders pick them: the slot's
     * tint where it is set, else the channel's fallback; white for a channel with no slot.
     *
     * @param index The part's index.
     * @param slots The part's packed slots.
     * @param look What the parts look like.
     * @return Three floats per channel.
     */
    private static float[] tintColors(int index, int slots, Look look) {
        final float[] colors = new float[SkinnedPart.CHANNELS * 3];
        final int[] fallbacks = look.fallbacks() == null ? null : look.fallbacks().get(index);
        for (int c = 0; c < SkinnedPart.CHANNELS; ++c) {
            final int slot = (slots >>> (BYTE_BITS * c)) & BYTE_MAX;
            if (slots == SkinnedPart.NO_TINT || slot == NO_SLOT) {
                colors[c * 3] = 1;
                colors[c * 3 + 1] = 1;
                colors[c * 3 + 2] = 1;
                continue;
            }
            if (slot * 3 + 2 < look.tints().length && !Float.isNaN(look.tints()[slot * 3])) {
                for (int k = 0; k < 3; ++k) {
                    colors[c * 3 + k] = decode(look.tints()[slot * 3 + k]);
                }
            } else {
                final int packed = fallbacks == null ? SkinnedPart.WHITE : fallbacks[c];
                for (int k = 0; k < 3; ++k) {
                    colors[c * 3 + k] =
                            decode(((packed >>> (BYTE_BITS * k)) & BYTE_MAX) / (float) BYTE_MAX);
                }
            }
        }
        return colors;
    }

    /**
     * Read the nearest texel, tiling.
     *
     * @param image The image.
     * @param u The u texture coordinate.
     * @param v The v texture coordinate.
     * @param out Receives its four channels, 0 to 1.
     */
    private static void sample(ShownCharacter.DecodedImage image, float u, float v, float[] out) {
        final int x = Math.floorMod((int) Math.floor(u * image.width()), image.width());
        final int y = Math.floorMod((int) Math.floor(v * image.height()), image.height());
        final int at = (y * image.width() + x) * TEXEL_BYTES;
        final ByteBuffer pixels = image.pixels();
        for (int c = 0; c < TEXEL_BYTES; ++c) {
            out[c] = (pixels.get(at + c) & BYTE_MAX) / (float) BYTE_MAX;
        }
    }

    /**
     * A triangle's area.
     *
     * @param v The vertices.
     * @param a The first corner's first float.
     * @param b The second's.
     * @param c The third's.
     * @return The area.
     */
    private static double area(float[] v, int a, int b, int c) {
        final double ex = v[b] - v[a];
        final double ey = v[b + 1] - v[a + 1];
        final double ez = v[b + 2] - v[a + 2];
        final double fx = v[c] - v[a];
        final double fy = v[c + 1] - v[a + 1];
        final double fz = v[c + 2] - v[a + 2];
        final double x = ey * fz - ez * fy;
        final double y = ez * fx - ex * fz;
        final double z = ex * fy - ey * fx;
        return 0.5 * Math.sqrt(x * x + y * y + z * z);
    }

    /**
     * Decode an sRGB value to linear.
     *
     * @param encoded The value, 0 to 1.
     * @return The linear value.
     */
    private static float decode(float encoded) {
        return encoded <= 0.040_45f
                ? encoded / 12.92f
                : (float) Math.pow((encoded + 0.055) / 1.055, 2.4);
    }

    /**
     * Encode a linear value with the sRGB curve.
     *
     * @param linear The value, 0 to 1.
     * @return The encoded value, clamped to 0 to 1.
     */
    private static float encode(float linear) {
        final float clamped = Math.clamp(linear, 0, 1);
        return clamped <= 0.003_130_8f
                ? clamped * 12.92f
                : (float) (1.055 * Math.pow(clamped, 1 / 2.4) - 0.055);
    }

    /**
     * Pick the level to draw a character at.
     *
     * @param current The level it is drawn at now, 0 for full detail.
     * @param size How much of the view's height its bounds' sphere spans, or NaN if unknown.
     * @param levels How many levels past full detail it has.
     * @return The level, 0 for full detail up to {@code levels}.
     */
    static int choose(int current, float size, int levels) {
        if (FORCED >= 0) {
            return Math.min(FORCED, levels);
        }
        if (Float.isNaN(size) || levels == 0) {
            return 0;
        }
        int level = 0;
        while (level < levels && level < SIZES.length) {
            // Staying at a coarser level until it is clearly past the line
            final float line = level < current ? SIZES[level] * MARGIN : SIZES[level];
            if (size >= line) {
                break;
            }
            ++level;
        }
        return level;
    }
}
