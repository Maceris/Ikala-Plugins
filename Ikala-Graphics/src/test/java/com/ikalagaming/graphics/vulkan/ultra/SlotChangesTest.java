package com.ikalagaming.graphics.vulkan.ultra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.Allocations;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** The changes of mesh slots waiting to be acted on. */
class SlotChangesTest {

    /** The latest change of a slot counts, where its first one was in the order. */
    @Test
    void aSlotKeepsItsPlaceAndItsLatestChange() {
        final SlotChanges changes = new SlotChanges();
        changes.put(5, true, 1, 10, 20, 30);
        changes.put(200, true, 2, 11, 21, 31);
        changes.put(5, false, 3, 12, 22, 32);
        assertEquals(2, changes.size());
        assertEquals(5, changes.slot(0));
        assertFalse(changes.resident(0));
        assertEquals(3, changes.generation(0));
        assertEquals(12, changes.vertexOffset(0));
        assertEquals(22, changes.firstIndex(0));
        assertEquals(32, changes.indexCount(0));
        assertEquals(200, changes.slot(1));
        assertTrue(changes.resident(1));
    }

    /** Changes come and go in the order a linked map would keep them in. */
    @Test
    void changesStayInOrder() {
        final Random random = new Random(4);
        final SlotChanges changes = new SlotChanges();
        final Map<Integer, Integer> expected = new LinkedHashMap<>();
        for (int round = 0; round < 200; ++round) {
            for (int i = random.nextInt(60); i > 0; --i) {
                final int slot = random.nextInt(500);
                final int generation = random.nextInt();
                changes.put(slot, true, generation, 0, 0, 0);
                expected.put(slot, generation);
            }
            for (int i = 0; i < changes.size(); ++i) {
                if (random.nextInt(3) == 0) {
                    expected.remove(changes.slot(i));
                    changes.remove(i);
                }
            }
            changes.squeeze();
            final List<Integer> slots = new ArrayList<>();
            for (int i = 0; i < changes.size(); ++i) {
                slots.add(changes.slot(i));
                assertEquals(expected.get(changes.slot(i)), changes.generation(i));
            }
            assertEquals(List.copyOf(expected.keySet()), slots);
        }
    }

    /** Noting changes and acting on them allocates nothing. */
    @Test
    @Tag("slow")
    void testAllocatesNothing() {
        Allocations.requireMeaningfulCounts();
        final SlotChanges changes = new SlotChanges();
        assertEquals(
                0,
                Allocations.perRun(
                        () -> {
                            for (int slot = 0; slot < 300; ++slot) {
                                changes.put(slot, true, slot, slot, slot, slot);
                            }
                            for (int i = 0; i < changes.size(); ++i) {
                                if (changes.slot(i) % 2 == 0) {
                                    changes.remove(i);
                                }
                            }
                            changes.squeeze();
                        }));
    }
}
