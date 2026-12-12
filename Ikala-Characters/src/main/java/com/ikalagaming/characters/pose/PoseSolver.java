package com.ikalagaming.characters.pose;

import lombok.NonNull;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Turns a pose and proportions into model space bone transforms, and those into the skinning
 * matrices a character's mesh is drawn with. Holds scratch space, so use one per thread.
 *
 * @author Ches Burks
 */
public final class PoseSolver {
    /** The skeleton it solves for. */
    private final Skeleton skeleton;

    /** Each bone's transform in model space, from the last solve. */
    private final Matrix4f[] model;

    /** Scratch for the solve. */
    private final Matrix4f local = new Matrix4f();

    /** Scratch for the palette. */
    private final Matrix4f skin = new Matrix4f();

    /** Scratch for the palette. */
    private final Matrix4f inverseBind = new Matrix4f();

    /** Scratch for the solve. */
    private final Quaternionf rotation = new Quaternionf();

    /** Scratch for the solve. */
    private final Vector3f translation = new Vector3f();

    /**
     * Create a solver.
     *
     * @param skeleton The skeleton it solves for.
     */
    public PoseSolver(@NonNull Skeleton skeleton) {
        this.skeleton = skeleton;
        model = new Matrix4f[skeleton.size()];
        for (int i = 0; i < model.length; ++i) {
            model[i] = new Matrix4f();
        }
    }

    /**
     * Compose the pose down the hierarchy into model space. Each bone's offset from its parent is
     * scaled by its length, and the whole character by the overall scale.
     *
     * @param pose The pose.
     * @param proportions The proportions.
     */
    public void solve(@NonNull Pose pose, @NonNull Proportions proportions) {
        for (int bone = 0; bone < model.length; ++bone) {
            pose.translation(bone, translation).mul(proportions.translationScale(bone));
            local.translation(translation).rotate(pose.rotation(bone, rotation));
            int parent = skeleton.parent(bone);
            if (parent < 0) {
                model[bone].scaling(proportions.getOverallScale()).mul(local);
            } else {
                model[parent].mul(local, model[bone]);
            }
        }
    }

    /**
     * A bone's transform in model space, from the last solve, for attaching items to sockets. Shape
     * scales aren't included, since they don't pass to what is attached.
     *
     * @param bone The bone's index.
     * @return The transform, which changes on the next solve.
     */
    public Matrix4fc model(int bone) {
        return model[bone];
    }

    /**
     * Turn a bone after the solve, about its own head, and everything hanging from it with it, as
     * secondary motion does to a chain the clips posed.
     *
     * @param bone The bone's index.
     * @param turn The turn, in model space.
     */
    public void turn(int bone, @NonNull Quaternionfc turn) {
        model[bone].getTranslation(translation);
        local.translation(translation)
                .rotate(turn)
                .translate(-translation.x, -translation.y, -translation.z);
        // Bones come parents first, so only those after this one can hang from it
        for (int b = bone; b < model.length; ++b) {
            if (hangsFrom(b, bone)) {
                local.mul(model[b], model[b]);
            }
        }
    }

    /**
     * Move a bone after the solve, and everything hanging from it with it, like a wing's root moved
     * up to the shoulder blades.
     *
     * @param bone The bone's index.
     * @param by How far, in model space.
     */
    public void shift(int bone, @NonNull Vector3fc by) {
        for (int b = bone; b < model.length; ++b) {
            if (hangsFrom(b, bone)) {
                model[b].translateLocal(by);
            }
        }
    }

    /**
     * Whether a bone is another or hangs from it.
     *
     * @param bone The bone.
     * @param ancestor The other bone.
     * @return True if the bone is the other or one of its descendants.
     */
    private boolean hangsFrom(int bone, int ancestor) {
        for (int b = bone; b >= 0; b = skeleton.parent(b)) {
            if (b == ancestor) {
                return true;
            }
        }
        return false;
    }

    /**
     * Write the skinning matrices from the last solve: each bone's model transform, with its shape
     * scale, times its inverse bind matrix. At rest with neutral proportions they are all identity.
     * A bone following a shape bone (see {@link Proportions#follows(int)}) also takes that bone's
     * shape scale about the shape bone's own frame, so a hat grows and rises with the skull it sits
     * on.
     *
     * @param proportions The proportions the solve used, for the shape scales.
     * @param out Where to write, 16 floats per bone, column major.
     * @param offset Where in out to start.
     */
    public void writePalette(@NonNull Proportions proportions, @NonNull float[] out, int offset) {
        for (int bone = 0; bone < model.length; ++bone) {
            int followed = proportions.follows(bone);
            if (followed >= 0) {
                // Into the shape bone's frame, scaled there, and back out
                model[followed].invert(local);
                model[followed]
                        .scale(
                                proportions.shape(followed, 0),
                                proportions.shape(followed, 1),
                                proportions.shape(followed, 2),
                                skin)
                        .mul(local)
                        .mul(model[bone]);
            } else {
                skin.set(model[bone]);
            }
            skin.scale(
                            proportions.shape(bone, 0),
                            proportions.shape(bone, 1),
                            proportions.shape(bone, 2))
                    .mul(skeleton.inverseBind(bone, inverseBind))
                    .get(out, offset + bone * Skeleton.MATRIX_FLOATS);
        }
    }
}
