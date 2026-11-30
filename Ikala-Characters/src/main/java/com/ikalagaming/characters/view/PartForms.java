package com.ikalagaming.characters.view;

import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.gltf.ImportedCharacter;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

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
     * @param slotForms The form of the body part worn in each slot; slots left out are bare.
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
     * @param standoffs How far the body part in each slot stands out from the bare body, as a share
     *     of the slot's radius (see {@link
     *     com.ikalagaming.characters.design.WearRules#slotStandoffs}).
     * @return The share for each slot that stands out, at most 1.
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
                    if (standoff > 0) {
                        amounts.put(slot, Math.min(standoff / bulkiest, 1f));
                    }
                });
        return amounts;
    }

    /**
     * Push a layer's mesh out over its slots by their amounts.
     *
     * @param part The mesh.
     * @param amounts Each slot's share of the bulkiest form's offset; see {@link #amounts}.
     * @return The mesh moved, or the same mesh if it has no form targets for those slots.
     */
    public static ImportedCharacter.Part displace(
            @NonNull ImportedCharacter.Part part, @NonNull Map<String, Float> amounts) {
        Map<String, float[]> targets = part.formTargets();
        if (targets.isEmpty()
                || amounts.entrySet().stream()
                        .noneMatch(e -> e.getValue() > 0 && targets.containsKey(e.getKey()))) {
            return part;
        }
        float[][] deltas = targets.values().toArray(new float[0][]);
        float[] shares = new float[deltas.length];
        int s = 0;
        for (String slot : targets.keySet()) {
            shares[s++] = amounts.getOrDefault(slot, 0f);
        }
        float[] vertices = part.vertices().clone();
        Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f position = new Vector3f();
        float[] lengths = new float[deltas.length];
        int count = vertices.length / STRIDE;
        for (int v = 0; v < count; ++v) {
            // The whole move is the slot owning the vertex outright: the longest of its targets
            int owner = -1;
            float longest = 0;
            for (int t = 0; t < deltas.length; ++t) {
                float[] d = deltas[t];
                lengths[t] =
                        (float)
                                Math.sqrt(
                                        d[v * 3] * d[v * 3]
                                                + d[v * 3 + 1] * d[v * 3 + 1]
                                                + d[v * 3 + 2] * d[v * 3 + 2]);
                if (lengths[t] > longest) {
                    longest = lengths[t];
                    owner = t;
                }
            }
            int base = v * STRIDE;
            position.set(vertices[base], vertices[base + 1], vertices[base + 2]);
            if (owner >= 0) {
                float scale = 0;
                for (int t = 0; t < deltas.length; ++t) {
                    scale = Math.max(scale, lengths[t] / longest * shares[t]);
                }
                float[] whole = deltas[owner];
                position.add(
                        whole[v * 3] * scale, whole[v * 3 + 1] * scale, whole[v * 3 + 2] * scale);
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
