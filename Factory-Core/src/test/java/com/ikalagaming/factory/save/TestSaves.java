package com.ikalagaming.factory.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.content.kvt.KvtFiles;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.gen.Settlements;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;

/** Tests for creating and listing saves. */
class TestSaves {

    private static final String OVERWORLD = "lotomation:overworld";

    @TempDir Path saves;

    private static Clock at(long millis) {
        return Clock.fixed(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    private SaveSummary create(String name, String seed, long millis) throws IOException {
        return Saves.create(
                saves,
                new NewGame(name, OVERWORLD, seed),
                "0.0.1-alpha",
                new SplittableRandom(7),
                at(millis));
    }

    /** The weather's keys are in saved worlds, so they must not change. */
    @Test
    void testWeatherKeysUnchanged() {
        assertEquals("weather", Saves.KEY_WEATHER);
        assertEquals("forced", Saves.KEY_FORCED);
        assertEquals("storminess", Saves.KEY_STORMINESS);
        assertEquals("from", Saves.KEY_FROM);
        assertEquals("until", Saves.KEY_UNTIL);
    }

    @Test
    void testWeatherRoundTrip() throws IOException {
        final SaveSummary created = create("Weathered", "42", 1000);
        final Path folder = saves.resolve(created.folder());
        assertTrue(Saves.readWeather(folder, "overworld").isEmpty());
        final Weather.Forced forced = new Weather.Forced(0.82, 1000, 25_000);
        Saves.writeWeather(folder, "overworld", forced);
        assertEquals(Optional.of(forced), Saves.readWeather(folder, "overworld"));
        Saves.writeWeather(folder, "overworld", null);
        assertTrue(Saves.readWeather(folder, "overworld").isEmpty());
    }

    @Test
    void testBlankNameRejected() {
        assertThrows(IllegalArgumentException.class, () -> create("  ", "", 1));
    }

    @Test
    void testCreateWritesSaveAndWorld() throws IOException {
        SaveSummary created = create("My World", "42", 1000);

        assertEquals("My World", created.folder());
        assertTrue(Files.isRegularFile(saves.resolve("My World").resolve(Saves.SAVE_FILE)));
        assertTrue(
                Files.isRegularFile(
                        saves.resolve("My World")
                                .resolve(Saves.WORLDS_FOLDER)
                                .resolve("overworld")
                                .resolve(Saves.WORLD_FILE)));

        SaveSummary read = Saves.read(saves.resolve("My World")).orElseThrow();
        assertEquals(created, read);
        assertEquals(42L, read.seed());
        assertEquals(OVERWORLD, read.worldType());
        assertEquals(List.of("overworld"), read.worlds());
        assertTrue(read.devBuild());
        assertEquals(1000L, read.created());
    }

    @Test
    void testDevBuild() {
        assertTrue(Saves.isDevBuild("0.0.1-alpha"));
        assertFalse(Saves.isDevBuild("1.2.0"));
        assertFalse(Saves.isDevBuild("1.2.0+build-7"));
    }

    @Test
    void testFolderNames() {
        assertEquals("My World", Saves.safeFolderName("  My World  "));
        assertEquals("Ch_s World", Saves.safeFolderName("Chés World"));
        assertEquals("a_b", Saves.safeFolderName("a/b"));
        assertEquals("_con", Saves.safeFolderName("con"));
        assertEquals("_nul.txt", Saves.safeFolderName("nul.txt"));
        assertEquals("World", Saves.safeFolderName("..."));
        assertEquals("World", Saves.safeFolderName("???"));
        assertEquals("hidden", Saves.safeFolderName(".hidden"));
        assertEquals(Saves.MAX_FOLDER_LENGTH, Saves.safeFolderName("x".repeat(200)).length());
    }

    @Test
    void testListSkipsUnfinishedAndSortsByLastPlayed() throws IOException {
        create("Old", "", 1000);
        create("New", "", 2000);
        // Never finished being made: no save.kvt
        Files.createDirectories(saves.resolve("Broken"));

        List<SaveSummary> listed = Saves.list(saves);

        assertEquals(List.of("New", "Old"), listed.stream().map(SaveSummary::name).toList());

        assertTrue(Saves.markPlayed(saves.resolve("Old"), at(3000)));
        assertEquals(
                List.of("Old", "New"), Saves.list(saves).stream().map(SaveSummary::name).toList());
    }

    @Test
    void testMissingFolderListsNothing() {
        assertTrue(Saves.list(saves.resolve("missing")).isEmpty());
    }

    @Test
    void testSameNameGetsNewFolder() throws IOException {
        create("Twin", "", 1);
        SaveSummary second = create("Twin", "", 2);
        SaveSummary third = create("Twin", "", 3);

        assertEquals("Twin 2", second.folder());
        assertEquals("Twin 3", third.folder());
        assertEquals("Twin", second.name());
    }

    @Test
    void testSeeds() {
        SplittableRandom random = new SplittableRandom(1);
        assertEquals(-5L, Saves.parseSeed(" -5 ", random));
        // Text always gives the same seed
        assertEquals(Saves.parseSeed("hello", random), Saves.parseSeed("hello", random));
        assertNotEquals(Saves.parseSeed("hello", random), Saves.parseSeed("world", random));
        // Blank is random
        assertNotEquals(Saves.parseSeed("", random), Saves.parseSeed("", random));
    }

    @Test
    void testWorldFolder() {
        assertEquals("overworld", Saves.worldFolderFor(OVERWORLD));
        assertEquals("caves_deep", Saves.worldFolderFor("mod:caves/deep"));
    }

    @Test
    void testSpawnRoundTrip() throws IOException {
        SaveSummary save = create("Spawned", "1", 1);
        Path folder = saves.resolve(save.folder());
        String world = save.worlds().getFirst();
        assertNull(Saves.readWorld(folder, world).orElseThrow().spawn());

        Saves.writeSpawn(folder, world, new SpawnFinder.Spawn(4, 70, -9, true));

        Saves.WorldInfo info = Saves.readWorld(folder, world).orElseThrow();
        assertEquals(new SpawnFinder.Spawn(4, 70, -9, true), info.spawn());
        assertEquals(OVERWORLD, info.worldType());
        assertEquals(1L, info.seed());
        assertEquals(Settlements.NORMAL, info.settlements());
    }

    @Test
    void testSettlementsAreKept() throws IOException {
        for (Settlements level : Settlements.values()) {
            final SaveSummary save =
                    Saves.create(
                            saves,
                            new NewGame(level.getId(), OVERWORLD, "1", level),
                            "0.0.1",
                            new SplittableRandom(1),
                            at(1));
            final Path folder = saves.resolve(save.folder());
            final String world = save.worlds().getFirst();
            assertEquals(level, Saves.readWorld(folder, world).orElseThrow().settlements());
        }
    }

    @Test
    void testWorldsFromBeforeSettlementsAreNormal() throws IOException {
        final SaveSummary save = create("Old", "1", 1);
        final String world = save.worlds().getFirst();
        final Path file =
                saves.resolve(save.folder())
                        .resolve(Saves.WORLDS_FOLDER)
                        .resolve(world)
                        .resolve(Saves.WORLD_FILE);
        final Node node = new Node();
        node.add(Saves.KEY_WORLD_TYPE, OVERWORLD);
        node.add(Saves.KEY_SEED, 1L);
        KvtFiles.write(node, file);

        assertEquals(
                Settlements.NORMAL,
                Saves.readWorld(saves.resolve(save.folder()), world).orElseThrow().settlements());
    }
}
