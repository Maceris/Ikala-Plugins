package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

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
}
