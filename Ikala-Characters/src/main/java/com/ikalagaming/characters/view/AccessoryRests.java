package com.ikalagaming.characters.view;

import com.ikalagaming.characters.data.Vec3;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Skeleton;

import lombok.NonNull;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * How far accessories move out from where they were fitted on the reference body, so they rest on
 * what is worn under them: along their socket's resting direction (see {@link BodyPlan.Rest}), by
 * how far the body part in the slot they rest on stands out, plus how far the clothing over it
 * stands out from it. A body part may say how they rest on it, socket by socket ({@link
 * Part#rests()}): how far it stands out at the socket, and how much wider it is there along the
 * axes the socket's rest grows along, which they grow by about the socket.
 *
 * @author Ches Burks
 */
public final class AccessoryRests {
    /** Floats per vertex: position, normal, tangent, bitangent, uv. */
    private static final int STRIDE = 14;

    /**
     * How an accessory rests on what is worn under it: moved, then grown about its socket.
     *
     * @param push How far it moves, in model space.
     * @param scale How much it grows along x, y and z about its socket.
     */
    public record Resting(@NonNull Vector3fc push, @NonNull Vector3fc scale) {
        /** Staying where it was fitted. */
        public static final Resting NONE = new Resting(new Vector3f(), new Vector3f(1));

        /**
         * Whether it stays where it was fitted.
         *
         * @return True for no move and no growth.
         */
        public boolean none() {
            return push.lengthSquared() == 0 && scale.equals(1, 1, 1);
        }

        /**
         * The rest as a transform in model space.
         *
         * @param socket Where the socket is at rest.
         * @param out Where to put it.
         * @return out.
         */
        public Matrix4f matrix(@NonNull Vector3fc socket, @NonNull Matrix4f out) {
            return out.translation(socket)
                    .translate(push)
                    .scale(scale)
                    .translate(-socket.x(), -socket.y(), -socket.z());
        }
    }

    /**
     * How far worn parts stand out from the reference body over a slot.
     *
     * @param plan The body plan.
     * @param slot The body slot.
     * @param worn The parts worn.
     * @return The distance as a share of the slot's radius: how far the body part stands out, plus
     *     the thickest shown layer over it.
     */
    public static float standoff(
            @NonNull BodyPlan plan, @NonNull String slot, @NonNull Collection<Part> worn) {
        return standoff(plan, slot, null, worn);
    }

    /**
     * How far worn parts stand out from the reference body under a socket.
     *
     * @param plan The body plan.
     * @param slot The body slot the socket rests on.
     * @param socket The socket's name, or null for the slot as a whole.
     * @param worn The parts worn.
     * @return The distance as a share of the slot's radius: how far the body part stands out at the
     *     socket if it says, else over the slot, plus the thickest shown layer over it. A body part
     *     lower than the reference body at the socket gives less than 0.
     */
    public static float standoff(
            @NonNull BodyPlan plan,
            @NonNull String slot,
            String socket,
            @NonNull Collection<Part> worn) {
        Set<String> hidden = new HashSet<>();
        worn.forEach(part -> hidden.addAll(part.hidesLayers()));
        Float body = null;
        float clothing = 0;
        for (Part part : worn) {
            if (part.kind() == Part.PartKind.BODY && part.fills().contains(slot)) {
                Part.SocketRest rest = socket == null ? null : part.rests().get(socket);
                Float own = rest != null ? Float.valueOf(rest.out()) : part.standoffOver(slot);
                float share = own != null ? own : plan.formShare(part.form());
                body = body == null ? share : Math.max(body, share);
            } else if (part.kind() == Part.PartKind.BODY && part.covers().contains(slot)) {
                // A knee boot's shaft is clothing over the lower leg
                Float own = part.standoff().get(slot);
                clothing = Math.max(clothing, own != null ? own : 0);
            } else if (part.kind() == Part.PartKind.LAYER) {
                for (String fill : part.fills()) {
                    BodyPlan.Layer layer = plan.layer(fill);
                    if (layer == null || hidden.contains(fill) || !layer.covers().contains(slot)) {
                        continue;
                    }
                    Float own = part.standoffOver(slot);
                    clothing = Math.max(clothing, own != null ? own : layer.standoff());
                }
            }
        }
        // Clothing is pushed out by as far as the body part stands out, then stands out itself
        return (body == null ? 0 : body) + clothing;
    }

    /**
     * How far an accessory on a socket moves.
     *
     * @param plan The body plan.
     * @param socket The socket, or null.
     * @param worn The parts worn.
     * @param variant The body variant, whose slot radii the standoff is a share of.
     * @return The move in model space, zero if the socket has no resting place.
     */
    public static Vector3f push(
            @NonNull BodyPlan plan,
            BodyPlan.Socket socket,
            @NonNull Collection<Part> worn,
            @NonNull String variant) {
        if (socket == null || socket.rests() == null) {
            return new Vector3f();
        }
        String slot = socket.rests().slot();
        Vec3 out = socket.rests().out();
        return new Vector3f(out.x(), out.y(), out.z())
                .normalize(standoff(plan, slot, socket.id(), worn) * plan.radius(slot, variant));
    }

    /**
     * How much an accessory on a socket grows about it: along each axis the socket's rest grows
     * along, the most the body parts filling its slot say they are wider there.
     *
     * @param socket The socket, or null.
     * @param worn The parts worn.
     * @return The scale along x, y and z, 1 where it doesn't grow.
     */
    public static Vector3f scale(BodyPlan.Socket socket, @NonNull Collection<Part> worn) {
        Vector3f scale = new Vector3f(1);
        if (socket == null || socket.rests() == null || socket.rests().grows().isEmpty()) {
            return scale;
        }
        Vector3f most = null;
        for (Part part : worn) {
            Part.SocketRest rest =
                    part.kind() == Part.PartKind.BODY
                                    && part.fills().contains(socket.rests().slot())
                            ? part.rests().get(socket.id())
                            : null;
            if (rest == null || rest.scale() == null) {
                continue;
            }
            Vector3f own = new Vector3f(rest.scale().x(), rest.scale().y(), rest.scale().z());
            most = most == null ? own : most.max(own);
        }
        if (most != null) {
            List<String> grows = socket.rests().grows();
            for (int axis = 0; axis < BodyPlan.Rest.AXES.size(); ++axis) {
                if (grows.contains(BodyPlan.Rest.AXES.get(axis))) {
                    scale.setComponent(axis, most.get(axis));
                }
            }
        }
        return scale;
    }

    /**
     * How an accessory on a socket rests on what is worn under it.
     *
     * @param plan The body plan.
     * @param socket The socket, or null.
     * @param worn The parts worn.
     * @param variant The body variant, whose slot radii standoffs are shares of.
     * @return Its move and growth.
     */
    public static Resting resting(
            @NonNull BodyPlan plan,
            BodyPlan.Socket socket,
            @NonNull Collection<Part> worn,
            @NonNull String variant) {
        Resting found = new Resting(push(plan, socket, worn, variant), scale(socket, worn));
        return found.none() ? Resting.NONE : found;
    }

    /**
     * A rigid accessory's mesh rested: moved and grown about its socket, the bone with the most
     * weight over it, on a rest skeleton.
     *
     * @param part The mesh.
     * @param resting How it rests.
     * @param skeleton The rest skeleton its socket is found on.
     * @return The rested mesh, or the same mesh if it stays put or has no weighted bone.
     */
    public static ImportedCharacter.Part rested(
            @NonNull ImportedCharacter.Part part,
            @NonNull Resting resting,
            @NonNull Skeleton skeleton) {
        if (resting.none()) {
            return part;
        }
        int bone = PartAssembler.heaviestBone(part);
        if (bone < 0) {
            return moved(part, resting.push());
        }
        Vector3f socket = PartAssembler.restPosition(skeleton, bone, new Vector3f());
        return PartAssembler.transformed(part, resting.matrix(socket, new Matrix4f()));
    }

    /**
     * The socket an accessory part goes on: the first of the sockets it fits.
     *
     * @param plan The body plan.
     * @param part The part.
     * @return The socket, or null if it fits none of the plan's.
     */
    public static BodyPlan.Socket socketOf(@NonNull BodyPlan plan, @NonNull Part part) {
        for (String fit : part.fits()) {
            List<BodyPlan.Socket> found = plan.socketsFor(fit);
            if (!found.isEmpty()) {
                return found.getFirst();
            }
        }
        return null;
    }

    /**
     * A mesh moved whole.
     *
     * @param part The mesh.
     * @param by How far, in model space.
     * @return The moved mesh, or the same mesh for no move.
     */
    public static ImportedCharacter.Part moved(
            @NonNull ImportedCharacter.Part part, @NonNull Vector3fc by) {
        if (by.lengthSquared() == 0) {
            return part;
        }
        float[] vertices = part.vertices().clone();
        for (int base = 0; base < vertices.length; base += STRIDE) {
            vertices[base] += by.x();
            vertices[base + 1] += by.y();
            vertices[base + 2] += by.z();
        }
        return part.withVertices(
                vertices, new Vector3f(part.min()).add(by), new Vector3f(part.max()).add(by));
    }

    /** Static methods only. */
    private AccessoryRests() {}
}
