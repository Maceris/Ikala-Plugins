package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.TextureHandle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests the model graph's slot looks: texture graphs made into textures, made again when their file
 * changes with the pixels going into the same textures, and textures released when a pick changes.
 */
class SlotLooksTest {
    /** The slot the tests pick for. */
    private static final String LEAF = "leaf";

    /** The texture graph's file name. */
    private static final String GRAPH = "leaf.texgraph.yml";

    /** A second's nanoseconds, past the looks' check interval. */
    private static final long SECOND = 1_000_000_000L;

    /** Green, as the texture graph's color. */
    private static final String GREEN = "#30a030";

    /** Red, as the texture graph's color after an edit. */
    private static final String RED = "#a03030";

    /** Stands in for the GPU's textures, keeping each texture's pixels. */
    private static final class FakeUploads implements SlotLooks.Uploads {
        /** Each loaded texture's pixels, by slot number. */
        final Map<Integer, byte[]> pixels = new HashMap<>();

        /** The textures made. */
        final List<TextureHandle> loaded = new ArrayList<>();

        /** How many times pixels were replaced. */
        int updates;

        /** The textures released. */
        final List<TextureHandle> released = new ArrayList<>();

        @Override
        public TextureHandle load(ByteBuffer data, Format format, int width, int height) {
            final TextureHandle handle = new TextureHandle(loaded.size(), 1, width, height, format);
            loaded.add(handle);
            pixels.put(handle.slot(), copy(data));
            return handle;
        }

        @Override
        public void update(TextureHandle texture, ByteBuffer data) {
            ++updates;
            pixels.put(texture.slot(), copy(data));
        }

        @Override
        public boolean isValid(TextureHandle texture) {
            return !released.contains(texture);
        }

        @Override
        public void release(TextureHandle texture) {
            if (texture != null) {
                released.add(texture);
            }
        }

        /**
         * Copy pixels, as the GPU's textures do before returning.
         *
         * @param data The pixels.
         * @return A copy.
         */
        private static byte[] copy(ByteBuffer data) {
            final byte[] out = new byte[data.remaining()];
            data.duplicate().get(out);
            return out;
        }

        /**
         * The textures not released.
         *
         * @return Them.
         */
        List<TextureHandle> live() {
            return loaded.stream().filter(handle -> !released.contains(handle)).toList();
        }

        /**
         * The first live sRGB texture, the base color.
         *
         * @return It.
         */
        TextureHandle color() {
            return live().stream()
                    .filter(handle -> handle.format() == Format.R8G8B8A8_SRGB)
                    .findFirst()
                    .orElse(null);
        }
    }

    /**
     * A texture graph of one color on every face.
     *
     * @param color The color, as #rrggbb.
     * @return Its YAML.
     */
    private static String graph(String color) {
        return
                """
                texture graph: 1
                size: [16, 16]
                seed: 1
                nodes:
                  all1:
                    type: output/all
                    version: 1
                    at: [240, 0]
                  color1:
                    type: input/color
                    version: 1
                    at: [0, 0]
                    set:
                      color: '%s'
                links:
                  - color1.color > all1.color
                """
                .formatted(color);
    }

    /**
     * Write the texture graph with a change time a few seconds later than the last.
     *
     * @param folder The folder.
     * @param color Its color.
     * @param seconds Its change time, in seconds.
     * @throws IOException If it can't be written.
     */
    private static void write(Path folder, String color, long seconds) throws IOException {
        final Path file = folder.resolve(GRAPH);
        Files.writeString(file, graph(color));
        Files.setLastModifiedTime(file, FileTime.fromMillis(seconds * 1000));
    }

    /**
     * The red, green and blue of a texture's first pixel.
     *
     * @param uploads The textures.
     * @param texture The texture.
     * @return The color, as #rrggbb.
     */
    private static String firstPixel(FakeUploads uploads, TextureHandle texture) {
        final byte[] data = uploads.pixels.get(texture.slot());
        return String.format("#%02x%02x%02x", data[0] & 0xff, data[1] & 0xff, data[2] & 0xff);
    }

    /** A picked texture graph is made and uploaded, then made again into the same textures. */
    @Test
    void testRemadeInPlace(@TempDir Path folder) throws IOException {
        write(folder, GREEN, 1000);
        final FakeUploads uploads = new FakeUploads();
        final AtomicLong clock = new AtomicLong(0);
        final SlotLooks looks = new SlotLooks(uploads, Runnable::run, clock::get);
        looks.pick(LEAF, GRAPH);
        // The first update starts making it; the next uploads what was made
        assertFalse(looks.update(folder));
        assertTrue(looks.update(folder), "new textures should be worn");
        final TextureHandle color = uploads.color();
        assertNotNull(color, "no base color: " + uploads.loaded);
        assertEquals(16, color.width());
        assertEquals(GREEN, firstPixel(uploads, color));
        final int made = uploads.loaded.size();

        // Not checked again within a second, even if the file changed
        write(folder, RED, 2000);
        clock.addAndGet(SECOND / 2);
        assertFalse(looks.update(folder));
        assertFalse(looks.update(folder));
        assertEquals(GREEN, firstPixel(uploads, color));

        clock.addAndGet(SECOND);
        looks.update(folder);
        assertFalse(looks.update(folder), "the same textures need not be worn again");
        assertEquals(made, uploads.loaded.size(), "no new textures");
        assertTrue(uploads.updates > 0);
        assertEquals(RED, firstPixel(uploads, color));
        assertEquals("", looks.problem());

        // An unchanged file isn't made again
        final int updates = uploads.updates;
        clock.addAndGet(2 * SECOND);
        looks.update(folder);
        looks.update(folder);
        assertEquals(updates, uploads.updates);
    }

    /** Picking another file, or none, releases the slot's textures; closing releases all. */
    @Test
    void testRelease(@TempDir Path folder) throws IOException {
        write(folder, GREEN, 1000);
        final FakeUploads uploads = new FakeUploads();
        final SlotLooks looks = new SlotLooks(uploads, Runnable::run, () -> 0);
        looks.pick(LEAF, GRAPH);
        looks.update(folder);
        looks.update(folder);
        assertFalse(uploads.live().isEmpty());
        looks.pick(LEAF, null);
        assertTrue(uploads.live().isEmpty(), "still loaded: " + uploads.live());
        assertTrue(looks.picks().isEmpty());

        looks.pick(LEAF, " " + GRAPH + " ");
        assertEquals(Map.of(LEAF, GRAPH), looks.picks());
        looks.update(folder);
        looks.update(folder);
        assertFalse(uploads.live().isEmpty());
        looks.close();
        assertTrue(uploads.live().isEmpty(), "still loaded: " + uploads.live());
    }

    /** Picking every slot at once replaces the picks, in order, and releases what was loaded. */
    @Test
    void testPickAll(@TempDir Path folder) throws IOException {
        write(folder, GREEN, 1000);
        final FakeUploads uploads = new FakeUploads();
        final SlotLooks looks = new SlotLooks(uploads, Runnable::run, () -> 0);
        looks.pick(LEAF, GRAPH);
        looks.update(folder);
        looks.update(folder);
        final Map<String, String> all = new LinkedHashMap<>();
        all.put("stem", "bark.material.yml");
        all.put("berry", GRAPH);
        looks.pickAll(all);
        assertEquals(List.copyOf(all.entrySet()), List.copyOf(looks.picks().entrySet()));
        assertTrue(uploads.live().isEmpty());
    }

    /** A missing file or a broken graph is a problem, not a failure, and makes no textures. */
    @Test
    void testProblems(@TempDir Path folder) throws IOException {
        final FakeUploads uploads = new FakeUploads();
        final SlotLooks looks = new SlotLooks(uploads, Runnable::run, () -> 0);
        looks.pick(LEAF, "missing.texgraph.yml");
        looks.update(folder);
        assertTrue(looks.problem().startsWith(LEAF + ": can't read"), looks.problem());

        Files.writeString(folder.resolve(GRAPH), "texture graph: 1\nnodes: [");
        looks.pick(LEAF, GRAPH);
        looks.update(folder);
        looks.update(folder);
        assertTrue(looks.problem().startsWith(LEAF + ": "), looks.problem());
        assertTrue(uploads.live().isEmpty());
    }

    /** A graph not saved yet has no folder, so nothing is read. */
    @Test
    void testNoFolder() {
        final FakeUploads uploads = new FakeUploads();
        final SlotLooks looks = new SlotLooks(uploads, Runnable::run, () -> 0);
        looks.pick(LEAF, GRAPH);
        assertFalse(looks.update(null));
        assertEquals("", looks.problem());
        assertTrue(uploads.loaded.isEmpty());
    }
}
