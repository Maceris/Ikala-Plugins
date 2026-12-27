package com.ikalagaming.rpg.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

/** Tests which packs are loaded, in what order, and what overrides do. */
class PackSetTest {

    @TempDir private Path folder;
    private TestPacks packs;

    @BeforeEach
    void setUp() {
        packs = new TestPacks(folder);
    }

    private static List<String> ids(PackSet set) {
        return set.packs().stream().map(PackManifest::id).toList();
    }

    /** A pack brings what it needs, and the ruleset's expansions load before the campaign. */
    @Test
    void packsLoadAfterWhatTheyNeed() throws PackException {
        packs.write(
                "more_rules/pack.yml",
                "{ id: more_rules, kind: expansion, version: 1.0.0, needs: { rules: \">=1\" } }");
        assertEquals(
                List.of("rules", "more_rules", "inn", "road"),
                ids(PackSet.resolve(packs.library(), List.of("road", "more_rules"))));
        assertEquals(
                List.of("rules", "inn"), ids(PackSet.resolve(packs.library(), List.of("inn"))));
    }

    /** A pack may use what it needs, directly or not, and not the other way around. */
    @Test
    void packsMayUseWhatTheyNeed() throws PackException {
        final PackSet set = PackSet.resolve(packs.library(), List.of("road"));
        assertTrue(set.mayUse("road", "rules"));
        assertTrue(set.mayUse("inn", "inn"));
        assertFalse(set.mayUse("rules", "inn"));
        assertFalse(set.mayUse("inn", "road"));
        assertEquals("inn", set.campaign().orElseThrow().id());
    }

    /** An override replaces the whole file, for everyone. */
    @Test
    void overridesReplaceFiles() throws PackException {
        packs.write("inn/overrides/rules/blueprints/goose.yml", "{ round: 0.5, height: 2 }");
        final LoadedPacks loaded = packs.load("inn");
        assertEquals(500, loaded.blueprint("rules:goose").size().radius());
        assertFalse(loaded.blueprint("rules:goose").has("creature"));
        assertTrue(packs.load("rules").blueprint("rules:goose").has("creature"));
    }
}
