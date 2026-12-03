package com.ikalagaming.characters.view;

import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.gltf.ImportedCharacter;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Clothing pushed out over bulky body parts slot by slot. A layer's mesh can carry a form target
 * for each body slot it lies over: for each vertex, its move to clear the bulkiest clothing form,
 * times how much that slot owns the vertex (1 over the slot, easing to 0 a little way into its
 * neighbors). Over a slot whose worn body part has a thinner form the move is scaled down by the
 * forms' offsets, so jeans over a robot leg stand out around that leg and stay snug at the waist. A
 * vertex takes the largest of its slots' scaled moves, not their sum, so it doesn't stand out twice
 * as far where two bulky slots meet. Normals turn with the surface (see {@link #bend}), so the
 * pushed-out cloth is shaded by its new shape.
 *
 * <p>A layer's targets may be split further by the sides round each slot (see {@link
 * BodyPlan.Slot#sides()}), named by {@link Part#sideKey}: a slot's sides' moves add up to its whole
 * move, and each is scaled by how far the body part stands out on that side, so a sleeve over a
 * lump on one side of an arm stands out on that side only. A side without an amount of its own
 * takes its slot's.
 *
 * @author Ches Burks
 */
public final class PartForms {
    /** Floats per vertex in a part. */
    private static final int STRIDE = 14;

    /** How little a vertex's face normal may change and its normal be left as it is. */
    private static final float BEND_LEAST = 1e-4f;

    /**
     * How far over each slot clothing is pushed out, as shares of the bulkiest form's offset.
     *
     * @param plan The body plan, with its forms.
     * @param slotForms The form of the body part worn in each slot; slots left out are on the
     *     reference body's form.
     * @return The share for each slot with a form thicker than the first.
     */
    public static Map<String, Float> amounts(
            @NonNull BodyPlan plan, @NonNull Map<String, String> slotForms) {
        Map<String, Float> standoffs = new HashMap<>();
        slotForms.forEach((slot, form) -> standoffs.put(slot, plan.formShare(form)));
        return shares(plan, standoffs);
    }

    /**
     * How far over each slot clothing is pushed out, as shares of the bulkiest form's, for body
     * parts standing out by some distance.
     *
     * @param plan The body plan, with its forms.
     * @param standoffs How far the body part in each slot stands out from the reference body, as a
     *     share of the slot's radius (see {@link
     *     com.ikalagaming.characters.design.WearRules#slotStandoffs}).
     * @return The share for each slot that stands out, at most 1, and for each side given (see
     *     {@link Part#sideKey}), even 0.
     */
    public static Map<String, Float> shares(
            @NonNull BodyPlan plan, @NonNull Map<String, Float> standoffs) {
        Map<String, Float> amounts = new HashMap<>();
        float bulkiest = plan.bulkiestShare();
        if (bulkiest <= 0) {
            return amounts;
        }
        standoffs.forEach(
                (slot, standoff) -> {
                    boolean side = slot.contains(Part.SIDE_SEPARATOR);
                    if (standoff > 0 || side) {
                        amounts.put(slot, Math.max(Math.min(standoff / bulkiest, 1f), 0f));
                    }
                });
        return amounts;
    }

    /**
     * The amount a form target is scaled by: its own, else its slot's for a side's target.
     *
     * @param key The target's slot, or slot and side.
     * @param amounts The amounts by slot and by side.
     * @return The amount, 0 if there is none.
     */
    static float amountFor(String key, Map<String, Float> amounts) {
        Float own = amounts.get(key);
        if (own == null && key.contains(Part.SIDE_SEPARATOR)) {
            own = amounts.get(Part.slotOfKey(key));
        }
        return own == null ? 0 : own;
    }

    /**
     * The amounts that move a layer's mesh: those for its targets' slots and sides.
     *
     * @param part The mesh.
     * @param amounts The amounts by slot and by side; see {@link #shares}.
     * @return Those naming one of its targets or one of its targets' slots.
     */
    public static Map<String, Float> forPart(
            @NonNull ImportedCharacter.Part part, @NonNull Map<String, Float> amounts) {
        Map<String, Float> own = new HashMap<>();
        Map<String, float[]> targets = part.formTargets();
        if (targets.isEmpty()) {
            return own;
        }
        Set<String> slots = new HashSet<>();
        targets.keySet().forEach(key -> slots.add(Part.slotOfKey(key)));
        amounts.forEach(
                (key, amount) -> {
                    if (targets.containsKey(key) || slots.contains(key)) {
                        own.put(key, amount);
                    }
                });
        return own;
    }

    /**
     * Push a layer's mesh out over its slots by their amounts.
     *
     * @param part The mesh.
     * @param amounts Each slot's share of the bulkiest form's offset, and each side's where given;
     *     see {@link #shares}.
     * @return The mesh moved, or the same mesh if none of its form targets has an amount.
     */
    public static ImportedCharacter.Part displace(
            @NonNull ImportedCharacter.Part part, @NonNull Map<String, Float> amounts) {
        Map<String, float[]> targets = part.formTargets();
        float[][] deltas = new float[targets.size()][];
        float[] shares = new float[targets.size()];
        int[] slotOf = new int[targets.size()];
        Map<String, Integer> slots = new HashMap<>();
        boolean any = false;
        int t = 0;
        for (Map.Entry<String, float[]> entry : targets.entrySet()) {
            deltas[t] = entry.getValue();
            shares[t] = amountFor(entry.getKey(), amounts);
            any |= shares[t] > 0;
            String slot = Part.slotOfKey(entry.getKey());
            Integer index = slots.get(slot);
            if (index == null) {
                index = slots.size();
                slots.put(slot, index);
            }
            slotOf[t] = index;
            ++t;
        }
        if (!any) {
            return part;
        }
        float[] vertices = part.vertices().clone();
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f position = new Vector3f();
        // Per slot: the length of its whole move (its sides' moves are parallel, so their lengths
        // add) and that length's sum over its sides weighted by their shares
        float[] lengths = new float[slots.size()];
        float[] weighted = new float[slots.size()];
        int count = vertices.length / STRIDE;
        for (int v = 0; v < count; ++v) {
            Arrays.fill(lengths, 0);
            Arrays.fill(weighted, 0);
            for (t = 0; t < deltas.length; ++t) {
                float[] d = deltas[t];
                float length =
                        (float)
                                Math.sqrt(
                                        d[v * 3] * d[v * 3]
                                                + d[v * 3 + 1] * d[v * 3 + 1]
                                                + d[v * 3 + 2] * d[v * 3 + 2]);
                lengths[slotOf[t]] += length;
                weighted[slotOf[t]] += length * shares[t];
            }
            // The whole move is the slot owning the vertex outright: the longest
            int owner = -1;
            float longest = 0;
            for (int s = 0; s < lengths.length; ++s) {
                if (lengths[s] > longest) {
                    longest = lengths[s];
                    owner = s;
                }
            }
            int base = v * STRIDE;
            position.set(vertices[base], vertices[base + 1], vertices[base + 2]);
            if (owner >= 0) {
                // A slot's share at the vertex is its sides' shares weighted by their moves; times
                // the slot's length over the owner's, that is its weighted sum over the longest
                float scale = 0;
                for (int s = 0; s < weighted.length; ++s) {
                    scale = Math.max(scale, weighted[s] / longest);
                }
                for (t = 0; t < deltas.length; ++t) {
                    if (slotOf[t] == owner) {
                        float[] d = deltas[t];
                        position.add(d[v * 3] * scale, d[v * 3 + 1] * scale, d[v * 3 + 2] * scale);
                    }
                }
                vertices[base] = position.x;
                vertices[base + 1] = position.y;
                vertices[base + 2] = position.z;
            }
            min.min(position);
            max.max(position);
        }
        bend(part.vertices(), vertices, part.indices());
        return part.withVertices(vertices, min, max);
    }

    /**
     * Turn moved vertices' normals with their surface: each normal changes by as much as the
     * vertex's normal from its faces does between the two shapes, so detail in the normals stays,
     * and its tangent and bitangent are made square to it again.
     *
     * @param before The vertices before the move.
     * @param after The vertices after the move, whose normals and tangents are changed in place.
     * @param indices The triangles.
     */
    static void bend(float[] before, float[] after, int[] indices) {
        float[] from = faceNormals(before, indices);
        float[] to = faceNormals(after, indices);
        Vector3f normal = new Vector3f();
        Vector3f tangent = new Vector3f();
        Vector3f bitangent = new Vector3f();
        Vector3f cross = new Vector3f();
        int count = after.length / STRIDE;
        for (int v = 0; v < count; ++v) {
            float dx = to[v * 3] - from[v * 3];
            float dy = to[v * 3 + 1] - from[v * 3 + 1];
            float dz = to[v * 3 + 2] - from[v * 3 + 2];
            if (dx * dx + dy * dy + dz * dz < BEND_LEAST * BEND_LEAST) {
                continue;
            }
            int base = v * STRIDE;
            normal.set(after[base + 3], after[base + 4], after[base + 5]);
            tangent.set(after[base + 6], after[base + 7], after[base + 8]);
            bitangent.set(after[base + 9], after[base + 10], after[base + 11]);
            // Which way the bitangent runs from normal x tangent: a mirrored UV keeps its flip
            float handed = Math.signum(normal.cross(tangent, cross).dot(bitangent));
            normal.add(dx, dy, dz);
            if (normal.lengthSquared() < 1e-12f) {
                continue;
            }
            normal.normalize();
            tangent.fma(-normal.dot(tangent), normal);
            if (tangent.lengthSquared() < 1e-12f) {
                continue;
            }
            tangent.normalize();
            normal.cross(tangent, bitangent).mul(handed == 0 ? 1 : handed);
            put(normal, after, base + 3);
            put(tangent, after, base + 6);
            put(bitangent, after, base + 9);
        }
    }

    /**
     * Each vertex's normal from its faces, weighted by their areas.
     *
     * @param vertices The vertices.
     * @param indices The triangles.
     * @return Three floats per vertex, each normal of length 1, or 0 for a vertex on no face.
     */
    private static float[] faceNormals(float[] vertices, int[] indices) {
        float[] normals = new float[vertices.length / STRIDE * 3];
        Vector3f a = new Vector3f();
        Vector3f ab = new Vector3f();
        Vector3f ac = new Vector3f();
        for (int i = 0; i + 2 < indices.length; i += 3) {
            int ia = indices[i];
            int ib = indices[i + 1];
            int ic = indices[i + 2];
            a.set(vertices[ia * STRIDE], vertices[ia * STRIDE + 1], vertices[ia * STRIDE + 2]);
            ab.set(vertices[ib * STRIDE], vertices[ib * STRIDE + 1], vertices[ib * STRIDE + 2])
                    .sub(a);
            ac.set(vertices[ic * STRIDE], vertices[ic * STRIDE + 1], vertices[ic * STRIDE + 2])
                    .sub(a);
            // The cross product's length is twice the face's area, which weights it
            ab.cross(ac);
            add(ab, normals, ia);
            add(ab, normals, ib);
            add(ab, normals, ic);
        }
        for (int v = 0; v < normals.length; v += 3) {
            float length =
                    (float)
                            Math.sqrt(
                                    normals[v] * normals[v]
                                            + normals[v + 1] * normals[v + 1]
                                            + normals[v + 2] * normals[v + 2]);
            if (length > 0) {
                normals[v] /= length;
                normals[v + 1] /= length;
                normals[v + 2] /= length;
            }
        }
        return normals;
    }

    /**
     * Add a vector to one vertex's normal.
     *
     * @param v The vector.
     * @param normals Three floats per vertex.
     * @param vertex The vertex.
     */
    private static void add(Vector3f v, float[] normals, int vertex) {
        normals[vertex * 3] += v.x;
        normals[vertex * 3 + 1] += v.y;
        normals[vertex * 3 + 2] += v.z;
    }

    /**
     * Put a vector's three floats into an array.
     *
     * @param v The vector.
     * @param out The array.
     * @param at Where the first goes.
     */
    private static void put(Vector3f v, float[] out, int at) {
        out[at] = v.x;
        out[at + 1] = v.y;
        out[at + 2] = v.z;
    }

    /** Static methods only. */
    private PartForms() {}
}
