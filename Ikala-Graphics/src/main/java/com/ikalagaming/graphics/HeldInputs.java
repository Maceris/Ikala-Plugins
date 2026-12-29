package com.ikalagaming.graphics;

import java.util.BitSet;

/**
 * Keys or buttons that count as down by their codes: those held, and those pressed since they were
 * last read, so one pressed and let go between two reads, as during a hitch, is still seen once.
 * Main thread only.
 */
final class HeldInputs {

    /** The codes held. */
    private final BitSet held = new BitSet();

    /** The codes pressed since the last read. */
    private final BitSet tapped = new BitSet();

    /**
     * Hold a code until it is released.
     *
     * @param code The code.
     */
    void hold(int code) {
        held.set(code);
        tapped.set(code);
    }

    /**
     * Stop holding a code. It still counts as down until it has been read.
     *
     * @param code The code.
     */
    void release(int code) {
        held.clear(code);
    }

    /**
     * Note a press without holding it, for one whose release is known some other way.
     *
     * @param code The code; ignored when negative, as GLFW's unknown key is.
     */
    void tap(int code) {
        if (code >= 0) {
            tapped.set(code);
        }
    }

    /**
     * Whether a code is held or was pressed since the last read.
     *
     * @param code The code.
     * @return True if it counts as down.
     */
    boolean isDown(int code) {
        return held.get(code) || tapped.get(code);
    }

    /** Note that everything was read, so only what is held still counts. */
    void read() {
        tapped.clear();
    }
}
