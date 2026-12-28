package com.ikalagaming.factory.save;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.ChunkPos;

import com.github.luben.zstd.Zstd;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

/** Tests for region files. */
class TestRegionFile {

    @TempDir Path folder;

    private static byte[] text(String value, int repeats) {
        return value.repeat(repeats).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] noise(int size, long seed) {
        final byte[] data = new byte[size];
        final SplittableRandom random = new SplittableRandom(seed);
        for (int i = 0; i < size; ++i) {
            data[i] = (byte) random.nextInt(256);
        }
        return data;
    }

    private int location(Path file, ChunkPos pos) throws IOException {
        final byte[] bytes = Files.readAllBytes(file);
        return ByteBuffer.wrap(bytes).getInt(RegionFile.LOCATIONS + 4 * RegionFile.index(pos));
    }

    @Test
    void testIndexOrderIsXThenZThenY() {
        assertEquals(0, RegionFile.index(new ChunkPos(0, 0, 0)));
        assertEquals(1, RegionFile.index(new ChunkPos(1, 0, 0)));
        assertEquals(16, RegionFile.index(new ChunkPos(0, 0, 1)));
        assertEquals(256, RegionFile.index(new ChunkPos(0, 1, 0)));
        assertEquals(4095, RegionFile.index(new ChunkPos(-1, -1, -1)));
        assertEquals(1, RegionFile.index(new ChunkPos(17, 32, -16)));
    }

    @Test
    void testNames() {
        assertEquals("r.1.-2.0.reg", RegionFile.name(1, -2, 0));
        assertEquals("c.17.-30.4.chunk", RegionFile.overflowName(new ChunkPos(17, -30, 4)));
        assertEquals(new ChunkPos(-1, 0, 1), ChunkStore.region(new ChunkPos(-1, 15, 16)));
    }

    /** One entry that points nowhere doesn't take the region's other chunks with it. */
    @Test
    void testBrokenEntryIsAlone() throws IOException {
        final ChunkPos good = new ChunkPos(1, 0, 0);
        final ChunkPos bad = new ChunkPos(2, 0, 0);
        final ChunkPos added = new ChunkPos(3, 0, 0);
        final Path file;
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            file = region.getFile();
            region.write(good, text("good", 10), 1, 0);
            region.write(bad, text("bad", 10), 1, 0);
        }
        final byte[] bytes = Files.readAllBytes(file);
        // Just past the end, where the next record would go
        final int past = bytes.length / RegionFile.SECTOR_BYTES;
        ByteBuffer.wrap(bytes)
                .putInt(RegionFile.LOCATIONS + 4 * RegionFile.index(bad), past << 8 | 1);
        Files.write(file, bytes);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertArrayEquals(text("good", 10), region.read(good).orElseThrow());
            assertThrows(IOException.class, () -> region.read(bad));
            region.write(added, noise(3 * RegionFile.SECTOR_BYTES, 1), 1, 0);
        }
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertThrows(IOException.class, () -> region.read(bad), "It isn't the new chunk's");
            region.write(bad, text("mended", 1), 2, 0);
            assertArrayEquals(text("mended", 1), region.read(bad).orElseThrow());
            assertArrayEquals(text("good", 10), region.read(good).orElseThrow());
            assertArrayEquals(
                    noise(3 * RegionFile.SECTOR_BYTES, 1), region.read(added).orElseThrow());
        }
    }

    /** A file cut off inside its header can't hold a record, so it starts over. */
    @Test
    void testShortFile() throws IOException {
        final ChunkPos pos = new ChunkPos(1, 0, 0);
        Files.write(folder.resolve(RegionFile.name(0, 0, 0)), noise(100, 3));
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertEquals(0, region.count());
            region.write(pos, text("new", 1), 1, 0);
        }
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertArrayEquals(text("new", 1), region.read(pos).orElseThrow());
        }
    }

    @Test
    void testFileOnlyMadeOnWrite() throws IOException {
        final ChunkPos pos = new ChunkPos(3, 4, 5);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertEquals(Optional.empty(), region.read(pos));
            assertFalse(Files.exists(region.getFile()));
            region.write(pos, text("stone ", 100), 1234, 0xF0L);
            assertTrue(Files.exists(region.getFile()));
        }
    }

    @Test
    void testRoundTripAcrossReopening() throws IOException {
        final ChunkPos a = new ChunkPos(-16, -1, 31);
        final ChunkPos b = new ChunkPos(-1, -16, 16);
        try (RegionFile region = new RegionFile(folder, -1, -1, 1)) {
            region.write(a, text("a", 5000), 100, 7);
            region.write(b, noise(9000, 1), 200, -1);
        }
        try (RegionFile region = new RegionFile(folder, -1, -1, 1)) {
            assertEquals(2, region.count());
            assertArrayEquals(text("a", 5000), region.read(a).orElseThrow());
            assertArrayEquals(noise(9000, 1), region.read(b).orElseThrow());
            assertEquals(100, region.timestamp(a));
            assertEquals(7, region.mask(a));
            assertEquals(-1, region.mask(b));
            assertFalse(region.has(new ChunkPos(-2, -1, 31)));
        }
    }

    @Test
    void testHeaderAndRecordLayout() throws IOException {
        final ChunkPos pos = new ChunkPos(2, 0, 1);
        final Path file;
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.write(pos, text("x", 10), 99, 5);
            file = region.getFile();
        }
        final ByteBuffer bytes = ByteBuffer.wrap(Files.readAllBytes(file));
        assertEquals(0, bytes.capacity() % RegionFile.SECTOR_BYTES);
        final int location = bytes.getInt(4 * 18);
        final int offset = location >>> 8;
        assertEquals(RegionFile.HEADER_SECTORS, offset);
        assertEquals(1, location & 0xFF);
        assertEquals(99, bytes.getLong(RegionFile.TIMESTAMPS + 8 * 18));
        assertEquals(5, bytes.getLong(RegionFile.MASKS + 8 * 18));
        final int start = offset * RegionFile.SECTOR_BYTES;
        assertTrue(bytes.getInt(start) > 1);
        assertEquals(RegionFile.ZSTD, bytes.get(start + 4));
    }

    @Test
    void testRewriteUsesNewSectorsAndFreesOld() throws IOException {
        final ChunkPos a = new ChunkPos(0, 0, 0);
        final ChunkPos b = new ChunkPos(1, 0, 0);
        final Path file;
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            file = region.getFile();
            region.write(a, noise(3 * RegionFile.SECTOR_BYTES, 2), 1, 0);
            final int first = location(file, a);
            region.write(a, noise(3 * RegionFile.SECTOR_BYTES, 3), 2, 0);
            final int second = location(file, a);
            assertNotEquals(first >>> 8, second >>> 8, "Old data stays until the new is down");
            region.write(b, text("b", 10), 3, 0);
            assertEquals(first >>> 8, location(file, b) >>> 8, "Freed sectors are reused");
            assertArrayEquals(noise(3 * RegionFile.SECTOR_BYTES, 3), region.read(a).orElseThrow());
        }
    }

    @Test
    void testOversizedChunkGoesToItsOwnFile() throws IOException {
        final ChunkPos pos = new ChunkPos(5, 6, 7);
        final byte[] big = noise(1_200_000, 4);
        final Path overflow = folder.resolve(RegionFile.overflowName(pos));
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.write(pos, big, 1, 0);
            assertTrue(Files.exists(overflow));
            assertEquals(1, location(region.getFile(), pos) & 0xFF);
        }
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertArrayEquals(big, region.read(pos).orElseThrow());
            region.write(pos, text("small", 3), 2, 0);
            assertFalse(Files.exists(overflow));
            assertArrayEquals(text("small", 3), region.read(pos).orElseThrow());
        }
    }

    /** Data compressed beforehand is written exactly as data compressed while writing. */
    @Test
    void testCompressedBeforehand() throws IOException {
        final ChunkPos pos = new ChunkPos(2, 1, 0);
        final byte[] data = text("compressed", 5000);
        final Path file = folder.resolve(RegionFile.name(0, 0, 0));
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.write(pos, data, 7, 3);
        }
        final byte[] expected = Files.readAllBytes(file);
        Files.delete(file);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.writeCompressed(pos, RegionFile.compress(data), 7, 3);
            assertArrayEquals(data, region.read(pos).orElseThrow());
        }
        assertArrayEquals(expected, Files.readAllBytes(file));
    }

    @Test
    void testRemove() throws IOException {
        final ChunkPos pos = new ChunkPos(1, 1, 1);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.write(pos, text("x", 10), 1, 1);
            region.remove(pos);
            assertFalse(region.has(pos));
        }
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertEquals(Optional.empty(), region.read(pos));
            assertEquals(0, region.count());
        }
    }

    /** Point a chunk's record at hand-made data with a compression type. */
    private Path handMade(ChunkPos pos, byte[] stored, int type) throws IOException {
        final Path file;
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.write(pos, text("x", 1), 1, 0);
            file = region.getFile();
        }
        final ByteBuffer bytes = ByteBuffer.wrap(Files.readAllBytes(file));
        final int start = RegionFile.HEADER_SECTORS * RegionFile.SECTOR_BYTES;
        final ByteBuffer out =
                ByteBuffer.allocate(start + RegionFile.SECTOR_BYTES * (1 + stored.length / 4096));
        out.put(bytes.array(), 0, start);
        out.putInt(start, stored.length + 1);
        out.put(start + 4, (byte) type);
        out.put(start + 5, stored);
        final int sectors = (stored.length + 5 + 4095) / 4096;
        out.putInt(4 * RegionFile.index(pos), (RegionFile.HEADER_SECTORS << 8) | sectors);
        Files.write(file, out.array());
        return file;
    }

    @Test
    void testReadsUncompressedZlibAndGzip() throws IOException {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        handMade(pos, text("plain", 4), RegionFile.NONE);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertArrayEquals(text("plain", 4), region.read(pos).orElseThrow());
        }
        final ByteArrayOutputStream gzipped = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gzipped)) {
            out.write(text("zipped", 50));
        }
        handMade(pos, gzipped.toByteArray(), RegionFile.GZIP);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertArrayEquals(text("zipped", 50), region.read(pos).orElseThrow());
        }
        final ByteArrayOutputStream zlib = new ByteArrayOutputStream();
        try (DeflaterOutputStream out = new DeflaterOutputStream(zlib)) {
            out.write(text("deflated", 50));
        }
        handMade(pos, zlib.toByteArray(), RegionFile.ZLIB);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertArrayEquals(text("deflated", 50), region.read(pos).orElseThrow());
        }
    }

    @Test
    void testBrokenZstandardRefused() throws IOException {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        final byte[] whole = Zstd.compress(noise(5000, 9), RegionFile.ZSTD_LEVEL);
        handMade(pos, Arrays.copyOf(whole, whole.length / 2), RegionFile.ZSTD);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertThrows(IOException.class, () -> region.read(pos));
        }
    }

    @Test
    void testUnsupportedCompressionRefused() throws IOException {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        handMade(pos, text("?", 8), RegionFile.LZ4);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertThrows(IOException.class, () -> region.read(pos));
        }
    }

    @Test
    void testBrokenEntryRefused() throws IOException {
        final ChunkPos pos = new ChunkPos(0, 0, 0);
        final ChunkPos broken = new ChunkPos(9, 0, 0);
        final Path file;
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            region.write(pos, text("x", 1), 1, 0);
            file = region.getFile();
        }
        final byte[] bytes = Files.readAllBytes(file);
        ByteBuffer.wrap(bytes).putInt(4 * 9, (5000 << 8) | 1);
        Files.write(file, bytes);
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertThrows(IOException.class, () -> region.read(broken));
            assertArrayEquals(text("x", 1), region.read(pos).orElseThrow());
        }
    }

    @Test
    void testChunkOutsideRegionRefused() throws IOException {
        try (RegionFile region = new RegionFile(folder, 0, 0, 0)) {
            assertThrows(IllegalArgumentException.class, () -> region.read(new ChunkPos(16, 0, 0)));
        }
    }
}
