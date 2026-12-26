package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Tests for how settlements look different by biome. */
class TestSettlementStyles {

    /** How many cells each way from the origin to compare. */
    private static final int CELLS = 3;

    /** A style that changes everything a style can. */
    private static final String STYLE =
            "{biomes:\"test:here\", materials:[N;{from:\"test:timber\", to:\"test:mud\"}],"
                    + " blocks:[N;{from:\"test:log\", to:\"test:pole\"},"
                    + " {from:\"test:stone\", to:\"test:clay\"}],"
                    + " roof:\"flat\", raise:1, rooms:[N;{id:\"test:court\", weight:3}]}";

    /**
     * Data with a hamlet of a house around a post, and the style above.
     *
     * @return The data, ready to compile.
     */
    private static WorldgenFixtures.Text data() {
        return new WorldgenFixtures.Text()
                .add(Kind.MATERIAL_SET, "test:timber", "{wall:\"test:a\", floor:\"test:b\"}")
                .add(
                        Kind.MATERIAL_SET,
                        "test:mud",
                        "{wall:\"test:mud\", floor:\"test:b\", steps:\"test:steps[facing=north]\"}")
                .add(Kind.ROOM, "test:hall", "{items:[N;]}")
                .add(Kind.ROOM, "test:court", "{open:true, items:[N;]}")
                .add(
                        Kind.BUILDING,
                        "test:house",
                        "{width:[I;7,7], depth:[I;9,9], materials:\"test:timber\","
                                + " rooms:{first:\"test:hall\", kinds:[N;{id:\"test:hall\"}]}}")
                .add(
                        Kind.TEMPLATE,
                        "test:post",
                        "{palette:[N;{key:\"p\", block:\"test:log[axis=y]\"}],"
                                + " layers:[N;{rows:[T;\"p\"]}]}")
                .add(
                        Kind.STRUCTURE,
                        "test:post",
                        "{type:\"template\", template:\"test:post\","
                                + " adapt:{foundation:{block:\"test:stone\"}}}")
                .add(
                        Kind.STRUCTURE,
                        "test:house",
                        "{type:\"building\", building:\"test:house\"}")
                .add(
                        Kind.STRUCTURE,
                        "test:hamlet",
                        "{type:\"group\", group:{center:\"test:post\","
                                + " always:[T;\"test:house\", \"test:house\"],"
                                + " count:[I;2,2], path:\"test:stone\"}}")
                .add(Kind.BIOME, "test:here", "{block_rules:\"test:rules\"}")
                .add(Kind.BLOCK_RULES, "test:rules", "{rules:[N;]}")
                .add(Kind.SETTLEMENT_STYLE, "test:style", STYLE);
    }

    /** A style changes materials, blocks, roofs, floors and rooms through a whole group. */
    @Test
    void testChangesEverythingItNames() {
        final WorldgenCompiler compiler = data().compileAll();
        final SettlementStyle style = compiler.settlementStyle("test:style", null).orElse(null);
        assertNotNull(style, () -> compiler.getDiagnostics().toString());
        final Structure hamlet = compiler.structure("test:hamlet", null).orElseThrow();
        final Map<Structure, Structure> copies = style.apply(List.of(hamlet));
        final StructureGroup group = copies.get(hamlet).group();

        final Structure post = group.center();
        assertEquals("test:post", post.id());
        final Block pole = post.template().at(0, 0, 0);
        assertEquals("test:pole", pole.getName());
        assertEquals(hamlet.group().center().template().at(0, 0, 0).getData(), pole.getData());
        assertEquals("test:clay", post.foundation().getName());
        assertEquals("test:stone", group.path().getName(), "Paths stay as they are");

        assertSame(group.always().get(0), group.always().get(1), "The same house once");
        final BuildingPlan house = group.always().getFirst().building();
        assertEquals("test:mud", house.materials().id());
        assertEquals(BuildingPlan.Roof.FLAT, house.roof());
        assertEquals(1, house.raise());
        assertEquals(
                List.of("test:hall", "test:court"),
                house.kinds().stream().map(BuildingPlan.RoomKind::id).toList());
        assertEquals(3, house.weights()[1]);
        assertEquals(
                "test:timber",
                hamlet.group().always().getFirst().building().materials().id(),
                "The structure as written is left alone");
    }

    /** Buildings raised on posts need steps in the materials the style gives them. */
    @Test
    void testRaisedNeedsSteps() {
        final WorldgenCompiler compiler =
                data().add(
                                Kind.SETTLEMENT_STYLE,
                                "test:bad",
                                "{biomes:\"test:here\","
                                        + " materials:[N;{from:\"test:mud\", to:\"test:timber\"}],"
                                        + " raise:2}")
                        .compileAll();
        assertTrue(compiler.settlementStyle("test:bad", null).isEmpty());
        assertTrue(compiler.hasErrors());
    }

    /**
     * The fixture's world with hamlets, and some styles.
     *
     * @param styles The styles, by name.
     * @return The compiler, with every file compiled.
     * @throws IOException If a file can't be written.
     */
    private static WorldgenCompiler hamlets(Path folder, Map<String, String> styles)
            throws IOException {
        final Path data = folder.resolve("Sty/data");
        final Path into = Files.createDirectories(data.resolve("worldgen/settlement_style"));
        for (Map.Entry<String, String> style : styles.entrySet()) {
            Files.writeString(into.resolve(style.getKey() + ".kvt"), style.getValue());
        }
        final WorldgenCompiler compiler =
                new WorldgenCompiler(
                        WorldgenData.load(
                                List.of(
                                        WorldgenFixtures.folder(),
                                        TestStructures.mod("hamlets"),
                                        data)),
                        WorldgenFixtures.SEED,
                        null);
        compiler.compileAll();
        return compiler;
    }

    /** Where every piece stands, across. */
    private static List<String> places(Structures structures) {
        return Stream.iterate(0, s -> s < structures.sets().size(), s -> s + 1)
                .flatMap(
                        s ->
                                Stream.iterate(-CELLS, z -> z <= CELLS, z -> z + 1)
                                        .flatMap(
                                                z ->
                                                        Stream.iterate(
                                                                        -CELLS,
                                                                        x -> x <= CELLS,
                                                                        x -> x + 1)
                                                                .map(
                                                                        x ->
                                                                                structures
                                                                                        .placement(
                                                                                                s,
                                                                                                x,
                                                                                                z))))
                .flatMap(placement -> placement.pieces().stream())
                .map(piece -> piece.structure().id() + " " + piece.x() + " " + piece.z())
                .toList();
    }

    /** A style moves nothing, and reaches only the biomes it names. */
    @Test
    void testPlaces(@TempDir Path folder) throws IOException {
        final WorldgenCompiler plain = hamlets(folder.resolve("plain"), Map.of());
        final WorldType before = plain.worldType(WorldgenFixtures.WORLD, null).orElseThrow();
        final String biomes =
                String.join(
                        ", ",
                        before.structureSets().getFirst().biomes().stream()
                                .map(biome -> "\"" + biome + "\"")
                                .toList());
        final WorldgenCompiler styled =
                hamlets(
                        folder.resolve("styled"),
                        Map.of("flat", "{biomes:[T;" + biomes + "], roof:\"flat\"}"));
        assertFalse(styled.hasErrors(), () -> styled.getDiagnostics().toString());
        final WorldType after = styled.worldType(WorldgenFixtures.WORLD, null).orElseThrow();
        assertEquals(1, after.styles().size());

        final Structures one = new WorldGenerator(before, WorldgenFixtures.SEED).getStructures();
        final Structures two = new WorldGenerator(after, WorldgenFixtures.SEED).getStructures();
        final List<String> places = places(one);
        assertFalse(places.isEmpty());
        assertEquals(places, places(two));
        int found = 0;
        for (int s = 0; s < two.sets().size(); ++s) {
            for (long x = -CELLS; x <= CELLS; ++x) {
                final Structures.Placement was = one.placement(s, x, 0);
                final Structures.Placement is = two.placement(s, x, 0);
                if (is.structure() == null) {
                    continue;
                }
                ++found;
                assertNull(one.styleOf(was.structure()));
                assertEquals("sty:flat", two.styleOf(is.structure()));
            }
        }
        assertTrue(found > 0);
    }

    /** Two styles for one biome are a mistake. */
    @Test
    void testClash(@TempDir Path folder) throws IOException {
        final String style = "{biomes:\"" + "BIOME" + "\", roof:\"flat\"}";
        final WorldgenCompiler plain = hamlets(folder.resolve("plain"), Map.of());
        final String biome =
                plain.worldType(WorldgenFixtures.WORLD, null)
                        .orElseThrow()
                        .biomes()
                        .getFirst()
                        .id();
        final String here = style.replace("BIOME", biome);
        final WorldgenCompiler compiler =
                hamlets(folder.resolve("clash"), Map.of("one", here, "two", here));
        assertEquals(
                List.of("WORLDGEN_STYLE_CLASH"),
                compiler.getDiagnostics().stream()
                        .filter(d -> d.severity() == Diagnostic.Severity.ERROR)
                        .map(Diagnostic::code)
                        .toList());
        assertEquals(
                1,
                compiler.worldType(WorldgenFixtures.WORLD, null).orElseThrow().styles().size());
    }
}
