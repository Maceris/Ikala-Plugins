package com.ikalagaming.characters.definition;

import com.ikalagaming.characters.data.Default;
import com.ikalagaming.characters.data.Doc;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.JsonPath;
import com.ikalagaming.characters.data.Optional;
import com.ikalagaming.characters.pose.Skeleton;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A bone hierarchy with standard names and its rest skeleton. Listing the bones lets plans, sliders
 * and parts be checked without loading meshes, and their rest is what parts and clips from other
 * rigs are moved onto and socket accessories are placed about, so no mesh file is read for those.
 *
 * @param id This rig's ID.
 * @param bones The bones, each listed after its parent.
 * @author Ches Burks
 */
@Doc(
        "A bone hierarchy with standard names and its rest skeleton. Listing the bones lets plans,"
                + " sliders and parts be checked without loading meshes; their rest is what parts"
                + " and clips from other rigs are moved onto and socket accessories are placed"
                + " about.")
public record Rig(
        @Doc("This rig's ID, like \"ikala:rig/biped\".") Id id,
        @Doc("The bones, each listed after its parent. Exactly one has no parent.")
                List<Bone> bones)
        implements Definition {

    /** The field listing the bones. */
    public static final String FIELD_BONES = "bones";

    /** How many numbers a bone's rest has: a translation, then a rotation quaternion. */
    public static final int REST_SIZE = 7;

    /** What a bone name may contain. Names follow Blender's .L/.R convention. */
    static final Pattern BONE_NAME = Pattern.compile("[A-Za-z0-9_.-]+");

    /** What a bone is for. */
    public enum BoneKind {
        /** Animated by clips and skinned by meshes. */
        DEFORM,
        /** A scale-only child for face and girth sliders, never animated or inherited. */
        SHAPE,
        /** An attach point with no weights, like socket.back. */
        SOCKET
    }

    /**
     * One bone.
     *
     * @param name The bone's name.
     * @param parent Its parent's name, or null for the root.
     * @param kind What it is for.
     * @param rest Its rest relative to its parent: the translation x, y, z in meters, then the
     *     rotation as a quaternion x, y, z, w; null or empty if the rig gives no rest skeleton.
     */
    @Doc("One bone.")
    public record Bone(
            @Doc("The bone's name, like \"forearm.L\".") String name,
            @Doc("The parent bone's name. Only the root leaves it out.") @Optional String parent,
            @Doc("What the bone is for.") @Default("\"deform\"") BoneKind kind,
            @Doc(
                            "Its rest relative to its parent: the translation x, y, z in meters,"
                                    + " then the rotation as a quaternion x, y, z, w. Every bone"
                                    + " gives one, or none do.")
                    @Optional
                    List<Float> rest) {
        /** The field for the bone's name. */
        public static final String FIELD_NAME = "name";

        /** The field for the parent's name. */
        public static final String FIELD_PARENT = "parent";

        /** The field for the bone's rest. */
        public static final String FIELD_REST = "rest";

        /**
         * A bone with no rest.
         *
         * @param name The bone's name.
         * @param parent Its parent's name, or null for the root.
         * @param kind What it is for.
         */
        public Bone(String name, String parent, BoneKind kind) {
            this(name, parent, kind, null);
        }

        /**
         * Whether the bone gives a rest.
         *
         * @return Whether its rest is set.
         */
        public boolean hasRest() {
            return rest != null && !rest.isEmpty();
        }

        /**
         * Its rest transform, relative to its parent.
         *
         * @return The transform.
         * @throws IllegalStateException If its rest isn't set.
         */
        public Skeleton.Rest restTransform() {
            if (!hasRest()) {
                throw new IllegalStateException("The bone " + name + " has no rest");
            }
            return new Skeleton.Rest(
                    new Vector3f(rest.get(0), rest.get(1), rest.get(2)),
                    new Quaternionf(rest.get(3), rest.get(4), rest.get(5), rest.get(6))
                            .normalize());
        }
    }

    /**
     * Find a bone.
     *
     * @param name The bone's name.
     * @return The bone, or null if this rig doesn't have it.
     */
    public Bone bone(@NonNull String name) {
        for (Bone bone : bones) {
            if (bone.name().equals(name)) {
                return bone;
            }
        }
        return null;
    }

    /**
     * Whether the rig gives its rest skeleton: every bone has a rest.
     *
     * @return Whether it does.
     */
    public boolean hasRest() {
        for (Bone bone : bones) {
            if (!bone.hasRest()) {
                return false;
            }
        }
        return !bones.isEmpty();
    }

    /**
     * The rig's rest skeleton: each bone's rest transform, relative to its parent.
     *
     * @return Rest transforms by bone name, in the bones' order.
     * @throws IllegalStateException If the rig gives no rest skeleton.
     */
    public Map<String, Skeleton.Rest> rest() {
        if (!hasRest()) {
            throw new IllegalStateException("The rig " + id + " gives no rest skeleton");
        }
        Map<String, Skeleton.Rest> rest = new LinkedHashMap<>();
        for (Bone bone : bones) {
            rest.put(bone.name(), bone.restTransform());
        }
        return rest;
    }

    /**
     * The rig's skeleton at its rest.
     *
     * @return The skeleton.
     * @throws IllegalStateException If the rig gives no rest skeleton.
     */
    public Skeleton skeleton() {
        return new Skeleton(this, rest());
    }

    /**
     * Whether a bone is the parent of another.
     *
     * @param parent The possible parent's name.
     * @param child The child's name.
     * @return Whether both exist and the first is the second's parent.
     */
    public boolean isParent(@NonNull String parent, @NonNull String child) {
        Bone bone = bone(child);
        return bone != null && parent.equals(bone.parent());
    }

    @Override
    public void check(Checks checks) {
        Set<String> seen = new HashSet<>();
        int roots = 0;
        int rests = 0;
        for (int i = 0; i < bones.size(); ++i) {
            Bone bone = bones.get(i);
            String path = JsonPath.at(FIELD_BONES, i);
            if (!BONE_NAME.matcher(bone.name()).matches()) {
                checks.error(
                        JsonPath.field(path, Bone.FIELD_NAME),
                        "The bone name '"
                                + bone.name()
                                + "' may only use letters, digits, _, . and -");
            }
            if (bone.parent() == null) {
                ++roots;
            } else if (!seen.contains(bone.parent())) {
                checks.error(
                        JsonPath.field(path, Bone.FIELD_PARENT),
                        bone(bone.parent()) == null
                                ? "There is no bone named '" + bone.parent() + "'"
                                : "The parent '" + bone.parent() + "' must be listed first");
            }
            if (bone.hasRest()) {
                ++rests;
                if (bone.rest().size() != REST_SIZE) {
                    checks.error(
                            JsonPath.field(path, Bone.FIELD_REST),
                            "A rest is "
                                    + REST_SIZE
                                    + " numbers, a translation then a rotation quaternion, not "
                                    + bone.rest().size());
                }
            }
            if (!seen.add(bone.name())) {
                checks.error(
                        JsonPath.field(path, Bone.FIELD_NAME),
                        "The bone '" + bone.name() + "' is listed twice");
            }
        }
        if (roots != 1) {
            checks.error(
                    JsonPath.at(FIELD_BONES), "A rig needs exactly one root bone, not " + roots);
        }
        if (rests != 0 && rests != bones.size()) {
            checks.error(
                    JsonPath.at(FIELD_BONES),
                    "Every bone gives a rest or none do, but "
                            + rests
                            + " of "
                            + bones.size()
                            + " do");
        }
    }
}
