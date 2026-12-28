package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.ecs.Query;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests for keeping and placing the other players the server sends. */
class TestOtherPlayers {

    /** A design. */
    private static final Appearance MINER = Appearance.of("test:design/miner");

    /** The players. */
    private final OtherPlayers players = new OtherPlayers();

    /**
     * A player at a place.
     *
     * @param entity Their entity on the server.
     * @param x Where, in meters.
     * @param yaw Which way they face.
     * @return Them.
     */
    private static PlayerState.Other at(long entity, double x, int yaw) {
        return new PlayerState.Other(
                entity,
                new Movement(
                        MoveMode.WALKING,
                        Math.round(x * Fixed.ONE),
                        0,
                        0,
                        Fixed.ONE / 10,
                        0,
                        0,
                        yaw,
                        0,
                        true));
    }

    /**
     * Where the one drawn player is.
     *
     * @return Their movement.
     */
    private Movement drawn() {
        final List<Movement> found = new ArrayList<>();
        players.getWorld()
                .each(
                        Query.of(PlayerSimulation.MOVEMENT),
                        entity ->
                                found.add(
                                        players.getWorld().get(PlayerSimulation.MOVEMENT, entity)));
        assertEquals(1, found.size());
        return found.getFirst();
    }

    /** The server's ids find both the others and the player, whose drawn entity is another. */
    @Test
    void testFindsPlayersByTheServersIds() {
        final Movement own = at(7, 3, 0).movement();
        players.setSelf(7);
        final long placed = players.placeSelf(own);
        players.onState(10, List.of(at(placed + 100, 1, 0)), 10);
        assertEquals(own, players.drawnMovement(7, own));
        assertEquals(
                Fixed.ONE, players.drawnMovement(placed + 100, own).x(), "Another player's own");
        assertNull(players.drawnMovement(placed + 50, own));
    }

    /** Players are drawn two frames behind the newest state, between the states around then. */
    @Test
    void testDrawnInThePast() {
        for (long frame = 10; frame <= 20; ++frame) {
            players.onState(frame, List.of(at(5, frame * 0.1, 0)), frame + 3);
        }
        players.update(23.5);
        // 23.5 less a lead of 3 and a delay of 2 is frame 18.5
        assertEquals(1.85, (double) drawn().x() / Fixed.ONE, 1e-4);
        players.update(30);
        assertEquals(2.0, (double) drawn().x() / Fixed.ONE, 1e-4, "held at the newest");
        players.update(25);
        assertEquals(2.0, (double) drawn().x() / Fixed.ONE, 1e-4, "never back in time");
    }

    /** States out of order are ignored; players missing from the newest are removed. */
    @Test
    void testComingAndGoing() {
        players.onState(10, List.of(at(5, 1, 0), at(7, 2, 0)), 12);
        players.onState(9, List.of(at(5, 9, 0)), 12);
        assertEquals(2, players.count());
        players.onState(11, List.of(at(7, 2, 0)), 13);
        assertEquals(1, players.count());
        assertEquals(1, players.getWorld().entityCount());
    }

    /** Looks are applied whether they come before or after the player does. */
    @Test
    void testLooks() {
        players.setSelf(1);
        players.onLook(5, MINER);
        players.onLook(1, MINER.withEquipped("head", "test:item/helmet"));
        players.onState(10, List.of(at(5, 1, 0)), 12);
        players.onState(11, List.of(at(5, 1, 0), at(7, 2, 0)), 13);
        players.onLook(7, MINER);
        final List<Appearance> looks = new ArrayList<>();
        players.getWorld()
                .each(
                        Query.of(Appearance.COMPONENT),
                        entity -> looks.add(players.getWorld().get(Appearance.COMPONENT, entity)));
        assertEquals(List.of(MINER, MINER), looks);
        assertEquals("test:item/helmet", players.ownLook().equipment().get("head"));
        players.clear();
        assertNull(players.ownLook());
    }

    /**
     * The player is placed among the others, where the camera says, with their own look, but isn't
     * counted or listed with them.
     */
    @Test
    void testSelf() {
        players.setSelf(1);
        players.onLook(1, MINER);
        final Movement here = at(1, 3, 0).movement();
        final long self = players.placeSelf(here);
        assertEquals(self, players.selfEntity());
        assertEquals(here, players.getWorld().get(PlayerSimulation.MOVEMENT, self));
        assertEquals(MINER, players.getWorld().get(Appearance.COMPONENT, self));
        assertEquals(self, players.placeSelf(at(1, 4, 0).movement()), "placed again, not made");
        final Appearance helmeted = MINER.withEquipped("head", "test:item/helmet");
        players.onLook(1, helmeted);
        assertEquals(helmeted, players.getWorld().get(Appearance.COMPONENT, self));
        assertEquals(0, players.count());
        assertEquals(List.of(), players.drawn());
        players.clear();
        assertEquals(-1, players.selfEntity());
        assertFalse(players.getWorld().isAlive(self));
    }

    /** Turning goes the short way round, and a jump too far to walk is placed, not slid. */
    @Test
    void testBetween() {
        final Movement a = at(1, 0, Angle.TURN - 100).movement();
        final Movement b = at(1, 0.2, 100).movement();
        assertEquals(0, OtherPlayers.between(a, b, 0.5).yaw());
        final Movement far = at(1, OtherPlayers.SNAP_METERS + 1, 0).movement();
        assertEquals(far, OtherPlayers.between(a, far, 0.25));
    }
}
