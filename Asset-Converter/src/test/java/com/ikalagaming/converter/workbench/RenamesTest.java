package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.ContentFixture;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.workbench.FileChecks.Finding;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/** Renames and moves, with every reference rewritten, on a copy of the content fixture. */
class RenamesTest {
    @TempDir Path temp;

    /** The copy of the fixture. */
    private ContentFixture fixture;

    /** The copy's content folder. */
    private Path data;

    /** The copy's art sources. */
    private Path art;

    @BeforeEach
    void copy() throws IOException {
        fixture = ContentFixture.create(temp);
        data = fixture.data();
        art = fixture.art();
    }

    private AssetIndex.Snapshot scan() {
        return fixture.scan();
    }

    /**
     * What is wrong across the tree: the index's problems and every check's errors, each as a line,
     * with its file where it is after a rename.
     *
     * @param snapshot The index.
     * @param where Where a file is after the rename.
     * @return The lines, sorted.
     */
    private static List<String> wrong(AssetIndex.Snapshot snapshot, UnaryOperator<Path> where) {
        final List<String> lines = new ArrayList<>();
        for (AssetIndex.Problem problem : snapshot.problems()) {
            lines.add(where.apply(problem.file()) + " " + problem.label() + " " + problem.name());
        }
        for (AssetIndex.Entry entry : snapshot.entries()) {
            for (Finding finding : FileChecks.check(entry, snapshot, true)) {
                if (finding.error()) {
                    lines.add(
                            where.apply(finding.file())
                                    + " "
                                    + finding.check()
                                    + " "
                                    + finding.field()
                                    + ": "
                                    + finding.message());
                }
            }
        }
        return lines.stream().sorted().toList();
    }

    /**
     * Rename a file, checking the plan applies, it breaks nothing that wasn't already broken, and
     * as many files name it afterward.
     *
     * @param from Its path.
     * @param to Its new path.
     * @return The plan.
     */
    private Renames.Plan rename(Path from, Path to) throws IOException {
        final AssetIndex.Snapshot before = scan();
        final Path file = from.toAbsolutePath().normalize();
        final int users = before.usedBy(file).size();
        final Renames.Plan plan = Renames.plan(before, file, to, path -> false);
        assertTrue(plan.canApply(), plan.refusals().toString());
        final List<String> wrongBefore = wrong(before, plan::after);
        Renames.apply(plan);
        assertFalse(Files.exists(file));
        assertTrue(Files.isRegularFile(to));

        final AssetIndex.Snapshot after = scan();
        assertEquals(wrongBefore, wrong(after, UnaryOperator.identity()), "Nothing new is wrong");
        final Path moved = to.toAbsolutePath().normalize();
        assertEquals(users, after.usedBy(moved).size(), after.usedBy(moved).toString());
        return plan;
    }

    /**
     * Whether a plan rewrites a file.
     *
     * @param plan The plan.
     * @param file The file, where it is before.
     * @return True if one of its changes is to that file.
     */
    private static boolean changes(Renames.Plan plan, Path file) {
        final Path normal = file.toAbsolutePath().normalize();
        return plan.changes().stream().anyMatch(c -> c.file().equals(normal));
    }

    @Test
    void theFixtureStartsClean() {
        assertEquals(List.of(), wrong(scan(), UnaryOperator.identity()));
    }

    /** An image named by every kind of file that can name one, from folders of their own. */
    @Test
    void anImageIsRenamedInParametersInstancesAndMaterials() throws IOException {
        final Path image = art.resolve("painted/moss.png");
        Files.createDirectories(image.getParent());
        Files.copy(art.resolve("textures/block/stone.png"), image);
        final Path shared = art.resolve("shared/plants.texparams.yml");
        ContentFixture.write(
                shared,
                """
                texture parameters: 1
                parameters:
                  leaf: {type: texture, value: '../painted/moss.png'}
                """);
        final Path graph = art.resolve("graphs/plant.texgraph.yml");
        ContentFixture.write(
                graph,
                """
                texture graph: 1
                shared:
                - '../shared/plants.texparams.yml'
                parameters:
                  on: {type: scalar, value: 1}
                  stem: {type: texture, value: '../painted/moss.png', group: 'maps'}
                nodes: {}
                """);
        final Path instance = art.resolve("graphs/deep/fern.texinst.yml");
        ContentFixture.write(
                instance,
                """
                texture instance: 1
                parent: '../plant.texgraph.yml'
                parameters:
                  leaf: '../../painted/moss.png'
                  stem: '../../painted/moss.png'
                """);
        final Path material = art.resolve("render_materials/loose.material.yml");
        ContentFixture.write(
                material,
                """
                roughness: 1
                textures:
                  baseColor: ../painted/moss.png
                """);

        final AssetIndex.Snapshot before = scan();
        assertEquals(5, before.usedBy(image.toAbsolutePath().normalize()).size());
        rename(image, art.resolve("painted/deep/fern.png"));

        assertTrue(Files.readString(shared).contains("value: '../painted/deep/fern.png'}"));
        assertTrue(
                Files.readString(graph)
                        .contains("value: '../painted/deep/fern.png', group: 'maps'}"));
        final String values = Files.readString(instance);
        assertTrue(values.contains("leaf: '../../painted/deep/fern.png'"), values);
        assertTrue(values.contains("stem: '../../painted/deep/fern.png'"), values);
        assertTrue(Files.readString(material).contains("baseColor: ../painted/deep/fern.png"));

        // Moving a file that names it keeps it named
        rename(material, art.resolve("render_materials/deep/loose.material.yml"));
        assertTrue(
                Files.readString(art.resolve("render_materials/deep/loose.material.yml"))
                        .contains("baseColor: ../../painted/deep/fern.png"));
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
        final Path rules = data.resolve("worldgen/block_rules/surface.kvt");
        final Renames.Plan plan =
                rename(data.resolve("blocks/grass.kvt"), data.resolve("blocks/plants/turf.kvt"));
        assertTrue(Files.isRegularFile(data.resolve("looks/block/plants/turf.kvt")));
        assertFalse(Files.exists(data.resolve("looks/block/grass.kvt")));
        assertTrue(changes(plan, rules), "The block rules name it: " + plan.changes());
        assertTrue(Files.readString(rules).contains("\"fixture:plants/turf\""));
        assertTrue(
                plan.warnings().stream().anyMatch(w -> w.contains("fixture:plants/turf")),
                plan.warnings().toString());
        for (Renames.Change change : plan.changes()) {
            assertFalse(change.after().contains("\"fixture:grass\""), change.file().toString());
        }
    }

    @Test
    void aMaterialKeepsShortNamesShort() throws IOException {
        final Path stone = data.resolve("blocks/stone.kvt");
        final Renames.Plan plan =
                rename(data.resolve("materials/quartz.kvt"), data.resolve("materials/silica.kvt"));
        assertTrue(changes(plan, stone), "The stone block is made of it: " + plan.changes());
        final String text = Files.readString(stone);
        assertTrue(text.contains("material:\"silica\""), text);
    }

    @Test
    void aShippedTextureRewritesItsLooksAndTheGraphThatMakesIt() throws IOException {
        final Path graph = art.resolve("textures/block/stone.texgraph.yml");
        final Renames.Plan plan =
                rename(
                        data.resolve("textures/block/stone.ika"),
                        data.resolve("textures/block/rock.ika"));
        assertTrue(Files.readString(graph).contains("texture: 'block/rock'"));
        for (String look : List.of("looks/block/stone.kvt", "looks/block/grass.kvt")) {
            assertTrue(changes(plan, data.resolve(look)), look + ": " + plan.changes());
            assertTrue(Files.readString(data.resolve(look)).contains("\"fixture:block/rock\""));
        }
    }

    @Test
    void aWorldGenerationFileIsRenamedWhereverItIsNamed() throws IOException {
        final Path base = data.resolve("worldgen/density/base.kvt");
        final Renames.Plan plan =
                rename(
                        data.resolve("worldgen/density/height.kvt"),
                        data.resolve("worldgen/density/elevation.kvt"));
        assertTrue(changes(plan, base), "The base density names it: " + plan.changes());
        assertTrue(Files.readString(base).contains("\"fixture:elevation\""));
    }

    @Test
    void aGraphMovedToAnotherFolderStillFindsItsFolders() throws IOException {
        final Path graph = art.resolve("textures/block/stone.texgraph.yml");
        final Path moved = art.resolve("textures/rocks/deep/stone.texgraph.yml");
        rename(graph, moved);
        final String text = Files.readString(moved);
        // Two folders deeper than it was, so two more steps up to the content folder
        assertTrue(text.contains("data: '../../../../" + ContentFixture.DATA + "'"), text);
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
                Renames.plan(snapshot, stone, data.resolve("blocks/grass.kvt"), p -> false)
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
}
