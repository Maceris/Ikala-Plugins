package com.ikalagaming.factory.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.sim.BlockShape;

import org.junit.jupiter.api.Test;

import java.util.Map;

/** Tests for looking up block shapes by name and facing. */
class TestBlockShapes {

    /** Stairs facing north. */
    private static final BlockShape STAIRS = BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8);

    /** A table with stairs and stone. */
    private static final BlockShapes SHAPES =
            BlockShapes.of(Map.of("t:stairs", STAIRS, "t:stone", BlockShape.FULL));

    /**
     * A block facing some way.
     *
     * @param name The block's name.
     * @param facing Its facing.
     * @return The block.
     */
    private static Block facing(String name, String facing) {
        final Node state = new Node();
        state.add(BlockShapes.KEY_FACING, facing);
        return new Block(name, state);
    }

    /** A block's facing turns its shape; without one, or with an odd one, it faces north. */
    @Test
    void testFacing() {
        assertEquals(STAIRS, SHAPES.shape(new Block("t:stairs", null)));
        assertEquals(STAIRS, SHAPES.shape(facing("t:stairs", "north")));
        assertEquals(STAIRS.turned(1), SHAPES.shape(facing("t:stairs", "east")));
        assertEquals(STAIRS.turned(2), SHAPES.shape(facing("t:stairs", "south")));
        assertEquals(STAIRS.turned(3), SHAPES.shape(facing("t:stairs", "west")));
        assertEquals(STAIRS, SHAPES.shape(facing("t:stairs", "up")));
    }

    /** Air is empty, and a block the table doesn't name is full. */
    @Test
    void testAirAndUnknown() {
        assertSame(BlockShape.EMPTY, SHAPES.shape(World.AIR));
        assertSame(BlockShape.FULL, SHAPES.shape(new Block("t:mystery", null)));
        assertTrue(SHAPES.contains(World.AIR_NAME));
        assertTrue(SHAPES.names().contains("t:stone"));
        assertFalse(SHAPES.contains("t:mystery"));
    }
}
