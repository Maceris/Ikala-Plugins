package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.design.PlayerDesigns;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Tests for turning the game's appearances and movement into characters' terms. */
class TestCharacterLookBuilder {

    /** How close turned directions must be. */
    private static final float EPSILON = 1e-5f;

    /**
     * Where a character faces at a yaw, as a direction.
     *
     * @param yaw The yaw.
     * @return Its +Z turned.
     */
    private static Vector3f forward(int yaw) {
        return CharacterLookBuilder.facing(yaw, new Quaternionf()).transform(new Vector3f(0, 0, 1));
    }

    /** Characters face where the player walks forward: (sin, -cos) of the yaw in x and z. */
    @Test
    void testFacingMatchesForward() {
        for (int yaw : List.of(0, Angle.QUARTER, Angle.HALF, 3 * Angle.QUARTER, 5000)) {
            double radians = yaw * 2 * Math.PI / Angle.TURN;
            Vector3f faced = forward(yaw);
            assertEquals(Math.sin(radians), faced.x, EPSILON, "yaw " + yaw);
            assertEquals(0, faced.y, EPSILON);
            assertEquals(-Math.cos(radians), faced.z, EPSILON, "yaw " + yaw);
        }
    }

    /** Ground speed comes back in meters per second, ignoring falling. */
    @Test
    void testGroundSpeed() {
        long walk = Fixed.perFrame(43, 10);
        Movement moving = new Movement(MoveMode.WALKING, 0, 0, 0, walk, -walk * 3, 0, 0, 0, false);
        assertEquals(4.3f, CharacterLookBuilder.groundSpeed(moving), 0.01f);
    }

    /** Items equip by slot, each in its first state, and bad ids are refused. */
    @Test
    void testEquipment() {
        Appearance appearance =
                Appearance.of("test:design/miner")
                        .withEquipped("head", "test:item/helmet")
                        .withEquipped("mainHand", "test:item/pick");
        Equipment equipment = CharacterLookBuilder.equipment(appearance);
        assertEquals(List.of("head", "mainHand"), List.copyOf(equipment.slots().keySet()));
        Equipment.Equipped head = equipment.slots().get("head");
        assertEquals(Id.parse("test:item/helmet"), head.item());
        assertEquals(null, head.state());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        CharacterLookBuilder.equipment(
                                Appearance.of("test:design/miner")
                                        .withEquipped("head", "Not An Id!")));
    }

    /**
     * A player's own design is worn when it reads against what is loaded, and the game's design
     * otherwise.
     *
     * @throws IOException If the built-in definitions can't be read.
     */
    @Test
    void testPlayerDesign() throws IOException {
        CharacterRegistry registry = BuiltInContent.loadWith(List.of()).registry();
        BodyPlan plan = registry.all(BodyPlan.class).get(0);
        Design own =
                new Design(
                        Id.parse("test:design/own"),
                        plan.id(),
                        plan.variants().get(0).id(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);
        Appearance plain = Appearance.of("test:design/miner");
        assertNull(CharacterLookBuilder.playerDesign(plain, registry));
        Design worn =
                CharacterLookBuilder.playerDesign(
                        plain.withLook(PlayerDesigns.write(own)), registry);
        assertEquals(PlayerDesigns.ID, worn.id());
        assertEquals(plan.id(), worn.plan());
        assertNull(CharacterLookBuilder.playerDesign(plain.withLook("{broken"), registry));
    }

    /**
     * Files read are shared by builds against the same definitions and forgotten when they are
     * reloaded, as a reload may follow a bake.
     *
     * @throws IOException If the built-in definitions can't be read.
     */
    @Test
    void testFilesForgottenOnReload() throws IOException {
        CharacterRegistry first = CharacterRegistry.EMPTY;
        CharacterLookBuilder builder = new CharacterLookBuilder("test", () -> first, Runnable::run);
        Map<Path, ImportedCharacter> files = builder.filesFor(first);
        files.put(Path.of("hat.glb"), null);
        assertSame(files, builder.filesFor(first));
        Map<Path, ImportedCharacter> reloaded =
                builder.filesFor(BuiltInContent.loadWith(List.of()).registry());
        assertNotSame(files, reloaded);
        assertTrue(reloaded.isEmpty());
    }
}
