package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.graphics.lod.SkinnedSimplifier;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A built character's reduced levels of detail: each part simplified to a share of its triangles,
 * once per built look, after what its worn parts hide is dropped and layers are pushed out, so the
 * levels are of what is actually drawn. A character is drawn at the level its size on screen calls
 * for (see {@link #choose}), and all of a level's parts swap together.
 *
 * @author Ches Burks
 */
public final class CharacterLevels {
    /** The share of each part's triangles each reduced level keeps, finest first. */
    static final float[] SHARES = {0.4f, 0.15f};

    /**
     * How much of the view's height a character's bounds' sphere spans, below which each reduced
     * level is drawn: about 180 and 70 pixels tall at 1080 lines.
     */
    static final float[] SIZES = {0.1f, 0.04f};

    /**
     * How far past a level's size a character must grow before the finer level comes back, so one
     * on the line doesn't flicker between them.
     */
    static final float MARGIN = 1.2f;

    /** Parts with fewer triangles than this aren't reduced: there is little to take. */
    static final int MIN_TRIANGLES = 64;

    /**
     * The system property that draws every character at one level, for checking how the levels look
     * up close: 0 for full detail, 1 for the first reduced level and so on.
     */
    public static final String FORCED_LEVEL = "ikala.characters.level";

    /** The level every character is drawn at, from {@link #FORCED_LEVEL}, or -1 to choose. */
    private static final int FORCED = Integer.getInteger(FORCED_LEVEL, -1);

    /**
     * One reduced level's meshes.
     *
     * @param parts Each part's mesh at this level, by the part's index; the full part where it
     *     isn't reduced.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     */
    public record Level(@NonNull List<ImportedCharacter.Part> parts, List<int[]> regions) {}

    private CharacterLevels() {}

    /**
     * Make a character's reduced levels.
     *
     * @param character The character, as built.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     * @return The levels, finest first, {@link #SHARES} long.
     */
    public static List<Level> make(@NonNull ImportedCharacter character, List<int[]> regions) {
        List<Level> levels = new ArrayList<>(SHARES.length);
        for (float share : SHARES) {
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
            levels.add(
                    new Level(
                            Collections.unmodifiableList(parts),
                            levelRegions == null
                                    ? null
                                    : Collections.unmodifiableList(levelRegions)));
        }
        return Collections.unmodifiableList(levels);
    }

    /**
     * Pick the level to draw a character at.
     *
     * @param current The level it is drawn at now, 0 for full detail.
     * @param size How much of the view's height its bounds' sphere spans, or NaN if unknown.
     * @param levels How many reduced levels it has.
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
