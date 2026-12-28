package com.ikalagaming.factory.save;

import com.ikalagaming.factory.world.ChunkPos;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdInputStream;
import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.BitSet;
import java.util.Optional;
import java.util.zip.DataFormatException;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;

/**
 * One region file, {@code r.x.y.z.reg}: a cube of {@value #WIDTH}^3 chunk records. A header of
 * three tables (locations, timestamps and opacity masks) is followed by records in 4 KiB sectors.
 * Changing a record writes it to free sectors first and points the header at it only once the data
 * is on disk, so a crash leaves the old record or the new one. See the Save File Format design doc.
 *
 * <p>Not thread safe; {@link ChunkStore} guards it.
 *
 * @author Ches Burks
 */
@Slf4j
public final class RegionFile implements Closeable {
    /** How many chunks a region is along each side. */
    public static final int WIDTH = 16;

    /** How many bits a chunk coordinate shifts right by to give its region's. */
    public static final int SHIFT = 4;

    /** How many chunk records a region holds. */
    public static final int CHUNKS = WIDTH * WIDTH * WIDTH;

    /** The size of a sector, in bytes. */
    public static final int SECTOR_BYTES = 4096;

    /** Where the location table starts. */
    public static final int LOCATIONS = 0;

    /** Where the timestamp table starts. */
    public static final int TIMESTAMPS = 0x4000;

    /** Where the opacity mask table starts. */
    public static final int MASKS = 0xC000;

    /** How many sectors the header takes. */
    public static final int HEADER_SECTORS = 0x14000 / SECTOR_BYTES;

    /** The most sectors a record in the region may take; larger ones get their own file. */
    public static final int MAX_SECTORS = 255;

    /** The highest sector offset a location can hold, in three bytes. */
    public static final int MAX_OFFSET = (1 << 24) - 1;

    /** Compression type: Zstandard. What is written. */
    public static final int ZSTD = 1;

    /** Compression type: LZ4, reserved. */
    public static final int LZ4 = 2;

    /** Compression type: zlib (RFC 1950). */
    public static final int ZLIB = 3;

    /** Compression type: GZip (RFC 1952). */
    public static final int GZIP = 4;

    /** Compression type: none. */
    public static final int NONE = 5;

    /** Set on the compression type when the data is in the chunk's own overflow file. */
    public static final int EXTERNAL = 0x80;

    /** The extension of region files. */
    public static final String REGION_EXTENSION = ".reg";

    /** The extension of overflow files. */
    public static final String CHUNK_EXTENSION = ".chunk";

    /** The most bytes a record may decompress to, so a broken file can't use all memory. */
    public static final int MAX_DATA_BYTES = 64 << 20;

    /**
     * The Zstandard level records are written at: the library's default, which compresses chunks
     * well while costing little time on the saving thread.
     */
    public static final int ZSTD_LEVEL = 3;

    /** The bytes before a record's data: its length and compression type. */
    private static final int RECORD_HEADER_BYTES = 5;

    /** Which region this is, in region coordinates. */
    @Getter private final int x;

    /** Which region this is, in region coordinates. */
    @Getter private final int y;

    /** Which region this is, in region coordinates. */
    @Getter private final int z;

    /** The region file. */
    @Getter private final Path file;

    /** Location entries, as in the file. */
    private final int[] locations = new int[CHUNKS];

    /** Timestamps, as in the file. */
    private final long[] timestamps = new long[CHUNKS];

    /** Opacity masks, as in the file. */
    private final long[] masks = new long[CHUNKS];

    /** Which sectors hold the header or a record. */
    private final BitSet used = new BitSet();

    /**
     * Which entries point outside the file or into its header, by index. Their chunks can't be
     * read, but the region's others can.
     */
    private final BitSet broken = new BitSet();

    /** The open file, or null until the region's first record is written. */
    private FileChannel channel;

    /**
     * Open a region, reading its header if the file exists. A file that doesn't exist yet is only
     * made when a record is written.
     *
     * @param folder The folder of region files.
     * @param x The region's x.
     * @param y The region's y.
     * @param z The region's z.
     * @throws IOException If the file exists but can't be read.
     */
    public RegionFile(@NonNull Path folder, int x, int y, int z) throws IOException {
        this.x = x;
        this.y = y;
        this.z = z;
        file = folder.resolve(name(x, y, z));
        used.set(0, HEADER_SECTORS);
        if (Files.exists(file)) {
            channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE);
            try {
                if (channel.size() < (long) HEADER_SECTORS * SECTOR_BYTES) {
                    // Records come after the header, so it never held any or has lost them all
                    log.warn("Region file {} is cut short, so it holds no chunks", file);
                    channel.truncate(0);
                    pad((long) HEADER_SECTORS * SECTOR_BYTES);
                }
                readHeader();
            } catch (IOException | RuntimeException e) {
                channel.close();
                throw e;
            }
        }
    }

    /**
     * The name of a region's file.
     *
     * @param x The region's x.
     * @param y The region's y.
     * @param z The region's z.
     * @return The name, such as {@code r.1.-2.0.reg}.
     */
    public static String name(int x, int y, int z) {
        return "r." + x + "." + y + "." + z + REGION_EXTENSION;
    }

    /**
     * The name of a chunk's overflow file.
     *
     * @param pos The chunk.
     * @return The name, such as {@code c.17.-30.4.chunk}.
     */
    public static String overflowName(@NonNull ChunkPos pos) {
        return "c." + pos.x() + "." + pos.y() + "." + pos.z() + CHUNK_EXTENSION;
    }

    /**
     * A chunk's entry in its region's tables.
     *
     * @param pos The chunk.
     * @return The index, x then z then y.
     */
    public static int index(@NonNull ChunkPos pos) {
        return (pos.x() & (WIDTH - 1))
                + WIDTH * ((pos.z() & (WIDTH - 1)) + WIDTH * (pos.y() & (WIDTH - 1)));
    }

    /**
     * Whether the region holds a chunk.
     *
     * @param pos The chunk, which must be in this region.
     * @return True if it has a record.
     */
    public boolean has(@NonNull ChunkPos pos) {
        return locations[index(check(pos))] != 0;
    }

    /**
     * When a chunk was last written.
     *
     * @param pos The chunk, which must be in this region.
     * @return Epoch seconds, or 0 if it isn't stored.
     */
    public long timestamp(@NonNull ChunkPos pos) {
        return timestamps[index(check(pos))];
    }

    /**
     * A chunk's opacity mask.
     *
     * @param pos The chunk, which must be in this region.
     * @return One bit per 4x4x4 cell, set when every block in it is opaque; 0 if not stored.
     */
    public long mask(@NonNull ChunkPos pos) {
        return masks[index(check(pos))];
    }

    /**
     * Read a chunk's record.
     *
     * @param pos The chunk, which must be in this region.
     * @return The decompressed data, or empty if the chunk isn't stored.
     * @throws IOException If the record is broken or compressed in a way this can't read.
     */
    public Optional<byte[]> read(@NonNull ChunkPos pos) throws IOException {
        final int index = index(check(pos));
        final int location = locations[index];
        if (location == 0) {
            return Optional.empty();
        }
        if (broken.get(index)) {
            throw new IOException("The entry of chunk " + pos + " points outside " + file);
        }
        final int offset = location >>> 8;
        final int count = location & 0xFF;
        final ByteBuffer head = ByteBuffer.allocate(RECORD_HEADER_BYTES);
        readFully(head, (long) offset * SECTOR_BYTES);
        head.flip();
        final int length = head.getInt();
        final int type = head.get() & 0xFF;
        if (length < 1 || length + 4L > (long) count * SECTOR_BYTES) {
            throw new IOException("Chunk " + pos + " has a bad length " + length + " in " + file);
        }
        final byte[] stored;
        if ((type & EXTERNAL) != 0) {
            stored = Files.readAllBytes(file.resolveSibling(overflowName(pos)));
        } else {
            final ByteBuffer data = ByteBuffer.allocate(length - 1);
            readFully(data, (long) offset * SECTOR_BYTES + RECORD_HEADER_BYTES);
            stored = data.array();
        }
        return Optional.of(decompress(stored, type & ~EXTERNAL, pos));
    }

    /**
     * Write a chunk's record, replacing any it had, compressed with Zstandard. The old record stays
     * until the new one is on disk.
     *
     * @param pos The chunk, which must be in this region.
     * @param data The record's data.
     * @param timestamp When it changed, in epoch seconds.
     * @param mask Its opacity mask.
     * @throws IOException If it can't be written.
     */
    public void write(@NonNull ChunkPos pos, byte @NonNull [] data, long timestamp, long mask)
            throws IOException {
        writeCompressed(pos, compress(data), timestamp, mask);
    }

    /**
     * Compress a record's data as this writes it. Safe to call from any thread, so the slow part of
     * writing a record can be done before the region is locked.
     *
     * @param data The data.
     * @return It compressed, for {@link #writeCompressed}.
     */
    static byte[] compress(byte @NonNull [] data) {
        return Zstd.compress(data, ZSTD_LEVEL);
    }

    /**
     * Write a chunk's record like {@link #write}, from data already compressed.
     *
     * @param pos The chunk, which must be in this region.
     * @param compressed The record's data, from {@link #compress}.
     * @param timestamp When it changed, in epoch seconds.
     * @param mask Its opacity mask.
     * @throws IOException If it can't be written.
     */
    void writeCompressed(
            @NonNull ChunkPos pos, byte @NonNull [] compressed, long timestamp, long mask)
            throws IOException {
        final int index = index(check(pos));
        final Path overflow = file.resolveSibling(overflowName(pos));
        final boolean external = sectorsFor(compressed.length) > MAX_SECTORS;
        final ByteBuffer record;
        if (external) {
            final Path temporary = overflow.resolveSibling(overflow.getFileName() + ".tmp");
            Files.write(temporary, compressed);
            Files.move(
                    temporary,
                    overflow,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            record = recordOf(new byte[0], ZSTD | EXTERNAL);
        } else {
            record = recordOf(compressed, ZSTD);
        }
        open();
        final int count = Math.ceilDiv(record.remaining(), SECTOR_BYTES);
        final int offset = allocate(count);
        final long start = (long) offset * SECTOR_BYTES;
        while (record.hasRemaining()) {
            channel.write(record, start + record.position());
        }
        pad(start + (long) count * SECTOR_BYTES);
        channel.force(false);
        final int before = replaceable(index);
        setEntry(index, (offset << 8) | count, timestamp, mask);
        broken.clear(index);
        free(before);
        if (!external) {
            Files.deleteIfExists(overflow);
        }
    }

    /**
     * Remove a chunk's record, as when what it held is gone.
     *
     * @param pos The chunk, which must be in this region.
     * @throws IOException If the header can't be written.
     */
    public void remove(@NonNull ChunkPos pos) throws IOException {
        final int index = index(check(pos));
        if (locations[index] == 0) {
            return;
        }
        final int before = replaceable(index);
        setEntry(index, 0, 0, 0);
        broken.clear(index);
        free(before);
        Files.deleteIfExists(file.resolveSibling(overflowName(pos)));
    }

    /**
     * How many chunks are stored.
     *
     * @return The count.
     */
    public int count() {
        int count = 0;
        for (int location : locations) {
            if (location != 0) {
                ++count;
            }
        }
        return count;
    }

    /**
     * Whether the file was closed under it, as when a thread reading it was interrupted. Such a
     * region must be opened again.
     *
     * @return True if it can't be used any more.
     */
    public boolean isLost() {
        return channel != null && !channel.isOpen();
    }

    @Override
    public void close() throws IOException {
        if (channel != null) {
            channel.close();
            channel = null;
        }
    }

    /**
     * Make sure a chunk is in this region.
     *
     * @param pos The chunk.
     * @return The chunk.
     */
    private ChunkPos check(@NonNull ChunkPos pos) {
        if (pos.x() >> SHIFT != x || pos.y() >> SHIFT != y || pos.z() >> SHIFT != z) {
            throw new IllegalArgumentException(pos + " isn't in region " + x + "," + y + "," + z);
        }
        return pos;
    }

    /**
     * Open the file for writing, making it with an empty header if needed.
     *
     * @throws IOException If it can't be made.
     */
    private void open() throws IOException {
        if (channel != null) {
            return;
        }
        Files.createDirectories(file.getParent());
        channel =
                FileChannel.open(
                        file,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.READ,
                        StandardOpenOption.WRITE);
        if (channel.size() < (long) HEADER_SECTORS * SECTOR_BYTES) {
            pad((long) HEADER_SECTORS * SECTOR_BYTES);
        }
    }

    /**
     * Read the header tables, marking the sectors records use.
     *
     * @throws IOException If the file can't be read.
     */
    private void readHeader() throws IOException {
        final ByteBuffer header =
                ByteBuffer.allocate(HEADER_SECTORS * SECTOR_BYTES).order(ByteOrder.BIG_ENDIAN);
        readFully(header, 0);
        header.flip();
        final long sectors = channel.size() / SECTOR_BYTES;
        for (int i = 0; i < CHUNKS; ++i) {
            final int location = header.getInt(LOCATIONS + 4 * i);
            timestamps[i] = header.getLong(TIMESTAMPS + 8 * i);
            masks[i] = header.getLong(MASKS + 8 * i);
            final int offset = location >>> 8;
            final int count = location & 0xFF;
            if (location == 0) {
                continue;
            }
            locations[i] = location;
            if (offset < HEADER_SECTORS || count == 0 || offset + count > sectors) {
                log.warn("Chunk entry {} points outside {}", i, file);
                broken.set(i);
            }
            // Broken ones too, or the entry would point at whatever is written there next
            used.set(offset, offset + count);
        }
    }

    /**
     * Find free sectors for a record, past the end of the file if need be.
     *
     * @param count How many sectors.
     * @return The first sector.
     * @throws IOException If the region is full.
     */
    private int allocate(int count) throws IOException {
        int start = used.nextClearBit(HEADER_SECTORS);
        while (true) {
            final int end = used.nextSetBit(start);
            if (end < 0 || end - start >= count) {
                break;
            }
            start = used.nextClearBit(end);
        }
        if (start + count > MAX_OFFSET) {
            throw new IOException("Region file " + file + " is full");
        }
        used.set(start, start + count);
        return start;
    }

    /**
     * The location whose sectors can be freed once a chunk's entry is replaced.
     *
     * @param index The chunk's index.
     * @return Its location, or 0 if it has none or it is broken, since then the sectors it names
     *     may be another chunk's.
     */
    private int replaceable(int index) {
        return broken.get(index) ? 0 : locations[index];
    }

    /**
     * Free a record's sectors.
     *
     * @param location Its old location entry, or 0.
     */
    private void free(int location) {
        if (location != 0) {
            final int offset = location >>> 8;
            used.clear(offset, offset + (location & 0xFF));
        }
    }

    /**
     * Write a chunk's three header entries and force them to disk.
     *
     * @param index The chunk's index.
     * @param location The location.
     * @param timestamp The timestamp.
     * @param mask The opacity mask.
     * @throws IOException If they can't be written.
     */
    private void setEntry(int index, int location, long timestamp, long mask) throws IOException {
        open();
        locations[index] = location;
        timestamps[index] = timestamp;
        masks[index] = mask;
        writeFully(ByteBuffer.allocate(4).putInt(0, location), LOCATIONS + 4L * index);
        writeFully(ByteBuffer.allocate(8).putLong(0, timestamp), TIMESTAMPS + 8L * index);
        writeFully(ByteBuffer.allocate(8).putLong(0, mask), MASKS + 8L * index);
        channel.force(false);
    }

    /**
     * Make the file at least a size, with zeros.
     *
     * @param size The size in bytes.
     * @throws IOException If it can't be written.
     */
    private void pad(long size) throws IOException {
        final long current = channel.size();
        if (current < size) {
            writeFully(ByteBuffer.allocate((int) (size - current)), current);
        }
    }

    /**
     * Read until a buffer is full.
     *
     * @param buffer The buffer.
     * @param position Where in the file.
     * @throws IOException If the file ends first.
     */
    private void readFully(ByteBuffer buffer, long position) throws IOException {
        long at = position;
        while (buffer.hasRemaining()) {
            final int read = channel.read(buffer, at);
            if (read < 0) {
                throw new IOException("Unexpected end of " + file);
            }
            at += read;
        }
    }

    /**
     * Write a whole buffer.
     *
     * @param buffer The buffer.
     * @param position Where in the file.
     * @throws IOException If it can't be written.
     */
    private void writeFully(ByteBuffer buffer, long position) throws IOException {
        long at = position;
        while (buffer.hasRemaining()) {
            at += channel.write(buffer, at);
        }
    }

    /**
     * How many sectors a record with this much compressed data takes.
     *
     * @param compressed The compressed data's size.
     * @return The sector count.
     */
    private static int sectorsFor(int compressed) {
        return Math.ceilDiv(compressed + RECORD_HEADER_BYTES, SECTOR_BYTES);
    }

    /**
     * A record: its length, compression type and data.
     *
     * @param compressed The compressed data.
     * @param type The compression type.
     * @return The record, ready to write.
     */
    private static ByteBuffer recordOf(byte[] compressed, int type) {
        final ByteBuffer record = ByteBuffer.allocate(RECORD_HEADER_BYTES + compressed.length);
        record.putInt(compressed.length + 1).put((byte) type).put(compressed).flip();
        return record;
    }

    /**
     * Decompress a record's data.
     *
     * @param stored The stored data.
     * @param type The compression type, without {@link #EXTERNAL}.
     * @param pos The chunk, for messages.
     * @return The data.
     * @throws IOException If the type isn't one this reads, or the data is broken or too large.
     */
    private byte[] decompress(byte[] stored, int type, ChunkPos pos) throws IOException {
        return switch (type) {
            case NONE -> stored;
            case ZLIB -> inflate(stored, pos);
            case ZSTD -> readAll(new ZstdInputStream(new ByteArrayInputStream(stored)), pos);
            case GZIP -> readAll(new GZIPInputStream(new ByteArrayInputStream(stored)), pos);
            default ->
                    throw new IOException(
                            "Chunk " + pos + " uses compression type " + type + ", unsupported");
        };
    }

    /**
     * Read a decompressing stream to its end, then close it.
     *
     * @param stream The stream.
     * @param pos The chunk, for messages.
     * @return The data.
     * @throws IOException If the data is broken or too large.
     */
    private byte[] readAll(InputStream stream, ChunkPos pos) throws IOException {
        try (InputStream in = stream) {
            final byte[] data = in.readNBytes(MAX_DATA_BYTES + 1);
            if (data.length > MAX_DATA_BYTES) {
                throw new IOException("Chunk " + pos + " is too large in " + file);
            }
            return data;
        }
    }

    /**
     * Decompress zlib data.
     *
     * @param stored The stored data.
     * @param pos The chunk, for messages.
     * @return The data.
     * @throws IOException If the data is broken or too large.
     */
    private byte[] inflate(byte[] stored, ChunkPos pos) throws IOException {
        final Inflater inflater = new Inflater();
        try {
            inflater.setInput(stored);
            final ByteArrayOutputStream out = new ByteArrayOutputStream(stored.length * 4 + 64);
            final byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                final int count = inflater.inflate(buffer);
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IOException("Chunk " + pos + " ends early in " + file);
                }
                out.write(buffer, 0, count);
                if (out.size() > MAX_DATA_BYTES) {
                    throw new IOException("Chunk " + pos + " is too large in " + file);
                }
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("Chunk " + pos + " is broken in " + file, e);
        } finally {
            inflater.end();
        }
    }
}
