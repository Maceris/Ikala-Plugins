package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetType;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.index.GameTypes;
import com.ikalagaming.converter.texgraph.TextureInstance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** What a tile's menu makes: names to copy, looks from textures, variants and copies. */
class AssetActionsTest {
    @TempDir Path temp;

    private Path data;

    private Path art;

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private AssetIndex.Snapshot scan() throws IOException {
        data = temp.resolve("plugins/Base/data");
        art = temp.resolve("art");
        final List<AssetType> types = new ArrayList<>(GameTypes.all());
        types.addAll(EditorTypes.all());
        return new AssetIndex(types)
                .scan(List.of(AssetIndex.Root.of(data), AssetIndex.Root.of(art)), null);
    }

    private AssetIndex.Entry entry(AssetIndex.Snapshot snapshot, Path file) {
        final AssetIndex.Entry entry = snapshot.entry(file.toAbsolutePath().normalize());
        assertNotNull(entry, file.toString());
        return entry;
    }

    @Test
    void namesAreIdsOrPathsUnderTheRoot() throws IOException {
        write(temp.resolve("plugins/Base/data/materials/rock.kvt"), "{}");
        write(temp.resolve("art/textures/rock.texgraph.yml"), "texture graph: 1\n");
        final AssetIndex.Snapshot snapshot = scan();
        assertEquals(
                "base:rock",
                AssetActions.nameOf(snapshot, entry(snapshot, data.resolve("materials/rock.kvt"))));
        assertEquals(
                "textures/rock.texgraph.yml",
                AssetActions.nameOf(
                        snapshot, entry(snapshot, art.resolve("textures/rock.texgraph.yml"))));
    }

    @Test
    void aTextureMakesALookOfItsPath() throws IOException {
        write(temp.resolve("plugins/Base/data/textures/block/rock.png"), "png");
        write(temp.resolve("plugins/Base/data/looks/block/rock.kvt"), "{}");
        final AssetIndex.Snapshot snapshot = scan();
        final AssetActions.Made look =
                AssetActions.lookFor(
                        snapshot, entry(snapshot, data.resolve("textures/block/rock.png")));
        assertNotNull(look);
        // Its own name is taken, so the next one
        assertEquals(
                data.resolve("looks/block/rock2.kvt").toAbsolutePath().normalize(), look.file());
        assertTrue(look.text().contains("texture:\"block/rock\""), look.text());
        assertNull(
                AssetActions.lookFor(
                        snapshot, entry(snapshot, data.resolve("looks/block/rock.kvt"))));
    }

    @Test
    void variantsAndCopies() throws IOException {
        write(
                temp.resolve("art/textures/block/rock.texgraph.yml"),
                "texture graph: 1\ntexture: 'block/rock'\n");
        write(temp.resolve("plugins/Base/data/materials/rock.kvt"), "{}");
        write(temp.resolve("plugins/Base/data/blocks/rock.kvt"), "{material:\"rock\"}");
        final AssetIndex.Snapshot snapshot = scan();

        final AssetActions.Made instance =
                AssetActions.duplicateOf(
                        entry(snapshot, art.resolve("textures/block/rock.texgraph.yml")));
        assertNotNull(instance);
        assertEquals("rock_variant.texinst.yml", instance.file().getFileName().toString());
        assertTrue(instance.text().contains("parent: 'rock.texgraph.yml'"), instance.text());
        assertTrue(instance.text().contains("texture: 'block/rock_variant'"), instance.text());
        instance.write();

        // An instance's variant is a child of it, with a texture of its own
        final AssetIndex.Snapshot again = scan();
        final AssetActions.Made child = AssetActions.duplicateOf(entry(again, instance.file()));
        assertNotNull(child);
        assertEquals("rock_variant_variant.texinst.yml", child.file().getFileName().toString());
        assertTrue(child.text().contains("texture: 'block/rock_variant_variant'"), child.text());
        assertEquals(
                List.of(),
                TextureInstance.chain(instance.file()).problems(),
                "The variant finds its graph");

        final AssetActions.Made material =
                AssetActions.duplicateOf(entry(again, data.resolve("materials/rock.kvt")));
        assertNotNull(material);
        assertEquals("{parent:\"rock\"}", material.text());
        assertEquals("rock_variant.kvt", material.file().getFileName().toString());

        final AssetActions.Made copy =
                AssetActions.duplicateOf(entry(again, data.resolve("blocks/rock.kvt")));
        assertNotNull(copy);
        assertEquals("copy", copy.what());
        assertEquals("rock_copy.kvt", copy.file().getFileName().toString());
        assertEquals("{material:\"rock\"}", copy.text());
        copy.write();
        assertEquals(
                "rock_copy2.kvt",
                AssetActions.duplicateOf(entry(scan(), data.resolve("blocks/rock.kvt")))
                        .file()
                        .getFileName()
                        .toString());
    }
}
