package com.ikalagaming.characters.view;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link PoseDetail}.
 *
 * @author Ches Burks
 */
class TestPoseDetail {
    /** Nearer characters are posed at least as often as farther ones, unseen ones least. */
    @Test
    void testTicks() {
        Assertions.assertEquals(1, PoseDetail.ticks(true, 0));
        Assertions.assertEquals(1, PoseDetail.ticks(true, PoseDetail.NEAR));
        Assertions.assertEquals(
                PoseDetail.MIDDLE_TICKS, PoseDetail.ticks(true, PoseDetail.NEAR + 1));
        Assertions.assertEquals(PoseDetail.MIDDLE_TICKS, PoseDetail.ticks(true, PoseDetail.MIDDLE));
        Assertions.assertEquals(PoseDetail.FAR_TICKS, PoseDetail.ticks(true, 300));
        Assertions.assertEquals(PoseDetail.UNSEEN_TICKS, PoseDetail.ticks(false, 1));
        Assertions.assertTrue(PoseDetail.MIDDLE_TICKS < PoseDetail.FAR_TICKS);
        Assertions.assertTrue(PoseDetail.FAR_TICKS < PoseDetail.UNSEEN_TICKS);
    }

    /** A character not drawn yet is posed every tick, springs and all. */
    @Test
    void testUnknownDistance() {
        Assertions.assertEquals(1, PoseDetail.ticks(false, Float.NaN));
        Assertions.assertTrue(PoseDetail.springs(false, Float.NaN));
    }

    /** Springs swing only for seen characters up to their distance. */
    @Test
    void testSprings() {
        Assertions.assertTrue(PoseDetail.springs(true, PoseDetail.SPRINGS));
        Assertions.assertFalse(PoseDetail.springs(true, PoseDetail.SPRINGS + 1));
        Assertions.assertFalse(PoseDetail.springs(false, 1));
    }
}
