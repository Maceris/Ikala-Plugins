package com.ikalagaming.characters.view;

import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.gltf.ImportedCharacter;

import lombok.NonNull;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Leaves clothing off body slots a worn body part leaves unclothed (see {@link
 * com.ikalagaming.characters.definition.Part#unclothed()}), like pants over a digitigrade leg,
 * which end at the knee: a covering part's triangles skinned mostly to those slots' bones are
 * dropped. The vertices stay, so a mesh already shown can take the fewer triangles in its place.
 *
 * <p>Triangles go by the slots' own bones, not those hanging from them, so a lower leg left
 * unclothed doesn't take a boot's foot with it. Where skinning blends from the thigh into the shin,
 * a triangle goes once more than half of its corners' weight is on the shin, so pants end just
 * below the knee.
 *
 * @author Ches Burks
 */
public final class UnclothedSlots {
    private UnclothedSlots() {}

    /**
     * Which of a rig's bones are some body slots' own bones.
     *
     * @param rig The rig, whose bone order meshes' joints index.
     * @param plan The plan, with the slots' bones.
     * @param slots The slots.
     * @return Whether each bone is one of theirs, in the rig's order; null if none is, so there is
     *     nothing to drop.
     */
    public static boolean[] bones(
            @NonNull Rig rig, @NonNull BodyPlan plan, @NonNull Collection<String> slots) {
        Set<String> names = new HashSet<>();
        for (String slot : slots) {
            BodyPlan.Slot found = plan.slot(slot);
            if (found != null) {
                names.addAll(found.bones());
            }
        }
        List<Rig.Bone> rigBones = rig.bones();
        boolean[] on = new boolean[rigBones.size()];
        boolean any = false;
        for (int b = 0; b < on.length; ++b) {
            on[b] = names.contains(rigBones.get(b).name());
            any |= on[b];
        }
        return any ? on : null;
    }

    /**
     * A mesh's triangle indices without the triangles skinned mostly to some bones.
     *
     * @param mesh The mesh.
     * @param bones Whether each bone is to be left bare, in the rig's order, or null for none.
     * @return The indices kept; the mesh's own array when none is dropped.
     */
    public static int[] keptIndices(@NonNull ImportedCharacter.Part mesh, boolean[] bones) {
        int[] indices = mesh.indices();
        boolean[] bare = bareTriangles(mesh, bones);
        if (bare == null) {
            return indices;
        }
        int[] kept = new int[indices.length];
        int count = 0;
        for (int t = 0; t < bare.length; ++t) {
            if (!bare[t]) {
                System.arraycopy(indices, 3 * t, kept, count, 3);
                count += 3;
            }
        }
        return count == indices.length ? indices : Arrays.copyOf(kept, count);
    }

    /**
     * Which of a mesh's triangles are skinned mostly to some bones: more than half their corners'
     * weight on them.
     *
     * @param mesh The mesh.
     * @param bones Whether each bone counts, in the rig's order, or null for none.
     * @return Whether each triangle is, or null if none is.
     */
    public static boolean[] bareTriangles(@NonNull ImportedCharacter.Part mesh, boolean[] bones) {
        if (bones == null) {
            return null;
        }
        int[] indices = mesh.indices();
        float[] share = shareOn(mesh, bones);
        boolean[] bare = new boolean[indices.length / 3];
        boolean any = false;
        for (int t = 0; t < bare.length; ++t) {
            float on =
                    share[indices[3 * t]] + share[indices[3 * t + 1]] + share[indices[3 * t + 2]];
            bare[t] = on > 1.5f;
            any |= bare[t];
        }
        return any ? bare : null;
    }

    /**
     * A mesh without the triangles skinned mostly to some bones, its vertices and form targets
     * kept.
     *
     * @param mesh The mesh.
     * @param bones Whether each bone is to be left bare, in the rig's order, or null for none.
     * @return The mesh, the same one when no triangle is dropped.
     */
    public static ImportedCharacter.Part without(
            @NonNull ImportedCharacter.Part mesh, boolean[] bones) {
        int[] kept = keptIndices(mesh, bones);
        if (kept == mesh.indices()) {
            return mesh;
        }
        return new ImportedCharacter.Part(
                mesh.name(),
                mesh.vertices(),
                mesh.joints(),
                mesh.weights(),
                kept,
                mesh.material(),
                mesh.min(),
                mesh.max(),
                mesh.formTargets());
    }

    /**
     * How much of each vertex's skinning weight is on some bones.
     *
     * @param mesh The mesh, four joints and weights per vertex.
     * @param bones Whether each bone counts.
     * @return The share per vertex, 0 to 1.
     */
    private static float[] shareOn(ImportedCharacter.Part mesh, boolean[] bones) {
        int[] joints = mesh.joints();
        float[] weights = mesh.weights();
        float[] share = new float[weights.length / 4];
        for (int v = 0; v < share.length; ++v) {
            float all = 0;
            float on = 0;
            for (int k = 4 * v; k < 4 * v + 4; ++k) {
                all += weights[k];
                if (joints[k] >= 0 && joints[k] < bones.length && bones[joints[k]]) {
                    on += weights[k];
                }
            }
            share[v] = all > 0 ? on / all : 0;
        }
        return share;
    }
}
