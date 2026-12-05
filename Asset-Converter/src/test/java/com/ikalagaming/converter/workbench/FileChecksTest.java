package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.ContentFixture;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetValues;
import com.ikalagaming.converter.inspector.AssetSamples;
import com.ikalagaming.converter.workbench.FileChecks.Finding;
import com.ikalagaming.graphics.asset.AssetMetadata;
import com.ikalagaming.graphics.asset.AssetWriter;
import com.ikalagaming.graphics.asset.KnownSections;
import com.ikalagaming.graphics.asset.SectionTag;
import com.ikalagaming.util.schema.Schema;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The validation log's checks: schemas, references, texture graphs and containers. */
class FileChecksTest {
    /** The made-up plugin that registers a section in the container test. */
    private static final String PLUGIN = "Fixture-Plugin";

    /** The tag of the made-up plugin's section. */
    private static final int PLUGIN_SECTION = SectionTag.of("FXTR");

    /** The fixture's texture graph, under its tree. */
    private static final String GRAPH = "art/textures/block/stone.texgraph.yml";

    @TempDir Path temp;

    @AfterEach
    void unregisterPlugin() {
        KnownSections.unregister(PLUGIN);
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
    static List<Finding> all(AssetIndex.Snapshot snapshot) {
        final List<Finding> found = new ArrayList<>(FileChecks.ofIndex(snapshot));
        for (AssetIndex.Entry entry : snapshot.entries()) {
            found.addAll(FileChecks.check(entry, snapshot, true));
        }
        return found;
    }

    /**
     * Findings as lines, for a readable failure.
     *
     * @param found The findings.
     * @return One line each.
     */
    static List<String> listed(List<Finding> found) {
        return found.stream()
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
                .toList();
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
                ContentFixture.index()
                        .scan(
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
        final AssetIndex.Snapshot snapshot =
                ContentFixture.index().scan(List.of(AssetIndex.Root.of(data)), null);
        // The index's problem itself is AssetIndexTest's; this is how the log shows it
        final List<Finding> found = FileChecks.ofIndex(snapshot);
        assertEquals(1, found.size(), found.toString());
        final Finding finding = found.getFirst();
        assertEquals(FileChecks.REFERENCE, finding.check());
        assertTrue(finding.error());
        assertEquals("texture", finding.field());
        assertTrue(finding.message().contains("base:block/nothing"), finding.message());
    }

    @Test
    void theSignatureChangesWithAnyFile() throws IOException {
        write(temp.resolve("art/a.material.yml"), "roughness: 0.4\n");
        final AssetIndex index = ContentFixture.index();
        final List<AssetIndex.Root> roots = List.of(AssetIndex.Root.of(temp.resolve("art")));
        final AssetIndex.Snapshot first = index.scan(roots, null);
        assertEquals(
                ValidationLog.signature(first), ValidationLog.signature(index.scan(roots, first)));
        write(temp.resolve("art/b.material.yml"), "roughness: 0.5\n");
        assertNotEquals(
                ValidationLog.signature(first), ValidationLog.signature(index.scan(roots, first)));
    }

    @Test
    void theFixtureChecksOut() throws IOException {
        final ContentFixture fixture = ContentFixture.create(temp);
        assertEquals(List.of(), listed(all(fixture.scan())), "Every check passes on the fixture");
    }

    @Test
    void aContainerSectionIsKnownOnceItsPluginRegistersIt() throws IOException {
        final Path data = temp.resolve("plugins/Base/data");
        final Path file = data.resolve("models/block/plugin.ika").toAbsolutePath().normalize();
        Files.createDirectories(file.getParent());
        new AssetWriter()
                .metadata(AssetMetadata.of("Test", "1"))
                .section(PLUGIN_SECTION, 1, true, ByteBuffer.wrap(new byte[] {1, 2, 3, 4}))
                .write(file);
        final AssetIndex.Snapshot snapshot =
                ContentFixture.index().scan(List.of(AssetIndex.Root.of(data)), null);
        final AssetIndex.Entry entry = snapshot.entry(file);

        // Its plugin not loaded, the section may well be fine, but the log can't tell
        final List<Finding> unregistered = FileChecks.check(entry, snapshot, true);
        assertEquals(1, unregistered.size(), unregistered.toString());
        assertEquals(FileChecks.CONTAINER, unregistered.getFirst().check());
        assertFalse(unregistered.getFirst().error(), "An unknown section only warns");

        KnownSections.register(PLUGIN, KnownSections.graphics().with(PLUGIN_SECTION, 1));
        assertEquals(List.of(), FileChecks.check(entry, snapshot, true), "Registered, it is known");

        KnownSections.register(PLUGIN, KnownSections.graphics().with(PLUGIN_SECTION, 2));
        final List<Finding> newer = FileChecks.check(entry, snapshot, true);
        assertTrue(
                newer.stream().anyMatch(f -> FileChecks.CONTAINER.equals(f.check()) && f.error()),
                "A version its plugin can't read is an error: " + newer);
    }

    @Test
    void aGraphChangedSinceItsTextureShippedIsFound() throws IOException {
        final ContentFixture fixture = ContentFixture.create(temp);
        final Path graph = fixture.file(GRAPH);
        final String text = Files.readString(graph);
        assertEquals(List.of(), graphFindings(fixture, graph), "The graph builds what ships");

        assertTrue(text.contains("seed: 3"), text);
        Files.writeString(graph, text.replace("seed: 3", "seed: 4"));
        final List<Finding> changed = graphFindings(fixture, graph);
        assertEquals(1, changed.size(), changed.toString());
        assertFalse(changed.getFirst().error(), "Out of date is a warning");
        assertTrue(changed.getFirst().message().contains("bin/buildTextures"));
    }

    private static List<Finding> graphFindings(ContentFixture fixture, Path graph) {
        final AssetIndex.Snapshot snapshot = fixture.scan();
        return FileChecks.check(snapshot.entry(graph), snapshot, true);
    }

    @Test
    void valuesReadAgainFromTheirEditsFindTheSameProblems() throws IOException {
        final ContentFixture fixture = ContentFixture.create(temp);
        // Files with problems too, so there is something to find the same: unknown fields
        write(fixture.data().resolve("blocks/odd.kvt"), "{hardness:2, tags:[T;\"solid\"]}");
        write(fixture.data().resolve("materials/odd.kvt"), "{shine:3}");
        // and values that can't be used
        write(
                fixture.data().resolve("blocks/sideways.kvt"),
                "{material:\"quartz\", collision:\"sideways\"}");
        write(fixture.file("art/render_materials/block/shiny.material.yml"), "roughness: 7\n");
        final AssetIndex.Snapshot snapshot = fixture.scan();
        final List<Path> expected = new ArrayList<>();
        final List<Path> read = new ArrayList<>();
        final List<Schema.Problem> found = new ArrayList<>();
        int problems = 0;
        for (AssetIndex.Entry entry : snapshot.entries()) {
            final String name = entry.file().getFileName().toString();
            if (name.endsWith(".kvt") || name.endsWith(".material.yml")) {
                expected.add(entry.file());
            }
            final AssetValues format = DetailsPanel.valuesOf(entry, snapshot, true).orElse(null);
            if (format == null) {
                continue;
            }
            final Schema.Values loaded = format.read(entry.file());
            // As the log checks a file edited in Details, here with no edits yet
            assertEquals(
                    loaded.problems(),
                    format.schema().read(loaded.edited(loaded.given())).problems(),
                    entry.file() + " reads the same from its values");
            read.add(entry.file());
            problems += loaded.problems().size();
            found.addAll(loaded.problems());
        }
        assertTrue(read.containsAll(expected), "Every content file and material: " + read);
        assertEquals(4, problems, "The odd files' problems were read: " + found);
    }
}
