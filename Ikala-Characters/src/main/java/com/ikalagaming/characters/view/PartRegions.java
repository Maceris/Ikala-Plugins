package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which parts of an imported character's body the wearable parts cover, so the body under them can
 * be hidden instead of poking through, until parts come from definitions with authored regions.
 *
 * <p>Parts in slots that are never empty, like the body, feet and hands, are the base. Wearable
 * parts are those in slots that can be empty. A base triangle is covered by a wearable part when
 * the part hides it from every side: its surface lies just outside all of the triangle, found by
 * casting short rays out from its middle and near its corners, and no ray from any of its corners,
 * over a cone of directions round its normal, gets out without hitting the part. So what shows
 * through an opening, like a wrist inside a loose cuff seen at an angle, stays, while what is deep
 * inside, like the upper arm in a sleeve, is hidden and can't poke through as the body moves. Only
 * the one covering counts: a gap two coverings close between them, like a glove under a cuff, stays
 * shown. Triangles covered by the same wearable parts share a mask region, and each wearable part
 * hides the regions it covers, so what a garment leaves open, like the chest in a jacket's open
 * front or the body under a hole, stays shown, while hiding whole regions of the body by bone hid
 * those too. There can be only {@link #MAX_REGIONS} regions: past that, the smallest are merged
 * into ones covered by fewer of the same parts, which hide less, never more, and triangles nothing
 * covers are never hidden. Regions are per triangle, so base vertices on the border between regions
 * are split.
 *
 * <p>Given the order wearable parts stack in, wearable parts are hidden the same way where ones
 * stacked over them cover them, like a shirt under a jacket, so nothing under a layer can poke
 * through it, however close the two lie, while the shirt in the jacket's open front stays.
 *
 * @param character The character, with hidden parts' vertices split along region borders.
 * @param regions Each part's region per vertex, or null for parts that are never hidden.
 * @param hides The regions each part hides when worn, one bit per region.
 * @author Ches Burks
 */
public record PartRegions(
        @NonNull ImportedCharacter character,
        @NonNull List<int[]> regions,
        long @NonNull [] hides) {
    /** The most mask regions there can be. */
    static final int MAX_REGIONS = 64;

    /** The region for triangles that are never hidden. */
    static final int NEVER_HIDDEN = 255;

    // The constants below, and how they are used, are copied in partgen's pose test
    // (tools/partgen/blender/weight_layer.py, HIDE_INSIDE and after), which counts holes where a
    // posed garment leaves hidden skin: keep the two the same

    /**
     * How far each corner ray starts from its corner toward the triangle's middle, as a share of
     * the way, so rays along a triangle's edge don't graze a garment's edge.
     */
    static final float CORNER_INSET = 0.15f;

    /** How far inside the body a covering surface may be, in meters. */
    static final float INSIDE = 0.04f;

    /** How far outside the body a covering surface may be, in meters. */
    static final float REACH = 0.12f;

    /**
     * How far inside the body a ray looking for an opening starts, in meters: just under the skin,
     * so a ray at a shallow angle doesn't run under the skin out past a garment's edge.
     */
    static final float LOOK_INSIDE = 0.005f;

    /**
     * The widest angle from the skin's normal that rays look for an opening at, in degrees. Rays
     * along the skin itself would slip out between any garment and the body.
     */
    static final float LOOK_ANGLE = 70;

    /** How many directions rays look for an opening in, spread over the cone. */
    static final int LOOK_RAYS = 32;

    /**
     * How many rays must get out for a point to count as seen: a real opening lets several out,
     * while a crack or a small hole in a generated garment's mesh lets one through by chance.
     */
    static final int SEEN_RAYS = 3;

    /**
     * The rays looking for an opening, round +Z, spread evenly over {@link #LOOK_ANGLE}'s cone, the
     * most slanted first since they get out most often. Each is as long as it takes to get further
     * from the skin than a covering can be ({@link #REACH}), so one that hasn't hit the covering by
     * its end has gone past the covering's edge.
     */
    private static final float[] LOOKS = looks();

    /** The size of the grid cells covering triangles are sorted into, in meters. */
    static final float CELL = 0.03f;

    /** Floats per vertex. */
    private static final int STRIDE = 14;

    /** Weights per vertex. */
    private static final int INFLUENCES = 4;

    /**
     * Work out the regions for a character.
     *
     * @param character The character.
     * @param slots Its parts sorted into slots.
     * @return The regions.
     */
    public static PartRegions of(@NonNull ImportedCharacter character, @NonNull PartSlots slots) {
        List<ImportedCharacter.Part> parts = character.parts();
        boolean[] base = new boolean[parts.size()];
        boolean[] wearable = new boolean[parts.size()];
        for (PartSlots.Slot slot : slots.slots()) {
            for (List<Integer> option : slot.options()) {
                for (int part : option) {
                    base[part] = !slot.optional();
                    wearable[part] = slot.optional();
                }
            }
        }
        return of(character, base, wearable);
    }

    /**
     * Work out the regions for a character whose parts say what they are, like parts from
     * definitions: body parts are the base, layers are worn over it.
     *
     * @param character The character.
     * @param base Whether each part is part of the body, which wearable parts hide.
     * @param wearable Whether each part is worn over the body.
     * @return The regions.
     */
    public static PartRegions of(
            @NonNull ImportedCharacter character,
            boolean @NonNull [] base,
            boolean @NonNull [] wearable) {
        return of(character, base, wearable, null);
    }

    /**
     * Work out the regions for a character whose parts say what they are and how wearable parts
     * stack: body parts are the base, layers are worn over it, and a layer also hides what it
     * covers of the layers stacked under it.
     *
     * @param character The character.
     * @param base Whether each part is part of the body, which wearable parts hide.
     * @param wearable Whether each part is worn over the body.
     * @param order Where each wearable part stacks, higher over lower; null for wearable parts
     *     never hiding each other.
     * @return The regions.
     */
    public static PartRegions of(
            @NonNull ImportedCharacter character,
            boolean @NonNull [] base,
            boolean @NonNull [] wearable,
            int[] order) {
        return of(character, base, wearable, order, null);
    }

    /**
     * Work out the regions for a character as {@link #of(ImportedCharacter, boolean[], boolean[],
     * int[])} does, with some triangles never hidden whatever covers them, like a digitigrade lower
     * leg's, which clothing over the rest of the body leaves off (see {@link UnclothedSlots}).
     *
     * @param character The character.
     * @param base Whether each part is part of the body, which wearable parts hide.
     * @param wearable Whether each part is worn over the body.
     * @param order Where each wearable part stacks, higher over lower; null for wearable parts
     *     never hiding each other.
     * @param uncovered For each part, whether each of its triangles is never hidden; null, or null
     *     for a part, for none.
     * @return The regions.
     */
    public static PartRegions of(
            @NonNull ImportedCharacter character,
            boolean @NonNull [] base,
            boolean @NonNull [] wearable,
            int[] order,
            boolean[][] uncovered) {
        List<ImportedCharacter.Part> parts = character.parts();

        // Which wearable parts cover each triangle that can be hidden, and how much area each
        // such set covers
        List<BitSet[]> coverings = new ArrayList<>();
        Map<BitSet, Float> areas = new LinkedHashMap<>();
        for (int p = 0; p < parts.size(); ++p) {
            boolean hideable = base[p] || order != null && wearable[p];
            coverings.add(hideable ? new BitSet[parts.get(p).indices().length / 3] : null);
        }
        for (int w = 0; w < parts.size(); ++w) {
            if (!wearable[w]) {
                continue;
            }
            TriangleGrid grid = new TriangleGrid(parts.get(w));
            for (int p = 0; p < parts.size(); ++p) {
                if (p == w) {
                    // A body part that is also worn, like a knee boot, doesn't cover itself
                    continue;
                }
                // A body part that is also worn, like a knee boot, is under only what stacks
                // above it, so pants it tucks in don't hide its shaft
                boolean worn = order != null && wearable[p];
                boolean under = worn ? order[w] > order[p] : base[p];
                if (under && coverings.get(p) != null) {
                    cover(parts.get(p), coverings.get(p), w, grid);
                }
            }
        }
        for (int p = 0; p < parts.size(); ++p) {
            BitSet[] byTriangle = coverings.get(p);
            if (byTriangle == null) {
                continue;
            }
            boolean[] bare = uncovered == null ? null : uncovered[p];
            for (int t = 0; t < byTriangle.length; ++t) {
                if (byTriangle[t] == null || bare != null && bare[t]) {
                    byTriangle[t] = new BitSet();
                }
                areas.merge(byTriangle[t], area(parts.get(p), t), Float::sum);
            }
        }
        Map<BitSet, BitSet> merged = merge(areas);

        // Regions by the set of parts covering them, in the order they come
        Map<BitSet, Integer> setRegions = new LinkedHashMap<>();
        long[] hides = new long[parts.size()];
        for (BitSet covering : areas.keySet()) {
            if (covering.isEmpty() || merged.containsKey(covering)) {
                continue;
            }
            int region = setRegions.size();
            setRegions.put(covering, region);
            for (int w = covering.nextSetBit(0); w >= 0; w = covering.nextSetBit(w + 1)) {
                hides[w] |= 1L << region;
            }
        }

        List<ImportedCharacter.Part> split = new ArrayList<>(parts);
        List<int[]> regions = new ArrayList<>();
        for (int p = 0; p < parts.size(); ++p) {
            BitSet[] coveredBy = coverings.get(p);
            if (coveredBy == null) {
                regions.add(null);
                continue;
            }
            int[] byTriangle = new int[coveredBy.length];
            for (int t = 0; t < byTriangle.length; ++t) {
                BitSet covering = merged.getOrDefault(coveredBy[t], coveredBy[t]);
                byTriangle[t] = setRegions.getOrDefault(covering, NEVER_HIDDEN);
            }
            Split result = split(parts.get(p), byTriangle);
            split.set(p, result.part());
            regions.add(result.regions());
        }
        ImportedCharacter moved =
                new ImportedCharacter(
                        character.name(),
                        character.rig(),
                        character.rest(),
                        split,
                        character.clips(),
                        character.materials(),
                        character.images());
        return new PartRegions(moved, regions, hides);
    }

    /**
     * The regions to hide while some parts are worn.
     *
     * @param worn The indices of the worn parts.
     * @return One bit per region, set to hide it.
     */
    public long hidden(@NonNull Collection<Integer> worn) {
        long mask = 0;
        for (int part : worn) {
            mask |= hides[part];
        }
        return mask;
    }

    /**
     * A character with its hidden triangles taken out; see {@link #withoutHidden}.
     *
     * @param character The character, with only the parts that have triangles left.
     * @param regions Each part's region per vertex, or null for parts that are never hidden.
     * @param kept Each part's index among the parts before.
     */
    public record Trimmed(
            @NonNull ImportedCharacter character,
            @NonNull List<int[]> regions,
            @NonNull List<Integer> kept) {}

    /**
     * Take out the triangles in hidden regions for good, as a game does for a character whose worn
     * parts don't change, so they are never fetched, skinned or set up. Vertices only those
     * triangles used go too, and parts left with none are dropped, so they are never registered at
     * all. Parts that keep triangles are shrunk to bounds round what is left.
     *
     * @param hidden The hidden regions, one bit each; see {@link #hidden}.
     * @return The trimmed character.
     */
    public Trimmed withoutHidden(long hidden) {
        List<ImportedCharacter.Part> parts = character.parts();
        List<ImportedCharacter.Part> keptParts = new ArrayList<>();
        List<int[]> keptRegions = new ArrayList<>();
        List<Integer> kept = new ArrayList<>();
        for (int p = 0; p < parts.size(); ++p) {
            ImportedCharacter.Part part = parts.get(p);
            int[] region = regions.get(p);
            if (region == null || hidden == 0) {
                keptParts.add(part);
                keptRegions.add(region);
                kept.add(p);
                continue;
            }
            int[] indices = part.indices();
            boolean[] shows = new boolean[indices.length / 3];
            int showing = 0;
            for (int t = 0; t < shows.length; ++t) {
                // Each triangle's corners share its region, since vertices were split along
                // region borders
                shows[t] = !isHidden(region[indices[3 * t]], hidden);
                showing += shows[t] ? 1 : 0;
            }
            if (showing == shows.length) {
                keptParts.add(part);
                keptRegions.add(region);
                kept.add(p);
            } else if (showing > 0) {
                Split trimmed = keep(part, region, shows);
                keptParts.add(trimmed.part());
                keptRegions.add(trimmed.regions());
                kept.add(p);
            }
        }
        return new Trimmed(
                new ImportedCharacter(
                        character.name(),
                        character.rig(),
                        character.rest(),
                        keptParts,
                        character.clips(),
                        character.materials(),
                        character.images()),
                keptRegions,
                kept);
    }

    /**
     * Whether a region is hidden.
     *
     * @param region The region.
     * @param hidden The hidden regions, one bit each.
     * @return True if so; never for {@link #NEVER_HIDDEN}.
     */
    static boolean isHidden(int region, long hidden) {
        return region < MAX_REGIONS && (hidden & (1L << region)) != 0;
    }

    /**
     * A part with only some of its triangles, and only the vertices they use, in the order they
     * first come, with bounds round them.
     *
     * @param part The part.
     * @param regions Each of its vertices' region.
     * @param keep Whether to keep each triangle.
     * @return The part and its vertices' regions.
     */
    private static Split keep(ImportedCharacter.Part part, int[] regions, boolean[] keep) {
        int[] indices = part.indices();
        int[] newIndex = new int[part.vertices().length / STRIDE];
        Arrays.fill(newIndex, -1);
        List<Integer> sources = new ArrayList<>();
        int kept = 0;
        for (boolean k : keep) {
            kept += k ? 1 : 0;
        }
        int[] newIndices = new int[kept * 3];
        int at = 0;
        for (int t = 0; t < keep.length; ++t) {
            if (!keep[t]) {
                continue;
            }
            for (int corner = 0; corner < 3; ++corner) {
                int vertex = indices[3 * t + corner];
                if (newIndex[vertex] < 0) {
                    newIndex[vertex] = sources.size();
                    sources.add(vertex);
                }
                newIndices[at++] = newIndex[vertex];
            }
        }
        int count = sources.size();
        float[] vertices = new float[count * STRIDE];
        int[] joints = new int[count * INFLUENCES];
        float[] weights = new float[count * INFLUENCES];
        int[] keptRegions = new int[count];
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f position = new Vector3f();
        for (int v = 0; v < count; ++v) {
            int from = sources.get(v);
            System.arraycopy(part.vertices(), from * STRIDE, vertices, v * STRIDE, STRIDE);
            System.arraycopy(part.joints(), from * INFLUENCES, joints, v * INFLUENCES, INFLUENCES);
            System.arraycopy(
                    part.weights(), from * INFLUENCES, weights, v * INFLUENCES, INFLUENCES);
            keptRegions[v] = regions[from];
            position.set(vertices[v * STRIDE], vertices[v * STRIDE + 1], vertices[v * STRIDE + 2]);
            min.min(position);
            max.max(position);
        }
        Map<String, float[]> targets = new LinkedHashMap<>();
        part.formTargets()
                .forEach(
                        (slot, deltas) -> {
                            float[] copied = new float[count * 3];
                            for (int v = 0; v < count; ++v) {
                                System.arraycopy(deltas, sources.get(v) * 3, copied, v * 3, 3);
                            }
                            targets.put(slot, copied);
                        });
        return new Split(
                new ImportedCharacter.Part(
                        part.name(),
                        vertices,
                        joints,
                        weights,
                        newIndices,
                        part.material(),
                        min,
                        max,
                        targets),
                keptRegions);
    }

    /**
     * Merge the least area's sets of covering parts into others until there are few enough to give
     * each a region. A set merges into the biggest set among the rest that holds only parts it
     * holds too, so its triangles hide while fewer parts are worn, never more, or into the empty
     * set, never hidden.
     *
     * @param areas The area each set of covering parts covers.
     * @return What each merged set merged into.
     */
    static Map<BitSet, BitSet> merge(Map<BitSet, Float> areas) {
        Map<BitSet, Float> left = new LinkedHashMap<>();
        areas.forEach(
                (covering, area) -> {
                    if (!covering.isEmpty()) {
                        left.put(covering, area);
                    }
                });
        Map<BitSet, BitSet> into = new HashMap<>();
        while (left.size() > MAX_REGIONS) {
            BitSet smallest = null;
            for (Map.Entry<BitSet, Float> entry : left.entrySet()) {
                if (smallest == null || entry.getValue() < left.get(smallest)) {
                    smallest = entry.getKey();
                }
            }
            float area = left.remove(smallest);
            BitSet best = new BitSet();
            for (BitSet other : left.keySet()) {
                BitSet outside = (BitSet) other.clone();
                outside.andNot(smallest);
                boolean bigger =
                        other.cardinality() > best.cardinality()
                                || other.cardinality() == best.cardinality()
                                        && !best.isEmpty()
                                        && left.get(other) > left.get(best);
                if (outside.isEmpty() && bigger) {
                    best = other;
                }
            }
            into.put(smallest, best);
            if (!best.isEmpty()) {
                left.merge(best, area, Float::sum);
            }
        }
        Map<BitSet, BitSet> resolved = new HashMap<>();
        for (BitSet covering : into.keySet()) {
            BitSet to = into.get(covering);
            while (into.containsKey(to)) {
                to = into.get(to);
            }
            resolved.put(covering, to);
        }
        return resolved;
    }

    /**
     * A triangle's area.
     *
     * @param part The part.
     * @param triangle The triangle's position.
     * @return Its area.
     */
    private static float area(ImportedCharacter.Part part, int triangle) {
        Vector3f a = new Vector3f();
        Vector3f b = new Vector3f();
        Vector3f c = new Vector3f();
        corner(part, triangle, 0, a);
        corner(part, triangle, 1, b);
        corner(part, triangle, 2, c);
        return b.sub(a).cross(c.sub(a)).length() / 2;
    }

    /**
     * A part with its vertices split so each triangle's corners share its region.
     *
     * @param part The part.
     * @param regions Each vertex's region.
     */
    private record Split(ImportedCharacter.Part part, int[] regions) {}

    /**
     * Split a part's vertices along region borders.
     *
     * @param part The part.
     * @param byTriangle Each triangle's region.
     * @return The split part and its vertices' regions.
     */
    private static Split split(ImportedCharacter.Part part, int[] byTriangle) {
        int[] indices = part.indices();
        int vertexCount = part.vertices().length / STRIDE;
        // A vertex's copy for each region it is used in
        Map<Long, Integer> copies = new HashMap<>();
        List<Integer> sources = new ArrayList<>();
        List<Integer> sourceRegions = new ArrayList<>();
        int[] newIndices = new int[indices.length];
        for (int i = 0; i < indices.length; ++i) {
            int vertex = indices[i];
            int region = byTriangle[i / 3];
            long key = (long) region * vertexCount + vertex;
            newIndices[i] =
                    copies.computeIfAbsent(
                            key,
                            k -> {
                                int copy = sources.size();
                                sources.add(vertex);
                                sourceRegions.add(region);
                                return copy;
                            });
        }
        int count = sources.size();
        float[] vertices = new float[count * STRIDE];
        int[] joints = new int[count * INFLUENCES];
        float[] weights = new float[count * INFLUENCES];
        int[] regions = new int[count];
        for (int v = 0; v < count; ++v) {
            int from = sources.get(v);
            System.arraycopy(part.vertices(), from * STRIDE, vertices, v * STRIDE, STRIDE);
            System.arraycopy(part.joints(), from * INFLUENCES, joints, v * INFLUENCES, INFLUENCES);
            System.arraycopy(
                    part.weights(), from * INFLUENCES, weights, v * INFLUENCES, INFLUENCES);
            regions[v] = sourceRegions.get(v);
        }
        Map<String, float[]> targets = new LinkedHashMap<>();
        part.formTargets()
                .forEach(
                        (slot, deltas) -> {
                            float[] copied = new float[count * 3];
                            for (int v = 0; v < count; ++v) {
                                System.arraycopy(deltas, sources.get(v) * 3, copied, v * 3, 3);
                            }
                            targets.put(slot, copied);
                        });
        return new Split(
                new ImportedCharacter.Part(
                        part.name(),
                        vertices,
                        joints,
                        weights,
                        newIndices,
                        part.material(),
                        part.min(),
                        part.max(),
                        targets),
                regions);
    }

    /**
     * Mark the base triangles a wearable part covers: the part's surface lies just outside the
     * triangle's middle and each of its corners, inset a little (see {@link #CORNER_INSET}), and
     * its middle can't be seen through an opening in it (see {@link #hidden}). The middle rather
     * than the corners: a coarse mesh's long triangles, like a forearm's from elbow to wrist, have
     * a corner by the cuff, though most of each is deep in the sleeve.
     *
     * @param part A base part.
     * @param coveredBy The wearable parts covering each of its triangles, added to.
     * @param wearable The wearable part's index.
     * @param grid The wearable part's triangles.
     */
    private static void cover(
            ImportedCharacter.Part part, BitSet[] coveredBy, int wearable, TriangleGrid grid) {
        Vector3f[] corners = {new Vector3f(), new Vector3f(), new Vector3f()};
        Vector3f normal = new Vector3f();
        Vector3f middle = new Vector3f();
        Vector3f point = new Vector3f();
        Vector3f start = new Vector3f();
        Vector3f end = new Vector3f();
        for (int t = 0; t < coveredBy.length; ++t) {
            for (int k = 0; k < 3; ++k) {
                corner(part, t, k, corners[k]);
            }
            new Vector3f(corners[1])
                    .sub(corners[0])
                    .cross(new Vector3f(corners[2]).sub(corners[0]), normal);
            if (normal.lengthSquared() <= 0) {
                continue;
            }
            normal.normalize();
            corners[0].add(corners[1], middle).add(corners[2]).div(3);
            boolean covered = true;
            // The middle, then each corner
            for (int k = -1; k < 3 && covered; ++k) {
                if (k < 0) {
                    point.set(middle);
                } else {
                    corners[k].lerp(middle, CORNER_INSET, point);
                }
                // From just inside the body to a little way out
                point.fma(-INSIDE, normal, start);
                point.fma(REACH, normal, end);
                covered = grid.hits(start, end);
            }
            // Then its middle can't be seen through an opening
            covered = covered && hidden(middle, normal, grid);
            if (covered) {
                if (coveredBy[t] == null) {
                    coveredBy[t] = new BitSet();
                }
                coveredBy[t].set(wearable);
            }
        }
    }

    /**
     * Whether a wearable part hides a point on the skin from every side: fewer than {@link
     * #SEEN_RAYS} rays from just under the skin there, over {@link #LOOK_ANGLE}'s cone round its
     * normal, get out without hitting the part (see {@link #LOOKS}).
     *
     * @param point The point.
     * @param normal The skin's normal there, of length 1.
     * @param grid The wearable part's triangles.
     * @return True if too few rays get out to see it.
     */
    private static boolean hidden(Vector3f point, Vector3f normal, TriangleGrid grid) {
        // A basis round the normal, to turn the cone's directions with it
        Vector3f side = Math.abs(normal.x) < 0.9f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
        Vector3f across = new Vector3f(normal).cross(side).normalize();
        Vector3f up = new Vector3f(normal).cross(across);
        Vector3f start = new Vector3f(point).fma(-LOOK_INSIDE, normal);
        Vector3f end = new Vector3f();
        int out = 0;
        for (int r = 0; r < LOOK_RAYS; ++r) {
            end.set(start)
                    .fma(LOOKS[r * 3], across)
                    .fma(LOOKS[r * 3 + 1], up)
                    .fma(LOOKS[r * 3 + 2], normal);
            if (!grid.hits(start, end) && ++out >= SEEN_RAYS) {
                return false;
            }
            if (out + LOOK_RAYS - 1 - r < SEEN_RAYS) {
                // Too few rays are left to get out
                return true;
            }
        }
        return true;
    }

    /**
     * Rays spread evenly over a cone round +Z, {@link #LOOK_ANGLE} wide each way, on a spiral so no
     * two bunch up, the most slanted first, each long enough to get {@link #REACH} out from the
     * skin.
     *
     * @return Three floats per ray, {@link #LOOK_RAYS} of them.
     */
    private static float[] looks() {
        float[] directions = new float[LOOK_RAYS * 3];
        double lowest = Math.cos(Math.toRadians(LOOK_ANGLE));
        double golden = Math.PI * (3 - Math.sqrt(5));
        for (int r = 0; r < LOOK_RAYS; ++r) {
            // Even steps in z over the cone's cap are even in area
            double z = lowest + (r + 0.5) / LOOK_RAYS * (1 - lowest);
            double ring = Math.sqrt(1 - z * z);
            double angle = golden * r;
            double length = (REACH + LOOK_INSIDE) / z;
            directions[r * 3] = (float) (length * ring * Math.cos(angle));
            directions[r * 3 + 1] = (float) (length * ring * Math.sin(angle));
            directions[r * 3 + 2] = (float) (length * z);
        }
        return directions;
    }

    /**
     * Read a triangle's corner.
     *
     * @param part The part.
     * @param triangle The triangle's position.
     * @param corner Which corner, 0 to 2.
     * @param out Where to put it.
     */
    private static void corner(
            ImportedCharacter.Part part, int triangle, int corner, Vector3f out) {
        int at = part.indices()[triangle * 3 + corner] * STRIDE;
        float[] v = part.vertices();
        out.set(v[at], v[at + 1], v[at + 2]);
    }

    /** A part's triangles sorted into grid cells, to test short segments against quickly. */
    private static final class TriangleGrid {
        /** The part's corners, three per triangle, nine floats each. */
        private final float[] corners;

        /** The first cell along each axis, of the box the part's triangles fill. */
        private final int[] first = new int[3];

        /** How many cells the box has along each axis. */
        private final int[] size = new int[3];

        /** The triangles touching each cell of the box, x fastest, or null for none. */
        private final int[][] cells;

        /** The test each triangle was last tried in, so a test tries each once. */
        private final int[] testedIn;

        /** The number of the test going on. */
        private int test;

        /**
         * Sort a part's triangles into cells.
         *
         * @param part The part.
         */
        TriangleGrid(ImportedCharacter.Part part) {
            int triangles = part.indices().length / 3;
            corners = new float[triangles * 9];
            testedIn = new int[triangles];
            Vector3f corner = new Vector3f();
            int[] lows = new int[triangles * 3];
            int[] highs = new int[triangles * 3];
            int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
            int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (int t = 0; t < triangles; ++t) {
                Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
                Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
                for (int k = 0; k < 3; ++k) {
                    PartRegions.corner(part, t, k, corner);
                    corners[t * 9 + k * 3] = corner.x;
                    corners[t * 9 + k * 3 + 1] = corner.y;
                    corners[t * 9 + k * 3 + 2] = corner.z;
                    min.min(corner);
                    max.max(corner);
                }
                float[] mins = {min.x, min.y, min.z};
                float[] maxes = {max.x, max.y, max.z};
                for (int axis = 0; axis < 3; ++axis) {
                    lows[t * 3 + axis] = cell(mins[axis]);
                    highs[t * 3 + axis] = cell(maxes[axis]);
                    low[axis] = Math.min(low[axis], lows[t * 3 + axis]);
                    high[axis] = Math.max(high[axis], highs[t * 3 + axis]);
                }
            }
            for (int axis = 0; axis < 3; ++axis) {
                first[axis] = triangles == 0 ? 0 : low[axis];
                size[axis] = triangles == 0 ? 0 : high[axis] - low[axis] + 1;
            }
            // Count each cell's triangles, then fill them in
            int[] counts = new int[size[0] * size[1] * size[2]];
            for (int pass = 0; pass < 2; ++pass) {
                for (int t = 0; t < triangles; ++t) {
                    for (int x = lows[t * 3]; x <= highs[t * 3]; ++x) {
                        for (int y = lows[t * 3 + 1]; y <= highs[t * 3 + 1]; ++y) {
                            for (int z = lows[t * 3 + 2]; z <= highs[t * 3 + 2]; ++z) {
                                int index = index(x, y, z);
                                if (pass == 0) {
                                    ++counts[index];
                                } else {
                                    cellsFilling[index][counts[index]++] = t;
                                }
                            }
                        }
                    }
                }
                if (pass == 0) {
                    cellsFilling = new int[counts.length][];
                    for (int c = 0; c < counts.length; ++c) {
                        cellsFilling[c] = counts[c] == 0 ? null : new int[counts[c]];
                        counts[c] = 0;
                    }
                }
            }
            cells = cellsFilling;
            cellsFilling = null;
        }

        /** The cells while they are filled in. */
        private int[][] cellsFilling;

        /**
         * A cell's place in {@link #cells}.
         *
         * @param x The cell's x index.
         * @param y The cell's y index.
         * @param z The cell's z index.
         * @return Its place, or -1 if it is outside the box.
         */
        private int index(int x, int y, int z) {
            int cx = x - first[0];
            int cy = y - first[1];
            int cz = z - first[2];
            if (cx < 0 || cy < 0 || cz < 0 || cx >= size[0] || cy >= size[1] || cz >= size[2]) {
                return -1;
            }
            return (cz * size[1] + cy) * size[0] + cx;
        }

        /**
         * Which cell a coordinate is in.
         *
         * @param value The coordinate.
         * @return The cell's index along that axis.
         */
        private static int cell(float value) {
            return (int) Math.floor(value / CELL);
        }

        /**
         * Whether a segment crosses any of the triangles.
         *
         * @param start One end.
         * @param end The other end.
         * @return True if it does.
         */
        boolean hits(Vector3f start, Vector3f end) {
            ++test;
            // Every cell the segment passes through, in order, stepping across whichever cell
            // wall it reaches first
            float[] from = {start.x, start.y, start.z};
            float[] along = {end.x - start.x, end.y - start.y, end.z - start.z};
            int[] at = {cell(start.x), cell(start.y), cell(start.z)};
            int[] last = {cell(end.x), cell(end.y), cell(end.z)};
            int[] step = new int[3];
            float[] next = new float[3];
            float[] across = new float[3];
            for (int axis = 0; axis < 3; ++axis) {
                float d = along[axis];
                step[axis] = d > 0 ? 1 : d < 0 ? -1 : 0;
                if (step[axis] == 0) {
                    next[axis] = Float.POSITIVE_INFINITY;
                    across[axis] = Float.POSITIVE_INFINITY;
                } else {
                    float wall = (at[axis] + (step[axis] > 0 ? 1 : 0)) * CELL;
                    next[axis] = (wall - from[axis]) / d;
                    across[axis] = CELL / Math.abs(d);
                }
            }
            int most =
                    Math.abs(last[0] - at[0])
                            + Math.abs(last[1] - at[1])
                            + Math.abs(last[2] - at[2]);
            for (int visited = 0; visited <= most; ++visited) {
                int index = index(at[0], at[1], at[2]);
                int[] inCell = index < 0 ? null : cells[index];
                if (inCell != null) {
                    for (int t : inCell) {
                        if (testedIn[t] != test) {
                            testedIn[t] = test;
                            if (crosses(t, start, end)) {
                                return true;
                            }
                        }
                    }
                }
                int axis =
                        next[0] < next[1]
                                ? (next[0] < next[2] ? 0 : 2)
                                : (next[1] < next[2] ? 1 : 2);
                if (next[axis] > 1) {
                    break;
                }
                at[axis] += step[axis];
                next[axis] += across[axis];
            }
            return false;
        }

        /**
         * Whether a segment crosses a triangle, from either side.
         *
         * @param t The triangle's position.
         * @param start One end.
         * @param end The other end.
         * @return True if it does.
         */
        private boolean crosses(int t, Vector3f start, Vector3f end) {
            int at = t * 9;
            float ax = corners[at];
            float ay = corners[at + 1];
            float az = corners[at + 2];
            float e1x = corners[at + 3] - ax;
            float e1y = corners[at + 4] - ay;
            float e1z = corners[at + 5] - az;
            float e2x = corners[at + 6] - ax;
            float e2y = corners[at + 7] - ay;
            float e2z = corners[at + 8] - az;
            float dx = end.x - start.x;
            float dy = end.y - start.y;
            float dz = end.z - start.z;
            // Moller-Trumbore, with the segment as a ray from start, 0 to 1 along it
            float px = dy * e2z - dz * e2y;
            float py = dz * e2x - dx * e2z;
            float pz = dx * e2y - dy * e2x;
            float det = e1x * px + e1y * py + e1z * pz;
            if (Math.abs(det) < 1e-12f) {
                return false;
            }
            float inverse = 1 / det;
            float tx = start.x - ax;
            float ty = start.y - ay;
            float tz = start.z - az;
            float u = (tx * px + ty * py + tz * pz) * inverse;
            if (u < 0 || u > 1) {
                return false;
            }
            float qx = ty * e1z - tz * e1y;
            float qy = tz * e1x - tx * e1z;
            float qz = tx * e1y - ty * e1x;
            float v = (dx * qx + dy * qy + dz * qz) * inverse;
            if (v < 0 || u + v > 1) {
                return false;
            }
            float along = (e2x * qx + e2y * qy + e2z * qz) * inverse;
            return along >= 0 && along <= 1;
        }
    }
}
