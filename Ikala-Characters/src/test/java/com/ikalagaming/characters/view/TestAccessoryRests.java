package com.ikalagaming.characters.view;

import com.ikalagaming.characters.data.DataFormat;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.JsonText;
import com.ikalagaming.characters.data.Report;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.design.WearRules;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Skeleton;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tests for {@link AccessoryRests}: accessories move out to rest on the body parts and clothing
 * worn under them.
 *
 * @author Ches Burks
 */
class TestAccessoryRests {
    /** How near two floats must be to count as equal. */
    private static final float EPSILON = 1e-5f;

    /** Floats per vertex in a part. */
    private static final int STRIDE = 14;

    /**
     * A torso and an arm with a shirt, a jacket and a cape over them, and a back socket resting on
     * the torso; the torso is 0.1 m thick, and 0.08 m on the small variant.
     */
    private static final String PLAN =
            """
            { "id": "t:plan", "rig": "t:rig",
              "variants": [{ "id": "male" }, { "id": "small", "radii": { "torso": 0.08 } }],
              "slots": [ { "id": "torso", "bones": ["chest"], "clothed": true, "radius": 0.1 },
                         { "id": "upperArm.L", "bones": ["upperarm.L"], "clothed": true,
                           "radius": 0.05 },
                         { "id": "head", "bones": ["head"], "radius": 0.06 } ],
              "layers": [
                { "id": "shirt", "covers": ["torso", "upperArm.L"], "order": 10, "standoff": 0.1,
                  "reach": 0.25 },
                { "id": "jacket", "covers": ["torso"], "order": 20, "standoff": 0.2 },
                { "id": "cape", "covers": ["torso"], "order": 40, "standoff": 0.1 },
                { "id": "hood", "covers": ["head"], "order": 40, "standoff": 0.3 } ],
              "forms": [ { "id": "tight", "share": 0 }, { "id": "bulky", "share": 0.45 } ],
              "sockets": [
                { "id": "back", "bone": "socket.back", "type": "back.large",
                  "rests": { "slot": "torso", "out": [0, 0, -2] } },
                { "id": "grip.R", "bone": "hand.R", "type": "grip.1h" },
                { "id": "head_top", "bone": "socket.head_top", "type": "head_top",
                  "rests": { "slot": "head", "out": [0, 1, 0], "grows": ["x", "z"] } },
                { "id": "horns", "bone": "head", "type": "horns",
                  "rests": { "slot": "head", "out": [0, 1, 0] } } ] }
            """;

    /** Collects the problems reading reports. */
    private static final class Collect implements Report {
        /** The problems reported. */
        final List<String> problems = new ArrayList<>();

        @Override
        public void error(String path, String message) {
            problems.add(path + ": " + message);
        }

        @Override
        public void warning(String path, String message) {
            problems.add(path + ": " + message);
        }
    }

    /**
     * Read a definition that must be valid.
     *
     * @param text Its JSON.
     * @param type Its record class.
     * @param <T> Its type.
     * @return It.
     */
    private static <T extends Record> T read(String text, Class<T> type) {
        Collect report = new Collect();
        T read =
                DataFormat.readDefinition(
                        JsonText.parse(text, error -> Assertions.fail(error.toString())),
                        type,
                        report);
        Assertions.assertTrue(report.problems.isEmpty(), report.problems.toString());
        return read;
    }

    /**
     * A part.
     *
     * @param name Its name.
     * @param fields Its other fields, as JSON members.
     * @return It.
     */
    private static Part part(String name, String fields) {
        return read(
                        """
                { "id": "t:part/%s", "plan": "t:plan", "meshes": { "*": "a.glb#%s" }, %s }
                """
                        .formatted(name, name, fields),
                Part.class);
    }

    /** A plain torso. */
    private static final Part TORSO = part("torso", "\"kind\": \"body\", \"fills\": [\"torso\"]");

    /** A bulky robot torso. */
    private static final Part ROBOT =
            part("robot", "\"kind\": \"body\", \"fills\": [\"torso\"], \"form\": \"bulky\"");

    /** A backpack on the back socket. */
    private static final Part PACK = part("pack", "\"kind\": \"accessory\", \"fits\": [\"back\"]");

    /** A jacket. */
    private static final Part JACKET =
            part("jacket", "\"kind\": \"layer\", \"fills\": [\"jacket\"]");

    /** The back socket. */
    private static BodyPlan.Socket back(BodyPlan plan) {
        return plan.socket("back");
    }

    /** On the reference body, nothing moves. */
    @Test
    void bare() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Vector3f push = AccessoryRests.push(plan, back(plan), List.of(TORSO, PACK), "male");
        Assertions.assertEquals(0, push.length(), EPSILON);
    }

    /**
     * A bulky body part moves it out by its form's share of the slot's radius on the variant shown,
     * along the resting direction made unit.
     */
    @Test
    void bulkyBody() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Vector3f push = AccessoryRests.push(plan, back(plan), List.of(ROBOT, PACK), "male");
        Assertions.assertEquals(-0.045f, push.z, EPSILON);
        Assertions.assertEquals(0, push.x, EPSILON);
        Vector3f small = AccessoryRests.push(plan, back(plan), List.of(ROBOT, PACK), "small");
        Assertions.assertEquals(-0.036f, small.z, EPSILON);
    }

    /** A body part's own standoff takes the place of its form's offset. */
    @Test
    void ownStandoff() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part slim =
                part(
                        "slim",
                        "\"kind\": \"body\", \"fills\": [\"torso\"], \"form\": \"bulky\","
                                + " \"standoff\": { \"torso\": 0.35 }");
        Assertions.assertEquals(
                0.35f, AccessoryRests.standoff(plan, "torso", List.of(slim)), EPSILON);
        // Clothing over it is pushed out only as far as the part stands out
        Assertions.assertEquals(
                0.55f, AccessoryRests.standoff(plan, "torso", List.of(slim, JACKET)), EPSILON);
    }

    /**
     * Clothing is pushed out over each slot by how far the body part there stands out: its own
     * measure, else its form's share, as a share of the bulkiest form's.
     */
    @Test
    void clothingShares() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part slim =
                part(
                        "slim",
                        "\"kind\": \"body\", \"fills\": [\"torso\", \"head\"], \"form\":"
                                + " \"bulky\", \"standoff\": { \"torso\": 0.15 }");
        Map<String, Float> standoffs = WearRules.slotStandoffs(plan, List.of(slim, JACKET));
        Assertions.assertEquals(Map.of("torso", 0.15f, "head", 0.45f), standoffs);
        Map<String, Float> shares = PartForms.shares(plan, standoffs);
        Assertions.assertEquals(1f / 3, shares.get("torso"), EPSILON);
        Assertions.assertEquals(1f, shares.get("head"), EPSILON);
        // The reference body pushes nothing
        Assertions.assertTrue(WearRules.slotStandoffs(plan, List.of(TORSO)).isEmpty());
    }

    /**
     * A body part's standoffs by side give each of the slot's sides, the furthest of the worn
     * parts' on that side, a part without sides counting with its standoff over the slot; slots
     * without sides are given whole only.
     */
    @Test
    void clothingSides() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part lumpy =
                part(
                        "lumpy",
                        "\"kind\": \"body\", \"fills\": [\"torso\", \"head\"], \"form\":"
                                + " \"bulky\", \"standoff\": { \"torso\": 0.3 },"
                                + " \"standoffSides\": { \"torso\": { \"left\": 0.3,"
                                + " \"ventral\": 0.1 } }");
        Map<String, Float> standoffs = WearRules.slotStandoffs(plan, List.of(lumpy, JACKET));
        Assertions.assertEquals(
                Map.of(
                        "torso", 0.3f,
                        "torso:ventral", 0.1f,
                        "torso:dorsal", 0.3f,
                        "torso:left", 0.3f,
                        "torso:right", 0.3f,
                        "head", 0.45f),
                standoffs);
        // A side measured as 0 stays, so clothing there isn't pushed by the slot's standoff
        Part flat =
                part(
                        "flat",
                        "\"kind\": \"body\", \"fills\": [\"torso\"], \"standoff\": { \"torso\":"
                                + " 0.2 }, \"standoffSides\": { \"torso\": { \"right\": 0 } }");
        Map<String, Float> shares =
                PartForms.shares(plan, WearRules.slotStandoffs(plan, List.of(flat)));
        Assertions.assertEquals(0f, shares.get("torso:right"), EPSILON);
        Assertions.assertEquals(0.2f / 0.45f, shares.get("torso:left"), EPSILON);
    }

    /**
     * A body part overhanging a slot it doesn't fill pushes clothing there by its own standoff for
     * that slot only, not its standoff for any slot.
     */
    @Test
    void overhang() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part arm =
                part(
                        "arm",
                        "\"kind\": \"body\", \"fills\": [\"upperArm.L\"], \"standoff\": {"
                                + " \"*\": 0.3, \"torso\": 0.07 }, \"standoffSides\": {"
                                + " \"torso\": { \"left\": 0.07, \"right\": 0, \"ventral\": 0,"
                                + " \"dorsal\": 0 } }");
        Map<String, Float> standoffs = WearRules.slotStandoffs(plan, List.of(TORSO, arm));
        Assertions.assertEquals(0.07f, standoffs.get("torso"), EPSILON);
        Assertions.assertEquals(0.07f, standoffs.get("torso:left"), EPSILON);
        Assertions.assertEquals(0f, standoffs.get("torso:right"), EPSILON);
        Assertions.assertEquals(0.3f, standoffs.get("upperArm.L"), EPSILON);
        // Without a standoff of its own for the torso, "*" doesn't reach it
        Part plain =
                part(
                        "plain",
                        "\"kind\": \"body\", \"fills\": [\"upperArm.L\"], \"standoff\": {"
                                + " \"*\": 0.3 }");
        Assertions.assertFalse(
                WearRules.slotStandoffs(plan, List.of(TORSO, plain)).containsKey("torso"));
    }

    /** Clothing sits over the body part, so the two add, the thickest layer winning. */
    @Test
    void clothingOverForm() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part cape = part("cape", "\"kind\": \"layer\", \"fills\": [\"cape\"]");
        Assertions.assertEquals(
                0.2f, AccessoryRests.standoff(plan, "torso", List.of(TORSO, JACKET)), EPSILON);
        Assertions.assertEquals(
                0.65f,
                AccessoryRests.standoff(plan, "torso", List.of(ROBOT, JACKET, cape)),
                EPSILON);
        Part puffy =
                part(
                        "puffy",
                        "\"kind\": \"layer\", \"fills\": [\"jacket\"],"
                                + " \"standoff\": { \"*\": 0.5 }");
        Assertions.assertEquals(
                0.5f, AccessoryRests.standoff(plan, "torso", List.of(TORSO, puffy)), EPSILON);
    }

    /**
     * A bulky body part locks out, in the editor only, layers covering its slots that fit over only
     * thinner forms, but not one leaving those slots uncovered, like a tight t-shirt over bulky
     * arms, nor one without a limit.
     */
    @Test
    void sizeLocks() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part bulky =
                part(
                        "bulky",
                        "\"kind\": \"body\", \"fills\": [\"upperArm.L\"], \"form\": \"bulky\"");
        Part tights =
                part(
                        "tights",
                        "\"kind\": \"layer\", \"fills\": [\"shirt\"], \"fitsOver\": \"tight\"");
        Part tee =
                part(
                        "tee",
                        "\"kind\": \"layer\", \"fills\": [\"shirt\"], \"covers\": [\"torso\"],"
                                + " \"fitsOver\": \"tight\"");
        Part roomy =
                part(
                        "roomy",
                        "\"kind\": \"layer\", \"fills\": [\"shirt\"], \"fitsOver\": \"bulky\"");
        Assertions.assertTrue(WearRules.locksOut(plan, bulky, tights));
        Assertions.assertTrue(WearRules.lockedOut(plan, tights, bulky));
        Assertions.assertFalse(WearRules.lockedOut(plan, bulky, tee));
        Assertions.assertFalse(WearRules.lockedOut(plan, bulky, roomy));
        Assertions.assertFalse(WearRules.lockedOut(plan, bulky, JACKET));
        Assertions.assertFalse(WearRules.lockedOut(plan, TORSO, tights));
        // Locks are the editor's: they aren't clashes, so a game wears the tights anyway
        Assertions.assertFalse(WearRules.clash(plan, bulky, tights));
        Assertions.assertEquals(Set.of("torso"), tee.coveredSlots(plan));
    }

    /** Clothing on other slots, or hidden by another part, doesn't count. */
    @Test
    void otherAndHiddenClothing() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part hood = part("hood", "\"kind\": \"layer\", \"fills\": [\"hood\"]");
        Assertions.assertEquals(
                0, AccessoryRests.standoff(plan, "torso", List.of(TORSO, hood)), EPSILON);
        Part bare =
                part(
                        "harness",
                        "\"kind\": \"accessory\", \"fits\": [\"back\"], \"hidesLayers\":"
                                + " [\"jacket\"]");
        Assertions.assertEquals(
                0, AccessoryRests.standoff(plan, "torso", List.of(TORSO, JACKET, bare)), EPSILON);
    }

    /** A socket with no resting place, or none at all, leaves it where it is. */
    @Test
    void noRest() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Assertions.assertEquals(
                0,
                AccessoryRests.push(plan, plan.socket("grip.R"), List.of(ROBOT), "male").length(),
                EPSILON);
        Assertions.assertEquals(
                0, AccessoryRests.push(plan, null, List.of(ROBOT), "male").length());
    }

    /**
     * A wolf's head, standing far out at its snout but only a little higher and wider at its crown,
     * raises a hat by how much higher it is there rather than by its standoff, and widens it along
     * the axes the socket's rest grows along; a socket whose rest doesn't grow moves it only.
     */
    @Test
    void headRests() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Part wolf =
                part(
                        "wolf",
                        "\"kind\": \"body\", \"fills\": [\"head\"], \"standoff\": {"
                                + " \"head\": 1.7 }, \"rests\": { \"head_top\": { \"out\":"
                                + " 0.4, \"scale\": [1.3, 1.1, 1.2] }, \"horns\": {"
                                + " \"out\": 0.4, \"scale\": [2, 2, 2] } }");
        BodyPlan.Socket top = plan.socket("head_top");
        AccessoryRests.Resting hat = AccessoryRests.resting(plan, top, List.of(wolf), "male");
        Assertions.assertEquals(0.024f, hat.push().y(), EPSILON);
        Assertions.assertEquals(new Vector3f(1.3f, 1, 1.2f), hat.scale());
        AccessoryRests.Resting horns =
                AccessoryRests.resting(plan, plan.socket("horns"), List.of(wolf), "male");
        Assertions.assertEquals(new Vector3f(1), horns.scale());
        Assertions.assertEquals(0.024f, horns.push().y(), EPSILON);
        // A hood over the head pushes the hat out further, without growing it more
        Part hood = part("hood", "\"kind\": \"layer\", \"fills\": [\"hood\"]");
        AccessoryRests.Resting hooded =
                AccessoryRests.resting(plan, top, List.of(wolf, hood), "male");
        Assertions.assertEquals(0.042f, hooded.push().y(), EPSILON);
        Assertions.assertEquals(hat.scale(), hooded.scale());
        // A head lower at the crown lowers the hat
        Part bald =
                part(
                        "bald",
                        "\"kind\": \"body\", \"fills\": [\"head\"], \"rests\": {"
                                + " \"head_top\": { \"out\": -0.1 } }");
        Assertions.assertEquals(
                -0.006f,
                AccessoryRests.resting(plan, top, List.of(bald), "male").push().y(),
                EPSILON);
        // The reference head leaves it where it was fitted
        Part head = part("head", "\"kind\": \"body\", \"fills\": [\"head\"]");
        Assertions.assertSame(
                AccessoryRests.Resting.NONE,
                AccessoryRests.resting(plan, top, List.of(head), "male"));
    }

    /**
     * A rested mesh grows about its socket, the bone with the most weight over it, after moving.
     */
    @Test
    void rested() {
        Skeleton skeleton =
                new Skeleton(
                        new Rig(
                                Id.parse("t:rig"),
                                List.of(
                                        new Rig.Bone("root", null, Rig.BoneKind.DEFORM),
                                        new Rig.Bone("socket", "root", Rig.BoneKind.SOCKET))),
                        Map.of(
                                "root",
                                new Skeleton.Rest(new Vector3f(), new Quaternionf()),
                                "socket",
                                new Skeleton.Rest(new Vector3f(0, 1, 0), new Quaternionf())));
        float[] vertices = new float[STRIDE];
        vertices[0] = 0.1f;
        vertices[1] = 1;
        vertices[4] = 1;
        ImportedCharacter.Part mesh =
                new ImportedCharacter.Part(
                        "hat",
                        vertices,
                        new int[] {1, 0, 0, 0},
                        new float[] {1, 0, 0, 0},
                        new int[0],
                        -1,
                        new Vector3f(0.1f, 1, 0),
                        new Vector3f(0.1f, 1, 0));
        AccessoryRests.Resting resting =
                new AccessoryRests.Resting(new Vector3f(0, 0.05f, 0), new Vector3f(2, 1, 1));
        ImportedCharacter.Part rested = AccessoryRests.rested(mesh, resting, skeleton);
        Assertions.assertEquals(0.2f, rested.vertices()[0], EPSILON);
        Assertions.assertEquals(1.05f, rested.vertices()[1], EPSILON);
        Assertions.assertEquals(1, rested.vertices()[4], EPSILON);
        Assertions.assertSame(
                mesh, AccessoryRests.rested(mesh, AccessoryRests.Resting.NONE, skeleton));
    }

    /** An accessory goes on the first socket it fits, by name or type. */
    @Test
    void socketOf() {
        BodyPlan plan = read(PLAN, BodyPlan.class);
        Assertions.assertEquals("back", AccessoryRests.socketOf(plan, PACK).id());
        Part sword = part("sword", "\"kind\": \"accessory\", \"fits\": [\"grip.1h\"]");
        Assertions.assertEquals("grip.R", AccessoryRests.socketOf(plan, sword).id());
        Assertions.assertEquals("back", plan.socketOnBone("socket.back").id());
    }

    /** Moving a mesh moves its vertices and bounds; no move gives the same mesh. */
    @Test
    void moved() {
        float[] vertices = new float[2 * STRIDE];
        vertices[STRIDE] = 1;
        ImportedCharacter.Part mesh =
                new ImportedCharacter.Part(
                        "pack",
                        vertices,
                        new int[8],
                        new float[8],
                        new int[0],
                        -1,
                        new Vector3f(),
                        new Vector3f(1, 0, 0));
        Assertions.assertSame(mesh, AccessoryRests.moved(mesh, new Vector3f()));
        ImportedCharacter.Part moved = AccessoryRests.moved(mesh, new Vector3f(0, 0, -0.06f));
        Assertions.assertEquals(-0.06f, moved.vertices()[2], EPSILON);
        Assertions.assertEquals(1, moved.vertices()[STRIDE], EPSILON);
        Assertions.assertEquals(-0.06f, moved.vertices()[STRIDE + 2], EPSILON);
        Assertions.assertEquals(-0.06f, moved.min().z, EPSILON);
        // The original is left as it was
        Assertions.assertEquals(0, mesh.vertices()[2]);
    }
}
