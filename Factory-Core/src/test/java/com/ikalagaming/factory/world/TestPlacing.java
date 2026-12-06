package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;

import org.junit.jupiter.api.Test;

import java.util.Set;

/** Tests for {@link Placing}. */
class TestPlacing {

    private static final String STONE = "test:stone";
    private static final String TUFT = "test:tuft";
    private static final String WATER = "test:water";

    private static final Placing RULES = new Placing(Set.of(STONE, TUFT), Set.of(TUFT, WATER));

    /** Air, fluids and replaceable blocks are replaced; other blocks aren't. */
    @Test
    void testReplaceable() {
        assertTrue(RULES.replaceable(World.AIR_NAME));
        assertTrue(RULES.replaceable(TUFT));
        assertTrue(RULES.replaceable(WATER));
        assertFalse(RULES.replaceable(STONE));
        assertTrue(RULES.placeable(STONE));
        assertFalse(RULES.placeable(WATER));
    }

    /** A block goes beside the face aimed at, or into the aimed cell when that is replaceable. */
    @Test
    void testTarget() {
        final Aim.Hit top = new Aim.Hit(0, -1, 0, Aim.UP, Fixed.ONE);
        final Placing.BlockNames open = (x, y, z) -> y < 0 ? STONE : World.AIR_NAME;
        assertEquals(new Placing.Target(0, 0, 0), RULES.target(top, open));

        final Placing.BlockNames tufted = (x, y, z) -> y < 0 ? STONE : TUFT;
        assertEquals(new Placing.Target(0, 0, 0), RULES.target(top, tufted));
        // Aiming at the tuft itself takes its place
        final Aim.Hit tuft = new Aim.Hit(0, 0, 0, Aim.UP, Fixed.ONE);
        assertEquals(new Placing.Target(0, 0, 0), RULES.target(tuft, tufted));

        final Placing.BlockNames full = (x, y, z) -> STONE;
        assertNull(RULES.target(top, full));
        // Unknown blocks, like a chunk not yet sent, take nothing
        final Placing.BlockNames unknown = (x, y, z) -> y < 0 ? STONE : null;
        assertNull(RULES.target(top, unknown));
    }

    /** A block can go under a player's feet but not into their box. */
    @Test
    void testOverlaps() {
        final Movement player =
                Movement.at(MoveMode.WALKING, Fixed.ONE / 2, Fixed.ONE, Fixed.ONE / 2);
        assertFalse(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 0, 0), player));
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 1, 0), player));
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 2, 0), player));
        assertFalse(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 3, 0), player));
        assertFalse(Placing.overlaps(BlockShape.FULL, new Placing.Target(1, 1, 0), player));
        assertFalse(Placing.overlaps(BlockShape.EMPTY, new Placing.Target(0, 1, 0), player));
        // Standing across a cell edge, both cells are taken
        final Movement across = Movement.at(MoveMode.WALKING, Fixed.ONE, Fixed.ONE, Fixed.ONE / 2);
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(0, 1, 0), across));
        assertTrue(Placing.overlaps(BlockShape.FULL, new Placing.Target(1, 1, 0), across));
        // A top slab in the cell under the feet stays below them
        final BlockShape topSlab = BlockShape.of(0, 8, 0, 16, 16, 16);
        assertFalse(Placing.overlaps(topSlab, new Placing.Target(0, 0, 0), player));
        assertTrue(Placing.overlaps(topSlab, new Placing.Target(0, 2, 0), player));
    }

    /** One place every 0.2 s. */
    @Test
    void testRepeat() {
        assertEquals(12, Placing.REPEAT_FRAMES);
    }
}
