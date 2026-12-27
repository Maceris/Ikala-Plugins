package com.ikalagaming.rpg.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.TestPacks;
import com.ikalagaming.rpg.pack.PackException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** Tests what blueprints get from what they build on and are made of, and measuring. */
class DefinitionsTest {

    @TempDir private Path folder;
    private TestPacks packs;

    @BeforeEach
    void setUp() {
        packs = new TestPacks(folder);
    }

    /** A blueprint has its parent's fields and tags and its material's tags, but isn't abstract. */
    @Test
    void blueprintsBuildOnOthers() throws PackException {
        final Blueprint table = packs.load("rules").blueprint("rules:table");
        assertFalse(table.isAbstract());
        assertTrue(table.blocks());
        assertEquals(Set.of("supporter", "solid", "flammable"), table.tags());
        assertEquals(new Size(2000, 1000, 0, 800, 0), table.size());
    }

    /** Tags come from the material a thing ends up being made of, not one it replaced. */
    @Test
    void replacedMaterialsLeaveNothingBehind() throws PackException {
        final Blueprint table = packs.load("rules").blueprint("rules:stone_table");
        assertEquals("stone", table.material());
        assertEquals(Set.of("supporter", "solid"), table.tags());
        assertEquals(new Size(2000, 1000, 0, 800, 0), table.size());
    }

    /** A new shape replaces the old one, and keeps the height. */
    @Test
    void newShapesReplaceOldOnes() throws PackException {
        packs.write("rules/blueprints/pint.yml", "{ parent: rules:mug, size: [0.1, 0.1, 0.2] }");
        packs.write("rules/blueprints/bowl.yml", "{ parent: rules:mug, round: 0.1 }");
        final LoadedPacks loaded = packs.load("rules");
        assertEquals(new Size(100, 100, 0, 200, 0), loaded.blueprint("rules:pint").size());
        assertEquals(new Size(0, 0, 100, 100, 0), loaded.blueprint("rules:bowl").size());
    }

    /** Having a tag means having the ones it is under. */
    @Test
    void tagsBringTheOnesAboveThem() throws PackException {
        packs.write("rules/blueprints/vase.yml", "{ tags: [brittle], round: 0.1, height: 0.3 }");
        assertTrue(packs.load("rules").blueprint("rules:vase").has("solid"));
    }

    /** Things have the states for their tags. */
    @Test
    void statesAreForTags() throws PackException {
        final LoadedPacks loaded = packs.load("rules");
        assertEquals(
                List.of("fire", "openness"),
                loaded.definitions().statesOf(loaded.blueprint("rules:door")).stream()
                        .map(StateGroup::name)
                        .toList());
        assertEquals(List.of(), loaded.definitions().statesOf(loaded.blueprint("rules:window")));
    }

    /** Files' decimals become thousandths exactly. */
    @Test
    void measuresAreExact() {
        assertEquals(2350, Units.thousandths(2.35));
        assertEquals(-1001, Units.thousandths(-1.001));
        assertEquals(1205, Units.thousandths(1.205));
        for (int i = -100_000; i <= 100_000; ++i) {
            assertEquals(i, Units.thousandths(Double.parseDouble(Units.text(i))));
        }
        assertThrows(IllegalArgumentException.class, () -> Units.thousandths(0.0001));
        assertThrows(IllegalArgumentException.class, () -> Units.thousandths(1e9));
        assertThrows(IllegalArgumentException.class, () -> Units.thousandths(Double.NaN));
        assertEquals(270_000, Units.withinTurn(-90_000));
    }

    /** A mistyped ID gets the likely one suggested, and nonsense gets nothing. */
    @Test
    void mistakesGetSuggestions() {
        final List<String> known = List.of("rules:table", "rules:stable", "rules:goose");
        assertTrue(References.suggestion("rules:tabel", known).contains("rules:table"));
        assertTrue(References.suggestion("goose", known).contains("rules:goose"));
        assertEquals("", References.suggestion("elephant", known));
        assertEquals(3, References.distance("kitten", "sitting"));
    }
}
