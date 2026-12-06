package com.ikalagaming.converter.index;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.ContentFixture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** The asset index: types, references both ways, overrides and missing references. */
class AssetIndexTest {
    private static AssetIndex index() {
        return ContentFixture.index();
    }

    @Test
    void whatUsesEachMaterialAndTextureIsTheLooksThatNameThem(@TempDir Path temp) throws Exception {
        final ContentFixture fixture = ContentFixture.create(temp);
        final AssetIndex.Snapshot snapshot = fixture.scan();
        final Path data = fixture.data().toAbsolutePath().normalize();
        final Path stoneLook = data.resolve("looks/block/stone.kvt");
        final Path grassLook = data.resolve("looks/block/grass.kvt");
        assertEquals(
                Set.of(stoneLook, grassLook),
                looksUsing(snapshot, data.resolve("textures/block/stone.ika")),
                "Both looks show the stone texture");
        assertEquals(
                Set.of(stoneLook),
                looksUsing(snapshot, data.resolve("render_materials/block/stone.ika")),
                "Only stone's look names the stone material");
        assertEquals(List.of(), snapshot.problems(), "The fixture's references all resolve");

        // A block's look, a graph's model and the texture it makes, and a material's source
        final Path stone = data.resolve("blocks/stone.kvt");
        assertEquals(stoneLook, linked(snapshot.uses(stone), GameTypes.LOOK));
        final Path graph = fixture.file("art/textures/block/stone.texgraph.yml");
        assertEquals(
                data.resolve("textures/block/stone.ika"),
                linked(snapshot.uses(graph), "makes"),
                snapshot.uses(graph).toString());
        assertEquals(
                data.resolve("models/block/cube_all.ika"),
                linked(snapshot.uses(graph), EditorTypes.MODEL));
        final Path material = fixture.file("art/render_materials/block/stone.material.yml");
        assertEquals(
                data.resolve("render_materials/block/stone.ika"),
                linked(snapshot.uses(material), "makes"));

        // What schemas declare: blocks' tags and materials, and world generation files naming
        // each other
        assertEquals(
                Set.of(
                        stone,
                        data.resolve("blocks/grass.kvt"),
                        data.resolve("materials/quartz.kvt")),
                contentUsing(snapshot, data.resolve("tags/solid.kvt")));
        assertEquals(Set.of(stone), contentUsing(snapshot, data.resolve("materials/quartz.kvt")));
        assertEquals(
                Set.of(data.resolve("worldgen/density/base.kvt")),
                contentUsing(snapshot, data.resolve("worldgen/density/height.kvt")));
        assertEquals(
                Set.of(data.resolve("worldgen/block_rules/surface.kvt")),
                contentUsing(snapshot, data.resolve("blocks/grass.kvt")));
    }

    /** Model recipes and graphs are indexed, each making the mesh of its path. */
    @Test
    void modelRecipesAndGraphsMakeTheirMeshes(@TempDir Path temp) throws Exception {
        final ContentFixture fixture = ContentFixture.create(temp);
        final Path graph = fixture.file("art/models/block/cube_all.modelgraph.yml");
        final Path recipe = fixture.file("art/models/block/cube_all.model.yml");
        final Path parts = fixture.file("art/models/block/shared.parts.yml");
        Files.createDirectories(graph.getParent());
        Files.writeString(graph, "model graph: 1");
        Files.writeString(recipe, "block model: 1");
        Files.writeString(parts, "model parts: 1");
        final AssetIndex.Snapshot snapshot = fixture.scan();
        final Path mesh =
                fixture.data().toAbsolutePath().normalize().resolve("models/block/cube_all.ika");
        for (Path file : List.of(graph, recipe)) {
            final AssetIndex.Entry entry = snapshot.entry(file);
            assertNotNull(entry, file + " isn't indexed");
            assertEquals(EditorTypes.MODEL_RECIPE, entry.type());
            assertEquals(
                    mesh, linked(snapshot.uses(file), "makes"), snapshot.uses(file).toString());
        }
        assertEquals(EditorTypes.MODEL_PARTS, snapshot.entry(parts).type());
    }

    /**
     * The content files other than looks that use a file.
     *
     * @param snapshot The index.
     * @param file The file.
     * @return The files naming it.
     */
    private static Set<Path> contentUsing(AssetIndex.Snapshot snapshot, Path file) {
        return snapshot.usedBy(file).stream()
                .map(AssetIndex.Link::file)
                .filter(f -> f.toString().endsWith(".kvt") && !isLook(f))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * The looks that use a file.
     *
     * @param snapshot The index.
     * @param file The file.
     * @return The looks naming it.
     */
    private static Set<Path> looksUsing(AssetIndex.Snapshot snapshot, Path file) {
        return snapshot.usedBy(file).stream()
                .map(AssetIndex.Link::file)
                .filter(AssetIndexTest::isLook)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * Whether a file is a block look.
     *
     * @param file The file.
     * @return True if it is under a looks folder.
     */
    private static boolean isLook(Path file) {
        return file.toString().replace('\\', '/').contains("/looks/");
    }

    /**
     * The file a link of some label resolves to.
     *
     * @param links The links.
     * @param label The label.
     * @return The file, or null if no such link resolves.
     */
    private static Path linked(List<AssetIndex.Link> links, String label) {
        return links.stream()
                .filter(l -> label.equals(l.label()) && l.file() != null)
                .map(AssetIndex.Link::file)
                .findFirst()
                .orElse(null);
    }

    @Test
    void aMissingReferenceIsAProblemOfItsFile(@TempDir Path temp) throws Exception {
        final Path base = temp.resolve("plugins/Base/data");
        write(base.resolve("models/block/cube.ika"), "ika");
        write(
                base.resolve("looks/block/odd.kvt"),
                "{model:\"base:block/cube\", texture:\"base:block/nothing\"}");
        final AssetIndex.Snapshot snapshot = index().scan(List.of(AssetIndex.Root.of(base)), null);

        assertEquals(1, snapshot.problems().size(), snapshot.problems().toString());
        final AssetIndex.Problem problem = snapshot.problems().getFirst();
        assertEquals(
                base.resolve("looks/block/odd.kvt").toAbsolutePath().normalize(), problem.file());
        assertEquals("texture", problem.label());
        assertEquals("base:block/nothing", problem.name());
    }

    @Test
    void laterFoldersWin(@TempDir Path temp) throws Exception {
        final Path base = temp.resolve("plugins/Base/data");
        final Path mod = temp.resolve("plugins/Mod/data");
        write(base.resolve("textures/block/rock.png"), "png");
        write(base.resolve("models/block/cube.ika"), "ika");
        write(
                base.resolve("looks/block/rock.kvt"),
                "{model:\"base:block/cube\", texture:\"base:block/rock\"}");
        write(mod.resolve("overrides/base/textures/block/rock.png"), "a better png");
        final AssetIndex index = index();
        final List<AssetIndex.Root> roots =
                List.of(AssetIndex.Root.of(base), AssetIndex.Root.of(mod));
        final AssetIndex.Snapshot snapshot = index.scan(roots, null);
        assertEquals(List.of(), snapshot.problems());

        final Path override =
                mod.resolve("overrides/base/textures/block/rock.png").toAbsolutePath();
        assertEquals("base:block/rock", snapshot.entry(override).id());
        assertEquals(
                List.of(base.resolve("textures/block/rock.png").toAbsolutePath(), override),
                snapshot.providers(override),
                "The later folder's file wins, last");
        assertEquals(
                override,
                snapshot.uses(base.resolve("looks/block/rock.kvt")).stream()
                        .filter(l -> "texture".equals(l.label()))
                        .findFirst()
                        .orElseThrow()
                        .file(),
                "The look gets the winning file");
    }

    @Test
    void theCacheIsReusedForUnchangedFilesOnly(@TempDir Path temp) throws Exception {
        final Path base = temp.resolve("plugins/Base/data");
        write(base.resolve("models/block/cube.ika"), "ika");
        final Path look = base.resolve("looks/block/rock.kvt");
        write(look, "{model:\"base:block/cube\", texture:\"base:block/rock\"}");
        final Path other = base.resolve("looks/block/other.kvt");
        write(other, "{model:\"base:block/cube\"}");
        final AssetIndex index = index();
        final List<AssetIndex.Root> roots = List.of(AssetIndex.Root.of(base));
        final Path cache = temp.resolve("cache/asset-index.yml");
        AssetIndex.save(index.scan(roots, null), cache);
        final AssetIndex.Snapshot loaded = index.load(cache, roots);
        assertNotNull(loaded);
        assertEquals(1, loaded.problems().size(), "The texture is missing");

        write(base.resolve("textures/block/rock.png"), "png");
        write(look, "{model:\"base:block/cube\"}");
        Files.setLastModifiedTime(look, FileTime.fromMillis(System.currentTimeMillis() + 5000));
        final AssetIndex.Snapshot again = index.scan(roots, loaded);
        assertEquals(List.of(), again.problems(), "The changed look was read again");
        assertSame(
                loaded.entry(other), again.entry(other), "The unchanged one came from the cache");
        assertFalse(again.usedBy(base.resolve("models/block/cube.ika")).isEmpty());
    }

    @Test
    void aRootInsideAnotherIndexesItsOwnFiles(@TempDir Path temp) throws Exception {
        final Path outer = temp.resolve("game");
        final Path data = outer.resolve("plugins/Base/data");
        final Path look = data.resolve("looks/block/rock.kvt");
        write(look, "{model:\"base:block/cube\"}");
        write(data.resolve("models/block/cube.ika"), "ika");
        write(outer.resolve("art/rock.png"), "png");
        final AssetIndex index = index();
        // The outer root first, which used to take every file under it
        final List<AssetIndex.Root> roots =
                List.of(AssetIndex.Root.of(outer), AssetIndex.Root.of(data));
        final AssetIndex.Snapshot snapshot = index.scan(roots, null);
        assertEquals(1, snapshot.entry(look).root(), "The look is the data folder's");
        assertNotNull(snapshot.entry(look).id(), "so it has its ID");
        assertEquals(0, snapshot.entry(outer.resolve("art/rock.png")).root());
        assertTrue(index.scan(roots, snapshot).sameAs(snapshot), "Nothing changed");
    }

    private static void write(Path file, String text) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
