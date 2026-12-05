package com.ikalagaming.graphics.gui.data;

import static org.lwjgl.util.freetype.FreeType.FT_Done_Face;
import static org.lwjgl.util.freetype.FreeType.FT_Done_FreeType;
import static org.lwjgl.util.freetype.FreeType.FT_Err_Ok;
import static org.lwjgl.util.freetype.FreeType.FT_Get_Char_Index;
import static org.lwjgl.util.freetype.FreeType.FT_Init_FreeType;
import static org.lwjgl.util.freetype.FreeType.FT_New_Memory_Face;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Face;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds a test font with a legacy TrueType {@code kern} table, which is what FreeType's kerning
 * reads, from the committed Noto Sans test font (which only kerns through GPOS). The table is
 * spliced in at test time, so no system font or extra binary is needed.
 */
final class KernedFont {
    /** The size of the sfnt header before the table records. */
    private static final int HEADER_SIZE = 12;

    /** The size of each table record. */
    private static final int RECORD_SIZE = 16;

    /** The tag of the kerning table. */
    private static final String KERN = "kern";

    private KernedFont() {}

    /**
     * Copy a TrueType font, adding a {@code kern} table with one kerning pair. Any existing {@code
     * kern} table is replaced.
     *
     * @param font The font file.
     * @param left The character on the left of the pair.
     * @param right The character on the right of the pair.
     * @param value The kerning in font units, negative to pull the pair together.
     * @return The new font file.
     */
    static byte[] withKerningPair(byte[] font, char left, char right, short value) {
        final ByteBuffer source = ByteBuffer.wrap(font).order(ByteOrder.BIG_ENDIAN);
        final int version = source.getInt(0);
        final int tableCount = Short.toUnsignedInt(source.getShort(4));

        // Tags sort as bytes, which the table directory requires
        final Map<String, byte[]> tables = new TreeMap<>();
        for (int i = 0; i < tableCount; ++i) {
            final int record = HEADER_SIZE + i * RECORD_SIZE;
            final byte[] tag = new byte[4];
            source.get(record, tag);
            final int offset = source.getInt(record + 8);
            final int length = source.getInt(record + 12);
            final byte[] data = new byte[length];
            source.get(offset, data);
            tables.put(new String(tag, StandardCharsets.US_ASCII), data);
        }
        tables.put(KERN, kernTable(glyphIndex(font, left), glyphIndex(font, right), value));
        return assemble(version, tables);
    }

    /**
     * A version 0 {@code kern} table with one horizontal format 0 subtable of one pair.
     *
     * @param left The glyph index on the left.
     * @param right The glyph index on the right.
     * @param value The kerning in font units.
     * @return The table.
     */
    private static byte[] kernTable(int left, int right, short value) {
        final int subtableLength = 6 + 8 + 6;
        final ByteBuffer table = ByteBuffer.allocate(4 + subtableLength);
        // Table header: version 0, one subtable
        table.putShort((short) 0).putShort((short) 1);
        // Subtable header: version 0, length, coverage (horizontal, format 0)
        table.putShort((short) 0).putShort((short) subtableLength).putShort((short) 0x0001);
        // One pair, with the binary search fields for one entry
        table.putShort((short) 1).putShort((short) 6).putShort((short) 0).putShort((short) 0);
        table.putShort((short) left).putShort((short) right).putShort(value);
        return table.array();
    }

    /**
     * Write an sfnt file from its tables, each 4-byte aligned, with checksums.
     *
     * @param version The sfnt version.
     * @param tables The tables by tag, in tag order.
     * @return The font file.
     */
    private static byte[] assemble(int version, Map<String, byte[]> tables) {
        final int count = tables.size();
        int size = HEADER_SIZE + count * RECORD_SIZE;
        for (byte[] data : tables.values()) {
            size += align(data.length);
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        final int entrySelector = 31 - Integer.numberOfLeadingZeros(count);
        final int searchRange = (1 << entrySelector) * RECORD_SIZE;
        out.putInt(version)
                .putShort((short) count)
                .putShort((short) searchRange)
                .putShort((short) entrySelector)
                .putShort((short) (count * RECORD_SIZE - searchRange));

        int offset = HEADER_SIZE + count * RECORD_SIZE;
        int record = HEADER_SIZE;
        for (Map.Entry<String, byte[]> entry : tables.entrySet()) {
            final byte[] data = entry.getValue();
            out.put(record, entry.getKey().getBytes(StandardCharsets.US_ASCII));
            out.putInt(record + 4, checksum(data));
            out.putInt(record + 8, offset);
            out.putInt(record + 12, data.length);
            out.put(offset, data);
            offset += align(data.length);
            record += RECORD_SIZE;
        }
        return out.array();
    }

    private static int align(int length) {
        return (length + 3) & ~3;
    }

    /** The sum of the table as big endian 32-bit words, padded with zeros. */
    private static int checksum(byte[] data) {
        int sum = 0;
        for (int i = 0; i < data.length; i += 4) {
            int word = 0;
            for (int j = 0; j < 4; ++j) {
                word = (word << 8) | (i + j < data.length ? data[i + j] & 0xFF : 0);
            }
            sum += word;
        }
        return sum;
    }

    /**
     * Look up the glyph index of a character through FreeType.
     *
     * @param font The font file.
     * @param c The character.
     * @return The glyph index.
     */
    private static int glyphIndex(byte[] font, char c) {
        final ByteBuffer data = MemoryUtil.memAlloc(font.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            data.put(font).flip();
            final PointerBuffer library = stack.mallocPointer(1);
            if (FT_Init_FreeType(library) != FT_Err_Ok) {
                throw new IllegalStateException("Unable to start FreeType");
            }
            try {
                final PointerBuffer face = stack.mallocPointer(1);
                if (FT_New_Memory_Face(library.get(0), data, 0, face) != FT_Err_Ok) {
                    throw new IllegalArgumentException("Unable to read the font");
                }
                final FT_Face loaded = FT_Face.create(face.get(0));
                try {
                    final int index = (int) FT_Get_Char_Index(loaded, c);
                    if (index == 0) {
                        throw new IllegalArgumentException("The font has no glyph for " + c);
                    }
                    return index;
                } finally {
                    FT_Done_Face(loaded);
                }
            } finally {
                FT_Done_FreeType(library.get(0));
            }
        } finally {
            MemoryUtil.memFree(data);
        }
    }
}
