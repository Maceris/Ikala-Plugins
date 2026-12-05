package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetType;
import com.ikalagaming.converter.index.AssetValues;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.index.GameTypes;
import com.ikalagaming.converter.inspector.AssetSamples;
import com.ikalagaming.converter.workbench.FileChecks.Finding;
import com.ikalagaming.util.schema.Schema;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The validation log's checks: schemas, references, texture graphs and containers. */
class FileChecksTest {
    /** Lotomation's content folder, beside Ikala-Plugins. */
    private static final Path LOTOMATION =
            Path.of("../../Lotomation/plugins/Lotomation/data").toAbsolutePath().normalize();

    /** Lotomation's art sources. */
    private static final Path ART = Path.of("../../Lotomation/art").toAbsolutePath().normalize();

    @TempDir Path temp;

    @BeforeAll
    static void registerPlugins() {
        LotomationPlugins.register();
    }

    @AfterAll
    static void unregisterPlugins() {
        LotomationPlugins.unregister();
    }

    private static AssetIndex index() {
        final List<AssetType> types = new ArrayList<>(GameTypes.all());
        types.addAll(EditorTypes.all());
        return new AssetIndex(types);
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * Every finding of a snapshot, as the log's run gathers them.
     *
     * @param snapshot The index.
     * @return The findings.
     */
    private static List<Finding> all(AssetIndex.Snapshot snapshot) {
        final List<Finding> found = new ArrayList<>(FileChecks.ofIndex(snapshot));
        for (AssetIndex.Entry entry : snapshot.entries()) {
            found.addAll(FileChecks.check(entry, snapshot, true));
        }
        return found;
    }

    private List<Finding> of(List<Finding> found, String file) {
        final Path path = temp.resolve(file).toAbsolutePath().normalize();
        return found.stream().filter(finding -> finding.file().equals(path)).toList();
    }

    @Test
    void eachCheckFindsWhatIsWrongWithItsFiles() throws IOException {
        write(temp.resolve("art/render_materials/odd.material.yml"), "roughness: 0.5\nshine: 3\n");
        final Path data = temp.resolve("plugins/Base/data");
        write(data.resolve("blocks/odd.kvt"), "{hardness:2, shine:3}");
        write(temp.resolve("art/render_materials/fine.material.yml"), "roughness: 0.4\n");
        write(
                temp.resolve("art/textures/odd.texgraph.yml"),
                "texture graph: 1\nnodes:\n  a1:\n    type: nope/nothing\n    version: 1\n");
        AssetSamples.write(temp.resolve("art/samples"));
        final AssetIndex.Snapshot snapshot =
                index().scan(
                                List.of(
                                        AssetIndex.Root.of(temp.resolve("art")),
                                        AssetIndex.Root.of(data)),
                                null);
        final List<Finding> found = all(snapshot);

        final List<Finding> block = of(found, "plugins/Base/data/blocks/odd.kvt");
        assertTrue(
                block.stream()
                        .anyMatch(
                                f ->
                                        FileChecks.VALUES.equals(f.check())
                                                && "shine".equals(f.field())
                                                && !f.error()),
                "An unknown field is a warning on that field: " + block);
        final List<Finding> material = of(found, "art/render_materials/odd.material.yml");
        assertTrue(
                material.stream().anyMatch(f -> f.error() && f.message().contains("shine")),
                "A material's reader refuses what it doesn't know: " + material);
        assertTrue(of(found, "art/render_materials/fine.material.yml").isEmpty());

        final List<Finding> graph = of(found, "art/textures/odd.texgraph.yml");
        assertFalse(graph.isEmpty(), "An unknown node is found");
        assertTrue(graph.stream().allMatch(f -> FileChecks.GRAPH.equals(f.check()) && f.error()));

        assertTrue(of(found, "art/samples/" + AssetSamples.VALID).isEmpty());
        for (String broken : List.of(AssetSamples.BAD_CHECKSUM, AssetSamples.TRUNCATED)) {
            final List<Finding> container = of(found, "art/samples/" + broken);
            assertTrue(
                    container.stream()
                            .anyMatch(f -> FileChecks.CONTAINER.equals(f.check()) && f.error()),
                    broken + ": " + container);
        }
    }

    @Test
    void aReferenceToNothingIsAnErrorOnItsField() throws IOException {
        final Path data = temp.resolve("plugins/Base/data");
        write(data.resolve("models/block/cube.ika"), "ika");
        write(
                data.resolve("looks/block/odd.kvt"),
                "{model:\"base:block/cube\", texture:\"base:block/nothing\"}");
        final AssetIndex.Snapshot snapshot = index().scan(List.of(AssetIndex.Root.of(data)), null);
        final List<Finding> found = FileChecks.ofIndex(snapshot);
        assertEquals(1, found.size(), found.toString());
        assertEquals(FileChecks.REFERENCE, found.getFirst().check());
        assertTrue(found.getFirst().error());
        assertTrue(found.getFirst().message().contains("base:block/nothing"));
    }

    @Test
    void theSignatureChangesWithAnyFile() throws IOException {
        write(temp.resolve("art/a.material.yml"), "roughness: 0.4\n");
        final AssetIndex index = index();
        final List<AssetIndex.Root> roots = List.of(AssetIndex.Root.of(temp.resolve("art")));
        final AssetIndex.Snapshot first = index.scan(roots, null);
        assertEquals(
                ValidationLog.signature(first), ValidationLog.signature(index.scan(roots, first)));
        write(temp.resolve("art/b.material.yml"), "roughness: 0.5\n");
        assertNotEquals(
                ValidationLog.signature(first), ValidationLog.signature(index.scan(roots, first)));
    }

    @Test
    void lotomationChecksOut() {
        assumeTrue(Files.isDirectory(LOTOMATION), "Lotomation isn't beside Ikala-Plugins");
        final AssetIndex.Snapshot snapshot =
                index().scan(
                                List.of(AssetIndex.Root.of(LOTOMATION), AssetIndex.Root.of(ART)),
                                null);
        final List<Finding> found = all(snapshot);
        final String listed =
                found.stream()
                        .map(
                                f ->
                                        (f.error() ? "E " : "W ")
                                                + f.check()
                                                + " "
                                                + f.file()
                                                + " "
                                                + f.field()
                                                + ": "
                                                + f.message())
                        .collect(Collectors.joining("\n"));
        assertTrue(found.stream().noneMatch(Finding::error), listed);
    }

    @Test
    void aGraphChangedSinceItsTextureShippedIsFound() throws IOException {
        assumeTrue(Files.isDirectory(LOTOMATION), "Lotomation isn't beside Ikala-Plugins");
        final Path data = temp.resolve("plugins/Base/data");
        copy(LOTOMATION.resolve("models"), data.resolve("models"));
        copy(LOTOMATION.resolve("textures/block"), data.resolve("textures/block"));
        final String text =
                Files.readString(ART.resolve("textures/block/stone.texgraph.yml"))
                        .replace(
                                "'../../../plugins/Lotomation/data'",
                                "'" + data.toString().replace('\\', '/') + "'");
        final Path graph = temp.resolve("art/textures/block/stone.texgraph.yml");
        write(graph, text);
        assertEquals(List.of(), graphFindings(graph), "The graph builds what ships");

        write(graph, text.replace("seed: 3", "seed: 4"));
        final List<Finding> changed = graphFindings(graph);
        assertEquals(1, changed.size(), changed.toString());
        assertFalse(changed.getFirst().error(), "Out of date is a warning");
        assertTrue(changed.getFirst().message().contains("bin/buildTextures"));
    }

    private List<Finding> graphFindings(Path graph) {
        final AssetIndex.Snapshot snapshot =
                index().scan(List.of(AssetIndex.Root.of(temp.resolve("art"))), null);
        return FileChecks.check(snapshot.entry(graph.toAbsolutePath().normalize()), snapshot, true);
    }

    private static void copy(Path from, Path to) throws IOException {
        try (var files = Files.walk(from)) {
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

    @Test
    void valuesReadAgainFromTheirEditsFindTheSameProblems() throws IOException {
        assumeTrue(Files.isDirectory(LOTOMATION), "Lotomation isn't beside Ikala-Plugins");
        final AssetIndex.Snapshot snapshot =
                index().scan(
                                List.of(AssetIndex.Root.of(LOTOMATION), AssetIndex.Root.of(ART)),
                                null);
        int read = 0;
        for (AssetIndex.Entry entry : snapshot.entries()) {
            final AssetValues format = DetailsPanel.valuesOf(entry, snapshot, true).orElse(null);
            if (format == null) {
                continue;
            }
            final Schema.Values loaded = format.read(entry.file());
            // As the log checks a file edited in Details: its values, then what it doesn't know
            final Map<String, Object> values = new LinkedHashMap<>(loaded.unknown());
            values.putAll(loaded.given());
            assertEquals(
                    loaded.problems(),
                    format.schema().read(values).problems(),
                    entry.file() + " reads the same from its values");
            ++read;
        }
        assertTrue(read > 50, read + " files with values");
    }
}
