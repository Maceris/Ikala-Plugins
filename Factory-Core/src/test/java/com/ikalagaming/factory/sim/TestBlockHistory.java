package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** Tests for stepping against the blocks as they were at a frame. */
class TestBlockHistory {

    /** Everything is solid now. */
    private static final BlockView NOW = BlockView.SOLID;

    /**
     * A change stamped F happened after movement in F, so F still sees the old block and F + 1 the
     * new one; forgetting it leaves the blocks as they are now.
     */
    @Test
    void testStamp() {
        final BlockHistory history = new BlockHistory();
        history.record(1, 2, 3, 10, BlockShape.EMPTY);
        final BlockHistory.AtFrame view = new BlockHistory.AtFrame(NOW, history);
        view.setFrame(10);
        assertEquals(BlockShape.EMPTY, view.shape(1, 2, 3));
        view.setFrame(11);
        assertEquals(BlockShape.FULL, view.shape(1, 2, 3));
        // Other blocks are as they are now
        view.setFrame(10);
        assertEquals(BlockShape.FULL, view.shape(1, 2, 4));
        history.forgetBefore(11);
        assertEquals(0, history.size());
        assertEquals(BlockShape.FULL, view.shape(1, 2, 3));
    }

    /** With several changes to one block, a frame sees the block as it was before the next one. */
    @Test
    void testSeveralChanges() {
        final BlockHistory history = new BlockHistory();
        // Air until a block was placed at 5, which was broken again at 8
        history.record(0, 0, 0, 5, BlockShape.EMPTY);
        history.record(0, 0, 0, 8, BlockShape.FULL);
        final BlockHistory.AtFrame view = new BlockHistory.AtFrame(BlockView.EMPTY, history);
        view.setFrame(4);
        assertEquals(BlockShape.EMPTY, view.shape(0, 0, 0));
        view.setFrame(6);
        assertEquals(BlockShape.FULL, view.shape(0, 0, 0));
        view.setFrame(8);
        assertEquals(BlockShape.FULL, view.shape(0, 0, 0));
        view.setFrame(9);
        assertEquals(BlockShape.EMPTY, view.shape(0, 0, 0));
        history.forgetBefore(6);
        assertEquals(1, history.size());
        view.setFrame(7);
        assertEquals(BlockShape.FULL, view.shape(0, 0, 0));
    }

    /** A change keeps the outline before beside the shape, for aiming in a replayed frame. */
    @Test
    void testOutlines() {
        final BlockShape tuft = BlockShape.of(2, 0, 2, 14, 13, 14);
        final BlockHistory history = new BlockHistory();
        history.record(0, 0, 0, 5, BlockShape.EMPTY, tuft);
        final BlockHistory.AtFrame view = new BlockHistory.AtFrame(NOW, history);
        view.setFrame(5);
        assertEquals(BlockShape.EMPTY, view.shape(0, 0, 0));
        assertEquals(tuft, view.outline(0, 0, 0));
        view.setFrame(6);
        assertEquals(BlockShape.FULL, view.outline(0, 0, 0));
        // Read from a view, the climbable faces before come too
        final BlockView ladder =
                new BlockView() {
                    @Override
                    public BlockShape shape(int x, int y, int z) {
                        return BlockShape.EMPTY;
                    }

                    @Override
                    public int climbFaces(int x, int y, int z) {
                        return 1 << Aim.NORTH;
                    }
                };
        history.record(2, 0, 0, 5, ladder);
        view.setFrame(5);
        assertEquals(1 << Aim.NORTH, view.climbFaces(2, 0, 0));
        assertEquals(0, view.climbFaces(0, 0, 0));
        view.setFrame(6);
        assertEquals(0, view.climbFaces(2, 0, 0));
        // Recorded without one, the outline before was the shape
        history.record(1, 0, 0, 5, BlockShape.EMPTY);
        view.setFrame(5);
        assertEquals(BlockShape.EMPTY, view.outline(1, 0, 0));
    }

    /** Whether a block was a fluid, and could be held on to, is as it was in the frame. */
    @Test
    void testFluidAndHold() {
        final BlockView water =
                new BlockView() {
                    @Override
                    public BlockShape shape(int x, int y, int z) {
                        return BlockShape.EMPTY;
                    }

                    @Override
                    public boolean fluid(int x, int y, int z) {
                        return true;
                    }

                    @Override
                    public boolean holds(int x, int y, int z) {
                        return false;
                    }
                };
        final BlockHistory history = new BlockHistory();
        // Water froze at 5, over blocks that are now all solid
        history.record(0, 0, 0, 5, water);
        final BlockHistory.AtFrame view = new BlockHistory.AtFrame(NOW, history);
        view.setFrame(5);
        assertTrue(view.fluid(0, 0, 0));
        assertFalse(view.holds(0, 0, 0));
        assertFalse(view.fluid(1, 0, 0));
        assertTrue(view.holds(1, 0, 0));
        view.setFrame(6);
        assertFalse(view.fluid(0, 0, 0));
        assertTrue(view.holds(0, 0, 0));
        // Blocks that didn't change answer as they are now
        final BlockHistory.AtFrame wet = new BlockHistory.AtFrame(water, history);
        wet.setFrame(6);
        assertTrue(wet.fluid(7, 0, 0));
        assertFalse(wet.holds(7, 0, 0));
    }

    /** The view answers everything a view can be asked, rather than leaving it to a default. */
    @Test
    void testEverythingIsAnswered() {
        for (Method method : BlockView.class.getMethods()) {
            if (!Modifier.isStatic(method.getModifiers())) {
                assertDoesNotThrow(
                        () ->
                                BlockHistory.AtFrame.class.getDeclaredMethod(
                                        method.getName(), method.getParameterTypes()));
            }
        }
    }

    /**
     * Blocks far enough apart to share a packed key are still told apart, and the ring grows and
     * forgets in order.
     */
    @Test
    void testSharedKeysAndGrowth() {
        final BlockHistory history = new BlockHistory();
        final int far = 1 << 24;
        assertEquals(BlockHistory.key(3, 0, 0), BlockHistory.key(3 + far, 0, 0));
        history.record(3, 0, 0, 1, BlockShape.EMPTY);
        history.record(3 + far, 0, 0, 2, BlockShape.FULL);
        final BlockHistory.AtFrame view = new BlockHistory.AtFrame(NOW, history);
        view.setFrame(1);
        assertEquals(BlockShape.EMPTY, view.shape(3, 0, 0));
        // Only the change stamped 2 is about the far block
        view.setFrame(2);
        assertEquals(BlockShape.FULL, view.shape(3, 0, 0));
        assertEquals(BlockShape.FULL, view.shape(3 + far, 0, 0));
        // Many more than the ring first holds
        for (int i = 0; i < 1000; ++i) {
            history.record(i, 5, -i, 10 + i, BlockShape.EMPTY);
        }
        assertEquals(1002, history.size());
        view.setFrame(500);
        assertEquals(BlockShape.EMPTY, view.shape(490, 5, -490));
        view.setFrame(501);
        assertEquals(BlockShape.FULL, view.shape(490, 5, -490));
        assertEquals(BlockShape.EMPTY, view.shape(999, 5, -999));
        history.forgetBefore(800);
        assertEquals(210, history.size());
        view.setFrame(0);
        assertEquals(BlockShape.FULL, view.shape(3, 0, 0));
        assertEquals(BlockShape.FULL, view.shape(100, 5, -100));
        assertEquals(BlockShape.EMPTY, view.shape(900, 5, -900));
    }
}
