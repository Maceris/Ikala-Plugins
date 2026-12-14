package com.ikalagaming.converter.modelgraph.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Tests reading and writing glbs. */
class GlbTest {
    /** Meshes of triangles and of lines, with materials and point groups, read back as written. */
    @Test
    void testRoundTrip(@TempDir Path folder) throws IOException {
        final Glb.Writer writer = new Glb.Writer();
        final int red = writer.material(new Glb.Material("red", new float[] {1, 0, 0, 1}, 0.5f));
        final float[] square = {0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0};
        writer.mesh(
                "slot_square",
                square,
                new float[] {0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1},
                List.of(new Glb.Primitive(Glb.TRIANGLES, new int[] {0, 1, 2, 0, 2, 3}, red)));
        writer.mesh(
                "seam_ring",
                square,
                null,
                List.of(new Glb.Primitive(Glb.LINES, new int[] {0, 1, 1, 2, 2, 3, 3, 0}, -1)));
        writer.pointGroups(Map.of("ring", new float[] {1, 2, 3}));
        final byte[] bytes = writer.bytes();
        assertEquals(0, bytes.length % 4);
        final Path file = folder.resolve("test.glb");
        Files.write(file, bytes);
        final Map<String, Glb.Piece> pieces = Glb.read(file);
        assertEquals(List.of("slot_square", "seam_ring"), List.copyOf(pieces.keySet()));
        assertArrayEquals(square, pieces.get("slot_square").positions());
        assertArrayEquals(new int[] {0, 1, 2, 0, 2, 3}, pieces.get("slot_square").triangles());
        assertEquals(0, pieces.get("slot_square").lines().length);
        assertEquals(8, pieces.get("seam_ring").lines().length);
        final int length = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12);
        final String json = new String(bytes, 20, length, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"pointGroups\":{\"ring\":[1.0,2.0,3.0]}"), json);
        assertTrue(json.contains("\"name\":\"red\""), json);
    }

    /** Files that aren't glbs are refused. */
    @Test
    void testNotGlb(@TempDir Path folder) throws IOException {
        final Path file = folder.resolve("not.glb");
        Files.writeString(file, "hello, this isn't a glb at all");
        assertThrows(IOException.class, () -> Glb.read(file));
    }
}
