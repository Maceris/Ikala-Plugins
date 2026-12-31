package com.ikalagaming.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests finding the words that someone uses. */
class PoolsTest {

    private static final String POOL = "greeting";

    private final TestDialogs dialogs = new TestDialogs();
    private final Pools pools = new Pools();

    private Words words(String text) {
        return dialogs.pool("{ note: Someone is greeted, lines: [" + text + "] }");
    }

    private List<String> said(String... who) {
        return pools.find(POOL, List.of(who)).ways().stream()
                .map(way -> way.said().getFirst().text())
                .toList();
    }

    /** Of several files with the same pool, the last one counts, or adds to those before it. */
    @Test
    void laterFilesReplaceOrAdd() {
        assertNull(pools.find(POOL, List.of("smith")));
        pools.share(POOL, words("Hi"), true);
        assertEquals(List.of("Hi"), said());
        pools.share(POOL, words("Hello"), false);
        assertEquals(List.of("Hello"), said());
        pools.share(POOL, words("Hey"), true);
        assertEquals(List.of("Hey", "Hello"), said());
        assertEquals(List.of(POOL), List.copyOf(pools.names()));
    }

    /** The closest who has a version of their own is heard, with what others have if it adds. */
    @Test
    void voicesGoFirst() {
        pools.share(POOL, words("Hello"), false);
        pools.voice("person", POOL, words("Good day"), false);
        pools.voice("smith", POOL, words("Need a nail"), true);
        assertEquals(List.of("Hello"), said("goose"));
        assertEquals(List.of("Good day"), said("guard", "person"));
        assertEquals(List.of("Need a nail", "Good day"), said("smith", "person"));
        assertEquals(List.of("Need a nail", "Hello"), said("smith"));
    }

    /** What one version doesn't say besides its lines is what the next does. */
    @Test
    void whatIsMissingIsTheNextOnes() {
        final Words both =
                dialogs.pool("{ pick: Greet, also: [wave], lines: [Hi] }")
                        .with(
                                dialogs.pool(
                                        "{ note: Seen, pick: Hail, also: [nod], lines: [Hey] }"));
        assertEquals("Greet", both.pick());
        assertEquals("Seen", both.note());
        assertEquals(List.of("wave", "nod"), both.also());
        assertEquals(2, both.ways().size());
    }
}
