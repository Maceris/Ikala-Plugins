package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Tests for keeping keys and buttons down until they are read. */
class HeldInputsTest {

    /** A held code stays down through reads, until it is released. */
    @Test
    void testHold() {
        final HeldInputs inputs = new HeldInputs();
        inputs.hold(5);
        inputs.read();
        assertTrue(inputs.isDown(5));
        assertFalse(inputs.isDown(4));
        inputs.release(5);
        assertFalse(inputs.isDown(5));
    }

    /** A code pressed and released between two reads is down for one of them. */
    @Test
    void testShortPress() {
        final HeldInputs inputs = new HeldInputs();
        inputs.hold(5);
        inputs.release(5);
        inputs.tap(7);
        assertTrue(inputs.isDown(5));
        assertTrue(inputs.isDown(7));
        inputs.read();
        assertFalse(inputs.isDown(5));
        assertFalse(inputs.isDown(7));
    }

    /** GLFW's unknown key is ignored. */
    @Test
    void testUnknownKey() {
        final HeldInputs inputs = new HeldInputs();
        inputs.tap(-1);
        assertFalse(inputs.isDown(0));
    }
}
