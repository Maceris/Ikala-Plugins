package com.ikalagaming.rpg.client.play;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.Test;

/** Tests which page each of the party shows. */
class PagesTest {

    private static final ThingId ONE = new ThingId("inn:house", "one");
    private static final ThingId OTHER = new ThingId("inn:house", "other");

    private final Pages pages = new Pages();

    @Test
    void everyoneShowsTheirOwn() {
        assertEquals(Page.ITEMS, pages.of(ONE));
        pages.show(ONE, Page.SHEET);
        assertEquals(Page.SHEET, pages.of(ONE));
        assertEquals(Page.ITEMS, pages.of(OTHER));
    }

    @Test
    void allCanBeSetAtOnce() {
        pages.show(ONE, Page.ITEMS);
        pages.showAll(Page.SHEET);
        assertEquals(Page.SHEET, pages.of(ONE));
        assertEquals(Page.SHEET, pages.of(OTHER));
        pages.show(OTHER, Page.ITEMS);
        assertEquals(Page.SHEET, pages.of(ONE));
        assertEquals(Page.ITEMS, pages.of(OTHER));
    }
}
