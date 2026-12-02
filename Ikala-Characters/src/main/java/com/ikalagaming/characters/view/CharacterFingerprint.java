package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Proportions;
import com.ikalagaming.characters.pose.Skeleton;

import lombok.NonNull;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * A description of what a shown character draws, at rest in its own space, that two ways of
 * building the same design can be compared by: the character editor's, which builds every part it
 * offers and shows some, and a game's, which builds only the worn parts. So it doesn't depend on
 * the order of parts, how they were split, or where the character stands.
 *
 * <p>It covers each visible triangle (where it is, to a tenth of a millimeter, its material, tint
 * slots, fallback colors and whether it takes the decal), the tint colors, the decal, the
 * proportions and the held items. Hidden regions only take their triangles out.
 *
 * @author Ches Burks
 */
public final class CharacterFingerprint {
    /** Scale for rounding positions to a tenth of a millimeter. */
    private static final double POSITION_SCALE = 1e4;

    /** Scale for rounding other numbers. */
    private static final double NUMBER_SCALE = 1e4;

    /** Floats per vertex. */
    private static final int STRIDE = 14;

    /** The region of vertices that are never hidden. */
    private static final int NO_REGION = 255;

    /** Bits in a hidden region mask. */
    private static final int MAX_REGIONS = 64;

    /** Hex digits kept of each hash. */
    private static final int HASH_DIGITS = 16;

    /** Separates the description's sections. */
    private static final String SEPARATOR = " | ";

    /** Not made. */
    private CharacterFingerprint() {}

    /**
     * What a shown character draws.
     *
     * @param character The character, for its materials.
     * @param parts Each part's mesh as drawn now, pushed out if it was.
     * @param shown Which parts are shown.
     * @param regions Each part's mask region per vertex, or null for none.
     * @param hidden The hidden regions, one bit each.
     * @param slots Each part's packed tint slots.
     * @param fallbacks Each part's fallback colors.
     * @param decals Whether each part takes the decal; parts past the end don't.
     * @param tints The tint colors as last set, or null if never set.
     * @param decal The decal as last set, described, or "none".
     * @param skeleton The skeleton, for the proportions.
     * @param proportions The proportions, or null for none set.
     * @param held The held items, described.
     * @param fx The placed effects, described; see {@link CharacterFx#describe}.
     * @return The description, one line.
     */
    public static String of(
            @NonNull ImportedCharacter character,
            @NonNull List<ImportedCharacter.Part> parts,
            @NonNull Collection<Integer> shown,
            List<int[]> regions,
            long hidden,
            @NonNull List<Integer> slots,
            @NonNull List<int[]> fallbacks,
            boolean @NonNull [] decals,
            float[] tints,
            @NonNull String decal,
            @NonNull Skeleton skeleton,
            Proportions proportions,
            @NonNull List<String> held,
            @NonNull List<String> fx) {
        List<String> triangles = new ArrayList<>();
        Map<String, Integer> byMaterial = new TreeMap<>();
        for (int index : shown) {
            ImportedCharacter.Part part = parts.get(index);
            int[] region = regions == null ? null : regions.get(index);
            String material = material(character, part.material());
            String look =
                    material
                            + String.format(Locale.ROOT, "|%08x|", slots.get(index))
                            + hex(fallbacks.get(index))
                            + (index < decals.length && decals[index] ? "|decal" : "");
            float[] v = part.vertices();
            int[] indices = part.indices();
            for (int t = 0; t + 2 < indices.length; t += 3) {
                if (region != null && isHidden(region[indices[t]], hidden)) {
                    continue;
                }
                int a = indices[t] * STRIDE;
                int b = indices[t + 1] * STRIDE;
                int c = indices[t + 2] * STRIDE;
                triangles.add(
                        round((v[a] + v[b] + v[c]) / 3, POSITION_SCALE)
                                + " "
                                + round((v[a + 1] + v[b + 1] + v[c + 1]) / 3, POSITION_SCALE)
                                + " "
                                + round((v[a + 2] + v[b + 2] + v[c + 2]) / 3, POSITION_SCALE)
                                + " "
                                + look);
                byMaterial.merge(material, 1, Integer::sum);
            }
        }
        triangles.sort(null);
        return "triangles "
                + triangles.size()
                + " "
                + hash(triangles)
                + SEPARATOR
                + "materials "
                + byMaterial
                + SEPARATOR
                + "tints "
                + numbers(tints)
                + SEPARATOR
                + "decal "
                + decal
                + SEPARATOR
                + "proportions "
                + proportions(skeleton, proportions)
                + SEPARATOR
                + "held "
                + held
                + SEPARATOR
                + "fx "
                + fx;
    }

    /**
     * Whether a region is hidden.
     *
     * @param region The region.
     * @param hidden The hidden regions, one bit each.
     * @return True if so.
     */
    private static boolean isHidden(int region, long hidden) {
        return region != NO_REGION
                && region >= 0
                && region < MAX_REGIONS
                && ((hidden >>> region) & 1) != 0;
    }

    /**
     * A material, by name and base color.
     *
     * @param character The character.
     * @param index The material's index, or -1.
     * @return The description.
     */
    private static String material(ImportedCharacter character, int index) {
        if (index < 0 || index >= character.materials().size()) {
            return "none";
        }
        ImportedCharacter.MaterialData data = character.materials().get(index);
        return data.name() + numbers(data.baseColor());
    }

    /**
     * The proportions, as a hash of every bone's scales.
     *
     * @param skeleton The skeleton.
     * @param proportions The proportions, or null.
     * @return The hash, or "none".
     */
    private static String proportions(Skeleton skeleton, Proportions proportions) {
        if (proportions == null) {
            return "none";
        }
        List<String> bones = new ArrayList<>();
        for (int b = 0; b < skeleton.size(); ++b) {
            bones.add(
                    skeleton.name(b)
                            + numbers(
                                    new float[] {
                                        proportions.translationScale(b),
                                        proportions.length(b),
                                        proportions.shape(b, 0),
                                        proportions.shape(b, 1),
                                        proportions.shape(b, 2)
                                    }));
        }
        return hash(bones);
    }

    /**
     * Describe a decal, as it is set.
     *
     * @param art The art, or null for none.
     * @param restToBox Its box, or null.
     * @param slotA The first color's slot.
     * @param slotB The second color's slot.
     * @param fallbackA The first fallback color.
     * @param fallbackB The second fallback color.
     * @return The description.
     */
    public static String decal(
            ImportedCharacter.ImageData art,
            Matrix4fc restToBox,
            int slotA,
            int slotB,
            int fallbackA,
            int fallbackB) {
        if (art == null || restToBox == null) {
            return "none";
        }
        float[] box = new float[16];
        restToBox.get(box);
        return hash(List.of(HexFormat.of().formatHex(sha(art.bytes()))))
                + numbers(box)
                + String.format(
                        Locale.ROOT, " %d %d %08x %08x", slotA, slotB, fallbackA, fallbackB);
    }

    /**
     * Describe a held item.
     *
     * @param held The held mesh.
     * @return The description.
     */
    public static String held(ShownCharacter.@NonNull HeldMesh held) {
        ImportedCharacter.Part part = held.source().parts().get(held.part());
        float[] attach = new float[16];
        held.attach().get(attach);
        return part.name()
                + " "
                + part.indices().length / 3
                + " on "
                + held.bone()
                + numbers(attach);
    }

    /**
     * A vector rounded, in brackets.
     *
     * @param vector The vector, or null.
     * @return The text, "unset" for null.
     */
    static String vector(Vector3fc vector) {
        return vector == null ? "unset" : numbers(new float[] {vector.x(), vector.y(), vector.z()});
    }

    /**
     * Numbers rounded, in brackets.
     *
     * @param values The numbers, or null.
     * @return The text.
     */
    private static String numbers(float[] values) {
        if (values == null) {
            return "unset";
        }
        StringBuilder text = new StringBuilder("[");
        for (int i = 0; i < values.length; ++i) {
            if (i > 0) {
                text.append(' ');
            }
            text.append(round(values[i], NUMBER_SCALE));
        }
        return text.append(']').toString();
    }

    /**
     * Packed colors in hex.
     *
     * @param values The colors.
     * @return The text.
     */
    private static String hex(int[] values) {
        StringBuilder text = new StringBuilder();
        for (int value : values) {
            text.append(String.format(Locale.ROOT, "%08x", value));
        }
        return text.toString();
    }

    /**
     * A number rounded to a step, as a whole number of steps.
     *
     * @param value The number.
     * @param scale Steps per unit.
     * @return The steps.
     */
    private static long round(double value, double scale) {
        return Math.round(value * scale);
    }

    /**
     * A short hash of lines.
     *
     * @param lines The lines.
     * @return The hash's first {@value #HASH_DIGITS} hex digits.
     */
    private static String hash(List<String> lines) {
        return HexFormat.of()
                .formatHex(sha(String.join("\n", lines).getBytes(StandardCharsets.UTF_8)))
                .substring(0, HASH_DIGITS);
    }

    /**
     * The SHA-256 of some bytes.
     *
     * @param bytes The bytes.
     * @return The digest.
     */
    private static byte[] sha(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is missing", e);
        }
    }
}
