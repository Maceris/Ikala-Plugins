package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.TreeMap;

/** Tests for {@link EntityList}. */
class TestEntityList {

    /**
     * Something kept.
     *
     * @param id Its entity.
     * @param number Which it is.
     */
    private record Kept(long id, int number) implements EntityList.Entry {}

    /** It keeps and orders the same things as a sorted map, however they come and go. */
    @Test
    void testLikeAMap() {
        final Random random = new Random(5);
        final TreeMap<Long, Kept> expected = new TreeMap<>();
        final EntityList<Kept> list = new EntityList<>();
        for (int i = 0; i < 2000; ++i) {
            final long id = random.nextInt(60) - 30L;
            if (random.nextInt(3) == 0 && list.size() > 0) {
                final Kept gone = list.remove(random.nextInt(list.size()));
                assertSame(gone, expected.remove(gone.id()));
            } else {
                final Kept kept = new Kept(id, i);
                list.put(kept);
                expected.put(id, kept);
            }
            assertEquals(expected.size(), list.size());
            assertSame(expected.get(id), list.find(id));
            int at = 0;
            for (Kept kept : expected.values()) {
                assertSame(kept, list.get(at++));
            }
        }
        list.clear();
        assertEquals(0, list.size());
        assertNull(list.find(1));
    }
}
