package com.ikalagaming.rpg.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

/** Tests reading how things look. */
class LooksTest {

    @TempDir private Path folder;

    private LoadedPacks packs;
    private final Problems problems = new Problems();

    private Looks read(TestPacks files) throws PackException {
        packs = LoadedPacks.load(PackSet.resolve(files.library(), List.of(TestPacks.INN)));
        return Looks.read(packs, problems);
    }

    @Test
    void looksAreRead() throws PackException {
        final Looks looks = read(new TestPacks(folder));
        assertEquals(List.of(), problems.all());
        assertEquals("rules:boards", looks.terrain().get("rules:boards"));
        assertEquals("rules:boards", looks.materials().get("wood"));
        assertEquals(
                new WallLook("rules:boards", "rules:boards", "rules:flame", 0.12),
                looks.walls().get("rules:planks"));
        assertEquals(
                new CeilingLook("rules:boards", "rules:boards", 2.4),
                looks.ceilings().get("rules:beams"));
        assertTrue(
                looks.paints()
                        .get("rules:boards")
                        .texture()
                        .path()
                        .endsWith("textures/boards.ika"));
        assertEquals(400, looks.paints().get("rules:flame").glow());
        // As high as the person it is of
        assertEquals(1.7, looks.things().get("inn:cook").height());
    }

    @Test
    void statesChangeLooks() throws PackException {
        final Looks looks = read(new TestPacks(folder));
        final ThingLook table = looks.things().get("rules:table");
        final ThingLook cold = table.in(List.of(new State("fire", "unlit")));
        assertEquals(ThingLook.NOTHING, Looks.paintOf(cold, "flame"));
        assertNull(cold.light());
        final ThingLook burning = table.in(List.of(new State("fire", "burning")));
        assertEquals("rules:flame", Looks.paintOf(burning, "flame"));
        assertEquals(new Glow(0.1, 0.2, 0.8, "#ffffff", 60, 14), burning.light());
        assertNotNull(burning.model());
        // A slot nobody says anything about means the pack's paint of that name
        assertEquals("rules:boards", Looks.paintOf(burning, "boards"));
    }

    @Test
    void lookOfWhatItBuildsOn() throws PackException {
        final Looks looks = read(new TestPacks(folder));
        assertEquals(
                looks.things().get("rules:table"),
                looks.of(packs, packs.blueprint("rules:stone_table")).orElseThrow());
        assertTrue(looks.of(packs, packs.blueprint("rules:mug")).isEmpty());
    }

    /** Broken looks are left out, and the packs can still be played. */
    @Test
    void brokenLooksAreLeftOut() throws PackException {
        final Looks looks = read(new TestPacks(folder).remove("rules/art/models/table.ika"));
        assertTrue(looks.things().get("rules:table") == null);
        assertEquals(1, problems.errors().size());
        assertNotNull(looks.things().get("inn:cook"));
    }
}
