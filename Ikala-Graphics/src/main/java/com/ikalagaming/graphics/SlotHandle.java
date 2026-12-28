package com.ikalagaming.graphics;

/**
 * What the handles to things a plugin placed in the scene have in common: a numbered slot, and the
 * slot's generation, which tells a stale handle from the one to whatever took its slot since.
 */
public interface SlotHandle {
    /**
     * The slot.
     *
     * @return Its number.
     */
    int slot();

    /**
     * How many times the slot had been freed when this handle's thing took it.
     *
     * @return The generation.
     */
    int generation();
}
