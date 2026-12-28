package com.ikalagaming.rpg.console;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Starts the console in ways that don't lead to a game. Playing is tested with the shipped packs.
 */
class ConsoleTest {

    @TempDir private Path folder;
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        final List<String> all = new ArrayList<>(List.of("--packs", folder.toString()));
        all.addAll(List.of(args));
        final PrintStream stream = new PrintStream(err, true, StandardCharsets.UTF_8);
        return Console.run(all, new StringReader(""), stream, stream);
    }

    private void assertSays(String part) {
        assertTrue(err.toString(StandardCharsets.UTF_8).contains(part), err::toString);
    }

    @Test
    void badArgumentsExplainThemselves() {
        assertEquals(Console.USAGE, run("--nonsense", "x"));
        assertEquals(Console.USAGE, run("--as"));
        assertEquals(Console.USAGE, run("--packs", "no\0path"));
        assertEquals(Console.USAGE, run("one", "two"));
        assertEquals(Console.USAGE, run("one", "--load", "two"));
        assertSays("--load <name>");
    }

    @Test
    void missingCampaignsAndSavesAreNamed() {
        assertEquals(Console.BAD, run("atlantis"));
        assertSays("atlantis is no campaign");
        assertEquals(Console.BAD, run("--load", "../somewhere"));
        assertSays("There is no saved game ../somewhere");
    }
}
