package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests counting repeated Vulkan debug messages. */
class MessageRepeatsTest {
    private static final int ID = 0xb1106a16;
    private static final int OTHER_ID = 42;
    private static final String NAME =
            "VUID-vkCmdDrawIndexed-dynamicRenderingUnusedAttachments-08912";

    /** Each copy of a message counts up, separately from other messages. */
    @Test
    void countsEachMessage() {
        final MessageRepeats repeats = new MessageRepeats();
        assertEquals(1, repeats.seen(ID, NAME));
        assertEquals(2, repeats.seen(ID, NAME));
        assertEquals(1, repeats.seen(OTHER_ID, null));
        assertEquals(3, repeats.seen(ID, NAME));
    }

    /** Messages without an id number are never held back. */
    @Test
    void noIdIsAlwaysFirst() {
        final MessageRepeats repeats = new MessageRepeats();
        for (int i = 0; i < MessageRepeats.LIMIT * 2; ++i) {
            assertEquals(1, repeats.seen(0, null));
        }
        assertTrue(repeats.takeRepeated().isEmpty());
    }

    /** Only messages past the limit are reported, by name or else number, and counts start over. */
    @Test
    void reportsOnlyRepeated() {
        final MessageRepeats repeats = new MessageRepeats();
        final int total = MessageRepeats.LIMIT + 3;
        for (int i = 0; i < total; ++i) {
            repeats.seen(ID, NAME);
        }
        for (int i = 0; i < MessageRepeats.LIMIT; ++i) {
            repeats.seen(OTHER_ID, "logged every time");
        }
        for (int i = 0; i <= MessageRepeats.LIMIT; ++i) {
            repeats.seen(7, null);
        }
        final List<MessageRepeats.Repeated> repeated = repeats.takeRepeated();
        assertEquals(2, repeated.size());
        assertTrue(repeated.contains(new MessageRepeats.Repeated(NAME, total)));
        assertTrue(repeated.contains(new MessageRepeats.Repeated("7", MessageRepeats.LIMIT + 1)));
        assertTrue(repeats.takeRepeated().isEmpty());
        assertEquals(1, repeats.seen(ID, NAME));
    }
}
