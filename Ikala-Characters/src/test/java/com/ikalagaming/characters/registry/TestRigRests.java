package com.ikalagaming.characters.registry;

import com.ikalagaming.characters.ArtFixtures;
import com.ikalagaming.characters.TestContent;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Checks;
import com.ikalagaming.characters.definition.Definition;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.gltf.GltfImporter;
import com.ikalagaming.characters.pose.Skeleton;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tests for rigs' rest skeletons: how they are written into a rig file and checked.
 *
 * @author Ches Burks
 */
class TestRigRests {
    /** A rest at the origin, unturned. */
    private static final List<Float> STILL = List.of(0f, 0f, 0f, 0f, 0f, 0f, 1f);

    /**
     * The errors a rig's checks give.
     *
     * @param rig The rig.
     * @return The error messages.
     */
    private static List<String> errors(Rig rig) {
        List<String> errors = new ArrayList<>();
        rig.check(
                new Checks() {
                    @Override
                    public <T extends Definition> T require(
                            @NonNull Class<T> type, @NonNull Id id, @NonNull String path) {
                        return null;
                    }

                    @Override
                    public <T extends Definition> List<T> all(@NonNull Class<T> type) {
                        return List.of();
                    }

                    @Override
                    public void error(@NonNull String path, @NonNull String message) {
                        errors.add(message);
                    }

                    @Override
                    public void warning(@NonNull String path, @NonNull String message) {
                        // Only errors are looked at
                    }
                });
        return errors;
    }

    /** Each bone line gets its rest, replacing an old one, and other lines are kept. */
    @Test
    void testWithRest() {
        List<String> lines =
                List.of(
                        "// A rig",
                        "{",
                        "  \"bones\": [",
                        "    {\"name\": \"root\", \"rest\": [9, 9, 9, 0, 0, 0, 1]},",
                        "    {\"name\": \"face.brow\", \"parent\": \"root\", \"kind\": \"shape\"}",
                        "  ]",
                        "}");
        Map<String, Skeleton.Rest> rest =
                Map.of(
                        "root",
                        new Skeleton.Rest(new Vector3f(0, 1.25f, -0f), new Quaternionf()),
                        "face.brow",
                        new Skeleton.Rest(
                                new Vector3f(0.123_456_7f, 0, 0),
                                new Quaternionf(0, 0.707_106_77f, 0.707_106_77f, 0)));
        List<String> written = RigRests.withRest(lines, rest);
        Assertions.assertEquals(lines.get(0), written.get(0));
        Assertions.assertEquals(
                "    {\"name\": \"root\", \"rest\": [0, 1.25, 0, 0, 0, 0, 1]},", written.get(3));
        Assertions.assertEquals(
                "    {\"name\": \"face.brow\", \"parent\": \"root\", \"kind\": \"shape\", \"rest\":"
                        + " [0.123457, 0, 0, 0, 0.707107, 0.707107, 0]}",
                written.get(4));
        Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> RigRests.withRest(lines, Map.of("root", rest.get("root"))));
    }

    /** A rig gives a rest for every bone or none, each of seven numbers. */
    @Test
    void testRestChecks() {
        Id id = Id.parse("test:rig/two");
        Rig none =
                new Rig(
                        id,
                        List.of(
                                new Rig.Bone("root", null, Rig.BoneKind.DEFORM),
                                new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM)));
        Assertions.assertEquals(List.of(), errors(none));
        Assertions.assertFalse(none.hasRest());
        Assertions.assertThrows(IllegalStateException.class, none::rest);

        Rig all =
                new Rig(
                        id,
                        List.of(
                                new Rig.Bone("root", null, Rig.BoneKind.DEFORM, STILL),
                                new Rig.Bone(
                                        "hips",
                                        "root",
                                        Rig.BoneKind.DEFORM,
                                        List.of(0f, 1f, 0f, 0f, 0f, 0f, 2f))));
        Assertions.assertEquals(List.of(), errors(all));
        Assertions.assertTrue(all.hasRest());
        // Rotations are normalized as they are read
        Assertions.assertEquals(1, all.rest().get("hips").rotation().w(), 1e-6);
        Assertions.assertEquals(1, all.skeleton().size() - 1);

        Rig some =
                new Rig(
                        id,
                        List.of(
                                new Rig.Bone("root", null, Rig.BoneKind.DEFORM, STILL),
                                new Rig.Bone("hips", "root", Rig.BoneKind.DEFORM)));
        Assertions.assertEquals(1, errors(some).size(), errors(some).toString());

        Rig tooShort =
                new Rig(
                        id,
                        List.of(new Rig.Bone("root", null, Rig.BoneKind.DEFORM, List.of(0f, 0f))));
        Assertions.assertEquals(1, errors(tooShort).size(), errors(tooShort).toString());
    }

    /**
     * Writing a body's rest into the biped's rig file, as writeRigRest does after the mannequin is
     * rebuilt, gives the rig the body's rest skeleton: here a mannequin a tenth smaller than the
     * rig.
     */
    @Test
    void testRestFromBody(@TempDir Path folder) throws IOException {
        CharacterRegistry builtIn = TestContent.builtIn();
        Rig biped = builtIn.get(Rig.class, Id.parse("ikala:rig/biped"));
        BodyPlan plan = builtIn.get(BodyPlan.class, Id.parse("ikala:biped"));
        Path body = folder.resolve("body.glb");
        ArtFixtures.mannequin(biped, plan, 0.9f).write(body);
        Path rigFile = folder.resolve("rig/biped.json");
        Files.createDirectories(rigFile.getParent());
        Files.copy(
                TestContent.resource("/" + BuiltInContent.RESOURCE_FOLDER + "/rig/biped.json"),
                rigFile);

        RigRests.main(new String[] {rigFile.toString(), body.toString()});

        CharacterLoader.Result result =
                CharacterLoader.load(
                        List.of(new ContentSource(BuiltInContent.NAMESPACE, folder, "test")));
        Rig written = result.registry().get(Rig.class, biped.id());
        Assertions.assertNotNull(written, result.problems().toString());
        Map<String, Skeleton.Rest> file = GltfImporter.read(body).rest();
        Assertions.assertEquals(file.keySet(), written.rest().keySet());
        written.rest()
                .forEach(
                        (bone, rest) -> {
                            Skeleton.Rest want = file.get(bone);
                            float moved = rest.translation().distance(want.translation());
                            Assertions.assertTrue(moved < 1e-5f, bone + " moved " + moved);
                            float turn =
                                    new Quaternionf(rest.rotation())
                                            .dot(new Quaternionf(want.rotation()));
                            Assertions.assertEquals(1, Math.abs(turn), 1e-5f, bone + " turned");
                        });
        // The body is smaller than the rig, so the rest did change
        Assertions.assertNotEquals(
                biped.rest().get("hips").translation(), written.rest().get("hips").translation());
    }
}
