package com.ikalagaming.graphics.asset;

import lombok.NonNull;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The material slots of a container's mesh, as a {@code SLOT} section: a name for each run of
 * triangles, so whoever registers the mesh can give each run its own material. The mesh's triangles
 * are sorted by slot, so each slot is one range. A mesh without this section is one slot. Written
 * as an optional section, so readers that only know {@code MESH} still open the file.
 *
 * <p>Version 1, little-endian like every payload: the slot count (int), then for each slot its
 * first triangle (int), its triangle count (int), and its name as a byte count (short) and that
 * many bytes of UTF-8.
 */
public final class SlotSection {

    /** The section's tag. */
    public static final int TAG = SectionTag.of("SLOT");

    /** The version this code writes and reads. */
    public static final int VERSION = 1;

    /** The longest name a slot may have, in bytes of UTF-8. */
    public static final int MAX_NAME_BYTES = Short.MAX_VALUE;

    /**
     * One slot: a name and the triangles drawn with its material.
     *
     * @param name The slot's name.
     * @param firstTriangle The first triangle in it.
     * @param triangleCount How many triangles it has.
     */
    public record Slot(@NonNull String name, int firstTriangle, int triangleCount) {
        /**
         * Check the range.
         *
         * @param name The slot's name.
         * @param firstTriangle The first triangle in it.
         * @param triangleCount How many triangles it has.
         */
        public Slot {
            if (firstTriangle < 0 || triangleCount < 0) {
                throw new IllegalArgumentException(
                        "Slot " + name + " has a negative triangle range");
            }
        }
    }

    /**
     * Encode slots.
     *
     * @param slots The slots, in order.
     * @return The payload, little-endian, from position 0 to its limit.
     * @throws IllegalArgumentException If a name is too long.
     */
    public static ByteBuffer encode(@NonNull List<Slot> slots) {
        final List<byte[]> names = new ArrayList<>(slots.size());
        int size = Integer.BYTES;
        for (Slot slot : slots) {
            final byte[] name = slot.name().getBytes(StandardCharsets.UTF_8);
            if (name.length > MAX_NAME_BYTES) {
                throw new IllegalArgumentException("A slot's name is too long: " + slot.name());
            }
            names.add(name);
            size += 2 * Integer.BYTES + Short.BYTES + name.length;
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(slots.size());
        for (int i = 0; i < slots.size(); ++i) {
            final Slot slot = slots.get(i);
            out.putInt(slot.firstTriangle());
            out.putInt(slot.triangleCount());
            out.putShort((short) names.get(i).length);
            out.put(names.get(i));
        }
        return out.flip();
    }

    /**
     * Decode slots.
     *
     * @param section The section.
     * @return The slots, in order.
     * @throws AssetFormatException If the section isn't slots this code can read, or is cut short.
     */
    public static List<Slot> decode(@NonNull Section section) {
        if (section.tag() != TAG) {
            throw new AssetFormatException(
                    "Expected a SLOT section, not " + SectionTag.toString(section.tag()));
        }
        if (section.version() != VERSION) {
            throw new AssetFormatException("Unsupported SLOT version " + section.version());
        }
        final ByteBuffer in = section.data();
        try {
            final int count = in.getInt();
            if (count < 0) {
                throw new AssetFormatException("A SLOT section has a negative count");
            }
            final List<Slot> slots = new ArrayList<>(Math.min(count, in.remaining()));
            for (int i = 0; i < count; ++i) {
                final int first = in.getInt();
                final int triangles = in.getInt();
                final int length = Short.toUnsignedInt(in.getShort());
                final byte[] name = new byte[length];
                in.get(name);
                if (first < 0 || triangles < 0) {
                    throw new AssetFormatException("A SLOT range is negative");
                }
                slots.add(new Slot(new String(name, StandardCharsets.UTF_8), first, triangles));
            }
            return slots;
        } catch (BufferUnderflowException e) {
            throw new AssetFormatException("The SLOT section is cut short", e);
        }
    }

    /** Static helpers only. */
    private SlotSection() {}
}
