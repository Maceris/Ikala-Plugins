package com.ikalagaming.converter.workbench;

import static com.ikalagaming.converter.ContentFixture.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.converter.ContentFixture;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.texgraph.TextureInstance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** What a tile's menu makes: names to copy, looks from textures, variants and copies. */
class AssetActionsTest {
    @TempDir Path temp;

    private Path data;

    private Path art;

    private AssetIndex.Snapshot scan() {
        data = temp.resolve("plugins/Base/data");
        art = temp.resolve("art");
        return ContentFixture.index()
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
    void aTextureGraphsVariantIsAnInstanceAndSoIsThatOnes() throws IOException {
        write(
                temp.resolve("art/textures/block/rock.texgraph.yml"),
                "texture graph: 1\ntexture: 'block/rock'\n");
        final AssetIndex.Snapshot snapshot = scan();
        final AssetActions.Made instance =
                AssetActions.duplicateOf(
                        entry(snapshot, art.resolve("textures/block/rock.texgraph.yml")));
        assertNotNull(instance);
        assertEquals("rock_variant.texinst.yml", instance.file().getFileName().toString());
        assertTrue(instance.text().contains("parent: 'rock.texgraph.yml'"), instance.text());
        assertTrue(instance.text().contains("texture: 'block/rock_variant'"), instance.text());
        instance.write();
        assertEquals(
                List.of(),
                TextureInstance.chain(instance.file()).problems(),
                "The variant finds its graph");

        // An instance's variant is a child of it, with a texture of its own
        final AssetActions.Made child = AssetActions.duplicateOf(entry(scan(), instance.file()));
        assertNotNull(child);
        assertEquals("rock_variant_variant.texinst.yml", child.file().getFileName().toString());
        assertTrue(child.text().contains("texture: 'block/rock_variant_variant'"), child.text());
    }

    @Test
    void aMaterialsVariantHasItAsParent() throws IOException {
        write(temp.resolve("plugins/Base/data/materials/rock.kvt"), "{}");
        final AssetIndex.Snapshot snapshot = scan();
        final AssetActions.Made material =
                AssetActions.duplicateOf(entry(snapshot, data.resolve("materials/rock.kvt")));
        assertNotNull(material);
        assertEquals("{parent:\"rock\"}", material.text());
        assertEquals("rock_variant.kvt", material.file().getFileName().toString());
    }

    @Test
    void aBlocksCopyTakesTheNextFreeName() throws IOException {
        write(temp.resolve("plugins/Base/data/blocks/rock.kvt"), "{material:\"rock\"}");
        final AssetIndex.Snapshot snapshot = scan();
        final AssetActions.Made copy =
                AssetActions.duplicateOf(entry(snapshot, data.resolve("blocks/rock.kvt")));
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
