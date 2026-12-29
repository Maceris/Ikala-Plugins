package com.ikalagaming.rpg.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.ProblemKind;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Compares the packs of a game with those of someone who wants to join it. */
class PackPrintTest {

    private static final List<String> ALL = List.of(TestPacks.INN, TestPacks.ROAD);

    @TempDir private Path here;
    @TempDir private Path there;
    private List<PackPrint> theirs;

    @BeforeEach
    void start() throws Exception {
        new TestPacks(here);
        new TestPacks(there);
        theirs = PackPrint.of(PackSet.resolve(library(there), ALL));
    }

    private static PackLibrary library(Path folder) {
        return PackLibrary.find(List.of(folder));
    }

    private void change(String file, String from, String to) throws IOException {
        final Path path = here.resolve(file);
        final String before = Files.readString(path);
        assertNotEquals(before, before.replace(from, to));
        Files.writeString(path, before.replace(from, to));
    }

    private static List<String> ids(PackSet packs) {
        return packs.packs().stream().map(PackManifest::id).toList();
    }

    private void assertProblem(String pack, ProblemKind kind) {
        final PackException thrown =
                assertThrows(PackException.class, () -> PackPrint.find(theirs, library(here)));
        assertEquals(1, thrown.getProblems().size(), thrown::toString);
        final Problem problem = thrown.getProblems().getFirst();
        assertEquals(pack, problem.file());
        assertEquals(kind, problem.kind());
    }

    @Test
    void theSamePacksAreFound() throws Exception {
        assertEquals(
                ids(PackSet.resolve(library(there), ALL)),
                ids(PackPrint.find(theirs, library(here))));
    }

    /** Words, looks, hidden files and line ends don't make a pack another one. */
    @Test
    void whatDoesntMatterDoesntCount() throws Exception {
        change("rules/lang/en/messages.yml", "No.", "Nein.");
        Files.writeString(here.resolve("inn/.DS_Store"), "junk");
        change("rules/tags.yml", "\n", "\r\n");
        change(TestPacks.LOOK_FILE, "candela: 60", "candela: 90");
        Files.writeString(here.resolve("rules/art/models/table.ika"), "another model");
        final Path override = here.resolve("inn/overrides/rules/looks/terrain/boards.yml");
        Files.createDirectories(override.getParent());
        Files.writeString(override, "paint: rules:flame");
        PackPrint.find(theirs, library(here));
    }

    @Test
    void missingPacksAreNamed() throws Exception {
        Files.delete(here.resolve("road/pack.yml"));
        assertProblem(TestPacks.ROAD, ProblemKind.PACK_MISSING);
    }

    @Test
    void otherVersionsAreNamed() throws Exception {
        change("rules/pack.yml", "1.2.3", "1.2.4");
        assertProblem(TestPacks.RULES, ProblemKind.PACK_OTHER_VERSION);
    }

    @Test
    void changedPacksAreNamed() throws Exception {
        change("rules/stats.yml", "toughness: 1", "toughness: 2");
        assertProblem(TestPacks.RULES, ProblemKind.PACK_OTHER_CONTENTS);
    }

    @Test
    void addedFilesCount() throws Exception {
        Files.writeString(here.resolve("rules/materials/glass.yml"), "{ tags: [solid] }");
        assertProblem(TestPacks.RULES, ProblemKind.PACK_OTHER_CONTENTS);
    }
}
