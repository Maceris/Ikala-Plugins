package com.ikalagaming.characters.gltf;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.pose.Skeleton;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Tests for putting a file's skeleton on a rig that has more bones, like sockets added since.
 *
 * @author Ches Burks
 */
class TestRigFit {
    /** A rest at the parent. */
    private static final List<Float> AT_PARENT = List.of(0f, 0f, 0f, 0f, 0f, 0f, 1f);

    /** Where the rig puts its added socket. */
    private static final List<Float> SOCKET_REST = List.of(0.2f, 0f, 0f, 0f, 0f, 0f, 1f);

    /**
     * The rig: a root, hips and a hand, plus a socket on the hips.
     *
     * @return The rig.
     */
    private static Rig rig() {
        return new Rig(
                Id.parse("test:rig/body"),
                List.of(
                        new Rig.Bone("root", null, Rig.BoneKind.DEFORM, AT_PARENT),
                        new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM, AT_PARENT),
                        new Rig.Bone("socket.hip", "hips", Rig.BoneKind.SOCKET, SOCKET_REST),
                        new Rig.Bone("hand", "hips", Rig.BoneKind.DEFORM, AT_PARENT)));
    }

    /**
     * A file's skeleton.
     *
     * @param bones Its bones.
     * @return The skeleton.
     */
    private static Rig file(Rig.Bone... bones) {
        return new Rig(Id.parse("imported:rig/file"), List.of(bones));
    }

    /** The file made before the socket: hand, hips, root, in another order than the rig's. */
    private static final Rig BEFORE_SOCKET =
            file(
                    new Rig.Bone("root", null, Rig.BoneKind.DEFORM),
                    new Rig.Bone("hand", "hips", Rig.BoneKind.DEFORM),
                    new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM));

    /** A file with every bone fits with none missing; one without the socket, missing one. */
    @Test
    void testMissingBones() {
        Assertions.assertEquals(0, ImportedCharacter.missingBones(rig(), rig()));
        Assertions.assertEquals(1, ImportedCharacter.missingBones(BEFORE_SOCKET, rig()));
    }

    /** A bone the rig lacks, or one under another parent, doesn't fit. */
    @Test
    void testMisfits() {
        Rig extra =
                file(
                        new Rig.Bone("root", null, Rig.BoneKind.DEFORM),
                        new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM),
                        new Rig.Bone("tail", "hips", Rig.BoneKind.DEFORM));
        Assertions.assertEquals(-1, ImportedCharacter.missingBones(extra, rig()));
        Rig moved =
                file(
                        new Rig.Bone("root", null, Rig.BoneKind.DEFORM),
                        new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM),
                        new Rig.Bone("hand", "root", Rig.BoneKind.DEFORM));
        Assertions.assertEquals(-1, ImportedCharacter.missingBones(moved, rig()));
    }

    /** A rig without rests can't fill in bones a file lacks, though it still takes exact files. */
    @Test
    void testNoRestToFill() {
        Rig bare =
                new Rig(
                        Id.parse("test:rig/bare"),
                        List.of(
                                new Rig.Bone("root", null, Rig.BoneKind.DEFORM),
                                new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM),
                                new Rig.Bone("socket.hip", "hips", Rig.BoneKind.SOCKET),
                                new Rig.Bone("hand", "hips", Rig.BoneKind.DEFORM)));
        Assertions.assertEquals(-1, ImportedCharacter.missingBones(BEFORE_SOCKET, bare));
        Assertions.assertEquals(0, ImportedCharacter.missingBones(bare, bare));
    }

    /**
     * On the rig, joints are renumbered to the rig's order, the file's rests are kept and the added
     * socket stands at the rig's rest, so the character poses.
     */
    @Test
    void testOnRig() {
        Skeleton.Rest handRest = new Skeleton.Rest(new Vector3f(0, 0.5f, 0), new Quaternionf());
        Skeleton.Rest atParent = new Skeleton.Rest(new Vector3f(), new Quaternionf());
        // One vertex on the file's bone 1, the hand
        ImportedCharacter.Part part =
                new ImportedCharacter.Part(
                        "arm",
                        new float[14],
                        new int[] {1, 0, 0, 0},
                        new float[] {1, 0, 0, 0},
                        new int[] {0, 0, 0},
                        -1,
                        new Vector3f(),
                        new Vector3f());
        ImportedCharacter character =
                new ImportedCharacter(
                        "arm",
                        BEFORE_SOCKET,
                        Map.of("root", atParent, "hips", atParent, "hand", handRest),
                        List.of(part),
                        List.of(),
                        List.of(),
                        List.of());

        ImportedCharacter placed = character.onRig(rig());
        Assertions.assertEquals(rig().id(), placed.rig().id());
        Assertions.assertEquals(
                3, placed.parts().getFirst().joints()[0], "The hand is 3rd in the rig");
        Assertions.assertEquals(handRest, placed.rest().get("hand"), "The file's rests stay");
        Assertions.assertEquals(
                new Vector3f(0.2f, 0, 0),
                placed.rest().get("socket.hip").translation(),
                "The added socket takes the rig's rest");
        Assertions.assertDoesNotThrow(placed::skeleton);
    }
}
