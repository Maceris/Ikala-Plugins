package com.ikalagaming.graphics.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.MediumHandle;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests for {@link OwnedSlots}. */
class OwnedSlotsTest {
    /** One plugin's key. */
    private static final String OWNER = "owner";

    /** Another plugin's. */
    private static final String OTHER = "other";

    /** The values under test. */
    private final OwnedSlots<String> slots = new OwnedSlots<>();

    /**
     * Add a value.
     *
     * @param owner Whose it is.
     * @param value The value.
     * @return Its handle.
     */
    private MediumHandle add(String owner, String value) {
        final int slot = slots.add(owner, value);
        return new MediumHandle(slot, slots.generation(slot));
    }

    /** Anyone may look a value up, but only its owner may change or remove it. */
    @Test
    void testOnlyTheOwnerChanges() {
        final MediumHandle handle = add(OWNER, "a");
        assertEquals("a", slots.get(handle));
        assertEquals("a", slots.owned(OWNER, handle));
        assertNull(slots.owned(OTHER, handle));
        assertFalse(slots.replace(OTHER, handle, "b"));
        assertNull(slots.remove(OTHER, handle));
        assertTrue(slots.replace(OWNER, handle, "b"));
        assertEquals("b", slots.get(handle));
        assertEquals("b", slots.remove(OWNER, handle));
        assertEquals(0, slots.size());
    }

    /** A handle to a freed slot names nothing, even when another owner took the slot. */
    @Test
    void testStaleHandles() {
        final MediumHandle old = add(OWNER, "a");
        slots.remove(OWNER, old);
        final MediumHandle now = add(OTHER, "b");
        assertEquals(old.slot(), now.slot());
        assertNull(slots.get(old));
        assertNull(slots.ownerOf(old));
        assertNull(slots.owned(OTHER, old));
        assertEquals(OTHER, slots.ownerOf(now));
        assertNull(slots.get(null));
        assertNull(slots.ownerOf(null));
        assertNull(slots.owned(OWNER, null));
    }

    /** Removing an owner's values leaves the others', and hands back what went. */
    @Test
    void testRemoveAll() {
        add(OWNER, "a");
        final MediumHandle kept = add(OTHER, "b");
        add(OWNER, "c");
        final List<String> gone = new ArrayList<>();
        assertEquals(2, slots.removeAllOwnedBy(OWNER, gone::add));
        assertEquals(List.of("a", "c"), gone);
        assertEquals("b", slots.get(kept));
        assertEquals(1, slots.size());
        assertEquals(0, slots.removeAllOwnedBy(OWNER));
    }
}
