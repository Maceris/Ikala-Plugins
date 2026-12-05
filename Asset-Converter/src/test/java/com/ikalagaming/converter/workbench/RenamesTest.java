package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetType;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.index.GameTypes;
import com.ikalagaming.converter.workbench.FileChecks.Finding;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Renames and moves, with every reference rewritten, on a copy of Lotomation's content. */
class RenamesTest {
    /** Lotomation, beside Ikala-Plugins. */
    private static final Path LOTOMATION = Path.of("../../Lotomation").toAbsolutePath().normalize();

    @TempDir Path temp;

    /** The copy's content folder. */
    private Path data;

    /** The copy's art sources. */
    private Path art;

    @BeforeAll
    static void registerPlugins() {
        LotomationPlugins.register();
    }

    @AfterAll
    static void unregisterPlugins() {
        LotomationPlugins.unregister();
    }

    @BeforeEach
    void copy() throws IOException {
        assumeTrue(Files.isDirectory(LOTOMATION), "Lotomation isn't beside Ikala-Plugins");
        data = temp.resolve("plugins/Lotomation/data");
        art = temp.resolve("art");
        copy(LOTOMATION.resolve("plugins/Lotomation/data"), data);
        copy(LOTOMATION.resolve("art"), art);
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                final Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
    }

    private AssetIndex.Snapshot scan() {
        final List<AssetType> types = new ArrayList<>(GameTypes.all());
        types.addAll(EditorTypes.all());
        return new AssetIndex(types)
                .scan(List.of(AssetIndex.Root.of(data), AssetIndex.Root.of(art)), null);
    }

    /**
     * Rename a file, checking the plan applies, every reference still resolves, and as many files
     * name it afterward.
     *
     * @param from Its path.
     * @param to Its new path.
     * @return The plan.
     */
    private Renames.Plan rename(Path from, Path to) throws IOException {
        final AssetIndex.Snapshot before = scan();
        assertEquals(List.of(), before.problems());
        final Path file = from.toAbsolutePath().normalize();
        final int users = before.usedBy(file).size();
        final Renames.Plan plan = Renames.plan(before, file, to, path -> false);
        assertTrue(plan.canApply(), plan.refusals().toString());
        Renames.apply(plan);
        assertFalse(Files.exists(file));
        assertTrue(Files.isRegularFile(to));

        final AssetIndex.Snapshot after = scan();
        assertEquals(List.of(), after.problems(), "Every reference resolves: " + plan.changes());
        final Path moved = to.toAbsolutePath().normalize();
        assertEquals(users, after.usedBy(moved).size(), after.usedBy(moved).toString());
        final List<Finding> errors = new ArrayList<>();
        for (AssetIndex.Entry entry : after.entries()) {
            FileChecks.check(entry, after, true).stream()
                    .filter(Finding::error)
                    .forEach(errors::add);
        }
        assertEquals(List.of(), errors);
        return plan;
    }

    @Test
    void aTextureTakesOnlyItsOwnMaps() throws IOException {
        final Path folder = data.resolve("textures/loose");
        Files.createDirectories(folder);
        final Path image = art.resolve("textures/block/stone.png");
        for (String name :
                List.of("rock.png", "rock.normal.png", "rock.moss.png", "rock.moss.normal.png")) {
            Files.copy(image, folder.resolve(name));
        }
        final Renames.Plan plan =
                Renames.plan(
                        scan(),
                        folder.resolve("rock.png"),
                        folder.resolve("granite.png"),
                        path -> false);
        assertTrue(plan.canApply(), plan.refusals().toString());
        final List<String> moved =
                plan.moves().stream().map(m -> m.to().getFileName().toString()).sorted().toList();
        // rock.moss.normal.png is rock.moss's, not rock's
        assertEquals(List.of("granite.normal.png", "granite.png"), moved);
    }

    @Test
    void aBlockTakesItsLookAndEveryWorldGenerationFileAlong() throws IOException {
        final Renames.Plan plan =
                rename(data.resolve("blocks/grass.kvt"), data.resolve("blocks/plants/turf.kvt"));
        assertTrue(Files.isRegularFile(data.resolve("looks/block/plants/turf.kvt")));
        assertTrue(plan.changes().size() >= 3, plan.changes().toString());
        assertTrue(plan.warnings().stream().anyMatch(w -> w.contains("lotomation:plants/turf")));
        for (Renames.Change change : plan.changes()) {
            assertFalse(change.after().contains("\"lotomation:grass\""), change.file().toString());
        }
    }

    @Test
    void aMaterialKeepsShortNamesShort() throws IOException {
        final Renames.Plan plan =
                rename(data.resolve("materials/glass.kvt"), data.resolve("materials/silica.kvt"));
        assertFalse(plan.changes().isEmpty());
        for (Renames.Change change : plan.changes()) {
            if (change.before().contains("material:\"glass\"")) {
                assertTrue(change.after().contains("material:\"silica\""), change.after());
            }
        }
    }

    @Test
    void aShippedTextureRewritesItsLooksAndTheGraphThatMakesIt() throws IOException {
        final Renames.Plan plan =
                rename(
                        data.resolve("textures/block/stone.ika"),
                        data.resolve("textures/block/rock.ika"));
        final Path graph = art.resolve("textures/block/stone.texgraph.yml");
        assertTrue(Files.readString(graph).contains("texture: 'block/rock'"));
        assertTrue(plan.changes().stream().anyMatch(c -> c.file().toString().endsWith(".kvt")));
    }

    @Test
    void aWorldGenerationFileIsRenamedWhereverItIsNamed() throws IOException {
        final Path height = data.resolve("worldgen/density/overworld/height.kvt");
        assumeTrue(Files.isRegularFile(height));
        final Renames.Plan plan =
                rename(height, data.resolve("worldgen/density/overworld/elevation.kvt"));
        assertFalse(plan.changes().isEmpty(), "Something names it");
    }

    @Test
    void aGraphMovedToAnotherFolderStillFindsItsFolders() throws IOException {
        final Path graph = art.resolve("textures/block/stone.texgraph.yml");
        final Path moved = art.resolve("textures/rocks/deep/stone.texgraph.yml");
        rename(graph, moved);
        final String text = Files.readString(moved);
        assertTrue(text.contains("data: '../../../../plugins/Lotomation/data'"), text);
        assertTrue(text.contains("maps: '../..'"), text);
        final AssetIndex.Snapshot after = scan();
        assertTrue(
                after.uses(moved.toAbsolutePath().normalize()).stream()
                        .anyMatch(l -> "makes".equals(l.label()) && l.file() != null));
    }

    @Test
    void renamesThatWouldBreakSomethingAreRefused() {
        final AssetIndex.Snapshot snapshot = scan();
        final Path stone = data.resolve("blocks/stone.kvt").toAbsolutePath().normalize();
        assertFalse(
                Renames.plan(snapshot, stone, data.resolve("materials/stone2.kvt"), p -> false)
                        .canApply(),
                "Another kind");
        assertFalse(
                Renames.plan(snapshot, stone, data.resolve("blocks/dirt.kvt"), p -> false)
                        .canApply(),
                "Taken");
        assertFalse(
                Renames.plan(snapshot, stone, temp.resolve("elsewhere/stone.kvt"), p -> false)
                        .canApply(),
                "Outside its root");
        final Renames.Plan unsaved =
                Renames.plan(snapshot, stone, data.resolve("blocks/rock.kvt"), stone::equals);
        assertFalse(unsaved.canApply());
        assertTrue(
                unsaved.refusals().stream().anyMatch(r -> r.contains("not saved")),
                unsaved.refusals().toString());
    }

    @Test
    void yamlScalarsAreReplacedInPlace() {
        final String text = "a: 1\r\nshared:\r\n  - '../x.texparams.yml'\r\ntype: subgraph:y\r\n";
        assertEquals(
                "a: 1\r\nshared:\r\n  - '../z.texparams.yml'\r\ntype: subgraph:y\r\n",
                Renames.replaceYaml(text, "", "../x.texparams.yml", "../z.texparams.yml"));
        assertEquals(
                "a: 1\r\nshared:\r\n  - '../x.texparams.yml'\r\ntype: subgraph:w\r\n",
                Renames.replaceYaml(text, "type", "subgraph:y", "subgraph:w"));
        assertNull(Renames.replaceYaml(text, "type", "subgraph:q", "subgraph:w"));
        assertNotNull(Renames.replaceYaml(text, "a", "1", "2"));
    }
}
