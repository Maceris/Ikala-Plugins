package com.ikalagaming.graphics.vulkan;

import static com.ikalagaming.graphics.vulkan.VulkanInstance.checkError;
import static org.lwjgl.vulkan.VK13.*;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.SurfaceStamp;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3dc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferCopy;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.imageio.ImageIO;

/**
 * The prints pressed into soft surfaces around the camera, see {@link DeformMath} for the field's
 * layout: a buffer of {@link DeformMath#SIZE} by {@link DeformMath#SIZE} texels the window scrolls
 * over, the column table of which surfaces stand where, and the stamps queued for the next frame.
 * The {@code DeformUpdate} stage clears what newly comes into the window, fills prints back in, and
 * presses the stamps, each frame.
 *
 * <p>The column table covers {@link DeformMath#TABLE_SIZE} columns a side around the camera, by
 * world column modulo that, each column's surfaces tagged with the column, so only the columns
 * newly covered are written as the camera moves, and all of them when the layers change. It is kept
 * on the CPU and copied to each frame in flight's buffer when it changed.
 *
 * <p>When a surface's top changes height, as snow builds up a step, the drawn top eases there over
 * its material's blend time: the table entry holds how far the drawn top still is from the new one,
 * written each frame while it eases, and prints pressed into the old top move to the new one, so
 * they rise with the surface at the same depth.
 */
@Slf4j
public final class DeformationField {

    /**
     * The size of a column table entry: its column, top, bottom, refill rate, flags and material,
     * padded.
     */
    public static final int ENTRY_SIZE = 8 * Integer.BYTES;

    /** Where a table entry's material index is. */
    static final int MATERIAL_OFFSET = 6 * Integer.BYTES;

    /** Where a table entry's eased offset is: how far the drawn top is from its top, in meters. */
    static final int EASE_OFFSET = 7 * Integer.BYTES;

    /** A column whose prints move to its surface's new top: its column, old key and new key. */
    public static final int REKEY_SIZE = 4 * Integer.BYTES;

    /** The most columns whose prints move in a frame; past it, prints there are lost. */
    private static final int MAX_REKEYS = 4096;

    /** The size of a stamp in the stamp buffer: four vec4s, see {@code deform.comp}. */
    public static final int STAMP_SIZE = 16 * Float.BYTES;

    /** Texels a workgroup of the stamp pass covers along each axis. */
    public static final int STAMP_GROUP = 8;

    /** The most a stamp's box may span, in texels: 8 m. */
    private static final int MAX_STAMP_TEXELS = 256;

    /** The most stamps pressed a frame; more wait for the next. */
    public static final int MAX_STAMPS = 1024;

    /** The longest step of time refill takes at once, in seconds, so a stall doesn't fill all. */
    private static final double MAX_STEP = 0.1;

    /**
     * How many columns out from the camera's column pressable surfaces are drawn as displaced
     * patches, along x or z, see {@code surface_patch.glsl}; past it they are flat tops.
     */
    public static final int PATCH_RADIUS = 32;

    /** How many levels of detail patches come in. */
    public static final int PATCH_LEVELS = 3;

    /** Quads along a side of a patch at the finest level; each level after has half as many. */
    public static final int PATCH_QUADS = 32;

    /**
     * The farthest a column may be from the camera's, along x or z, for each level of detail,
     * finest first. Keep in step with {@code patchLevel} in {@code surface_patch.glsl}.
     */
    private static final int[] PATCH_REACH = {3, 10, PATCH_RADIUS};

    /** The bytes before the patch instances: see {@code PatchFrame} in surface_patch.glsl. */
    public static final int PATCH_HEADER_SIZE = 48;

    /** A patch instance: its world column along x and z, its slot and its level, as an ivec4. */
    public static final int PATCH_INSTANCE_SIZE = 4 * Integer.BYTES;

    /** The most patches there can be: every slot of every column in reach. */
    private static final int MAX_PATCHES =
            (2 * PATCH_RADIUS + 1) * (2 * PATCH_RADIUS + 1) * DeformMath.SLOTS;

    /** A rectangle of world texels to clear: its first texel along x and z, and its size. */
    public record Clear(long x, long z, int width, int depth) {}

    /** The field, every frame's, device local. */
    @Getter private final SharedBuffer field;

    /** Each frame in flight's column table. */
    private final SharedBuffer[] tables = new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Which version of the table each frame's buffer holds. */
    private final long[] tableVersions = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Each frame in flight's stamps. */
    private final SharedBuffer[] stampBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** The table as built, kept on the CPU. */
    private final ByteBuffer table;

    /** Counts changes to {@link #table}. */
    private long tableVersion = 1;

    /** The registry version the table was built from, and its first column along x and z. */
    private long builtFrom = -1;

    private int tableX0;

    private int tableZ0;

    /** Whether the window has a place yet. */
    private boolean placed;

    /**
     * Whether anything was pressed since the field was last cleared whole: until then it is all
     * untouched, and clearing and filling back in are skipped.
     */
    private boolean pressed;

    /** The window's first world texel along x and z. */
    @Getter private long originX;

    @Getter private long originZ;

    /** When the field last filled back in, from {@link System#nanoTime()}. */
    private long lastNanos;

    /** Stamps for the next frame. */
    private final ConcurrentLinkedQueue<SurfaceStamp> queued = new ConcurrentLinkedQueue<>();

    /**
     * Each frame in flight's patches: the header the patch and baked shaders read, then the
     * instances, finest level first.
     */
    private final SharedBuffer[] patchBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /**
     * What each frame's instances were written for: the camera's column along x and z and the
     * table's version, so they are written again only when one changes.
     */
    private final long[][] patchKeys = new long[GraphicsManager.MAX_FRAMES_IN_FLIGHT][3];

    /** How many patches each frame has at each level. */
    private final int[][] patchCounts = new int[GraphicsManager.MAX_FRAMES_IN_FLIGHT][PATCH_LEVELS];

    /** Each frame in flight's columns whose prints move to a new top, see {@link #REKEY_SIZE}. */
    private final SharedBuffer[] rekeyBuffers =
            new SharedBuffer[GraphicsManager.MAX_FRAMES_IN_FLIGHT];

    /** Columns whose prints move next frame: column x, z, old key and new key, four ints each. */
    private final int[] rekeys = new int[MAX_REKEYS * 4];

    /** How many of {@link #rekeys} are filled. */
    private int rekeyCount;

    /** The registry's changes, taken each frame. */
    private final List<SurfaceRegistry.Change> changes = new ArrayList<>();

    /** The tops easing to a new height, in no order, and by column and bottom. */
    private final List<Blend> blends = new ArrayList<>();

    private final Map<BlendKey, Blend> blendsByKey = new HashMap<>();

    /**
     * A surface by its column and bottom, which stays as its top changes.
     *
     * @param x The world column along x.
     * @param z The world column along z.
     * @param bottom Its bottom, in meters.
     */
    private record BlendKey(int x, int z, float bottom) {}

    /** A top easing to a new height. */
    private static final class Blend {
        /** Which surface. */
        final BlendKey key;

        /** How far the drawn top started from the new top, in meters. */
        float from;

        /** When it started, from {@link System#nanoTime()}, and how long it takes, in seconds. */
        long start;

        float duration;

        /** Frames written since it finished, so every frame in flight's table is back at zero. */
        int finishedFrames;

        /**
         * Start one.
         *
         * @param key Which surface.
         */
        Blend(@NonNull BlendKey key) {
            this.key = key;
        }

        /**
         * How far the drawn top is from the new top now.
         *
         * @param now The time, from {@link System#nanoTime()}.
         * @return The offset, in meters.
         */
        float offset(long now) {
            return (float) (from * DeformMath.easeLeft((now - start) / 1e9, duration));
        }
    }

    /**
     * Make the field, cleared.
     *
     * @param state The Vulkan state.
     */
    public DeformationField(@NonNull VulkanState state) {
        final long bytes = (long) DeformMath.SIZE * DeformMath.SIZE * Integer.BYTES;
        field =
                SharedBuffer.allocateDeviceLocal(
                        bytes,
                        state,
                        VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
        final long tableBytes =
                (long) DeformMath.TABLE_SIZE
                        * DeformMath.TABLE_SIZE
                        * DeformMath.SLOTS
                        * ENTRY_SIZE;
        table = ByteBuffer.allocateDirect((int) tableBytes).order(ByteOrder.nativeOrder());
        for (int i = 0; i < tables.length; ++i) {
            tables[i] =
                    SharedBuffer.allocate(tableBytes, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            stampBuffers[i] =
                    SharedBuffer.allocate(
                            (long) MAX_STAMPS * STAMP_SIZE,
                            state,
                            VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        }
        state.immediateCommands.submit(
                state, commandBuffer -> vkCmdFillBuffer(commandBuffer, field.buffer, 0, bytes, 0));
        final long patchBytes = PATCH_HEADER_SIZE + (long) MAX_PATCHES * PATCH_INSTANCE_SIZE;
        for (int i = 0; i < patchBuffers.length; ++i) {
            patchBuffers[i] =
                    SharedBuffer.allocate(patchBytes, state, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
            // No patches until the first frame says otherwise
            patchBuffers[i]
                    .mapped(PATCH_HEADER_SIZE)
                    .putInt(RADIUS_OFFSET, -1)
                    .putInt(EASING_OFFSET, 0);
            patchKeys[i][2] = -1;
            rekeyBuffers[i] =
                    SharedBuffer.allocate(
                            (long) MAX_REKEYS * REKEY_SIZE,
                            state,
                            VK_BUFFER_USAGE_STORAGE_BUFFER_BIT);
        }
    }

    /** Where the window radius is in the patch header, -1 while no patches are drawn. */
    private static final int RADIUS_OFFSET = 36;

    /** Where the patch header says whether any top is easing, 0 for none, 1 otherwise. */
    private static final int EASING_OFFSET = 40;

    /**
     * How many quads a patch has along a side at a level.
     *
     * @param level The level, 0 the finest.
     * @return The quads.
     */
    public static int patchQuads(int level) {
        return PATCH_QUADS >> level;
    }

    /**
     * How many vertices a patch at a level is drawn with, six a quad with none shared, since each
     * quad picks its own diagonal: see surface_patch.glsl.
     *
     * @param level The level.
     * @return The vertex count.
     */
    public static int patchVertexCount(int level) {
        final int quads = patchQuads(level);
        return quads * quads * 6;
    }

    /**
     * The level of detail a column's patch is drawn at.
     *
     * @param dx How far the column is from the camera's along x.
     * @param dz How far along z.
     * @return The level, or -1 past {@link #PATCH_RADIUS}.
     */
    static int patchLevel(int dx, int dz) {
        final int distance = Math.max(Math.abs(dx), Math.abs(dz));
        for (int level = 0; level < PATCH_LEVELS; ++level) {
            if (distance <= PATCH_REACH[level]) {
                return level;
            }
        }
        return -1;
    }

    /**
     * Queue a stamp for the next frame.
     *
     * @param stamp The stamp.
     */
    public void stamp(@NonNull SurfaceStamp stamp) {
        queued.add(stamp);
    }

    /**
     * What a frame does, from {@link #prepare}.
     *
     * @param clears The rectangles newly in the window, to clear first.
     * @param refill Whether to fill prints back in: false while nothing has been pressed.
     * @param seconds How long to fill prints back in over.
     * @param stamps How many stamps to press.
     * @param stampGroups How many workgroups pressing them takes.
     * @param table The column table's address.
     * @param stampAddress The stamps' address.
     * @param rekeys How many columns' prints move to a new top, before filling back in, which
     *     clears prints whose top is gone.
     * @param rekeyAddress Those columns' address, see {@link #REKEY_SIZE}.
     */
    public record Frame(
            @NonNull List<Clear> clears,
            boolean refill,
            float seconds,
            int stamps,
            int stampGroups,
            long table,
            long stampAddress,
            int rekeys,
            long rekeyAddress) {}

    /**
     * Get a frame ready: move the window to the camera, bring the column table up to date, and
     * write the stamps queued.
     *
     * @param state The Vulkan state.
     * @param frame The frame in flight.
     * @param camera The camera's position.
     * @param registry The surfaces.
     * @return What the frame does.
     */
    public Frame prepare(
            @NonNull VulkanState state,
            int frame,
            @NonNull Vector3dc camera,
            @NonNull SurfaceRegistry registry) {
        final List<Clear> clears = follow(camera);
        updateTable(camera, registry);
        final long now = System.nanoTime();
        changes.clear();
        registry.drainChanges(changes);
        for (int i = 0; i < changes.size(); ++i) {
            startBlend(changes.get(i), registry, now);
        }
        if (tableVersions[frame] != tableVersion) {
            MemoryUtil.memCopy(
                    MemoryUtil.memAddress(table),
                    tables[frame].allocationInfo.pMappedData(),
                    table.capacity());
            tableVersions[frame] = tableVersion;
        }
        writeBlends(frame, now);
        // Prints move only if there are any; either way the list starts again
        final int moved = pressed ? rekeyCount : 0;
        if (moved > 0) {
            final long rekeyAddress = rekeyBuffers[frame].allocationInfo.pMappedData();
            for (int i = 0; i < moved * 4; ++i) {
                MemoryUtil.memPutInt(rekeyAddress + (long) i * Integer.BYTES, rekeys[i]);
            }
        }
        rekeyCount = 0;
        final double seconds = lastNanos == 0 ? 0 : Math.min(MAX_STEP, (now - lastNanos) / 1e9);
        lastNanos = now;
        final long address = stampBuffers[frame].allocationInfo.pMappedData();
        int stamps = 0;
        int groups = 0;
        SurfaceStamp stamp;
        while (stamps < MAX_STAMPS && (stamp = queued.poll()) != null) {
            final int added = writeStamp(address + (long) stamps * STAMP_SIZE, stamp, groups);
            if (added > 0) {
                groups += added;
                ++stamps;
            }
        }
        final boolean wasPressed = pressed;
        pressed |= stamps > 0;
        writePatches(frame, camera);
        return new Frame(
                wasPressed ? clears : List.of(),
                wasPressed,
                (float) seconds,
                stamps,
                groups,
                tables[frame].deviceAddress,
                stampBuffers[frame].deviceAddress,
                moved,
                rekeyBuffers[frame].deviceAddress);
    }

    /**
     * Start a top easing from where it is drawn to its new height, and move the prints pressed into
     * its old top to the new one.
     *
     * @param change The column that changed.
     * @param registry The surfaces, for the material's blend time.
     * @param now The time, from {@link System#nanoTime()}.
     */
    private void startBlend(
            SurfaceRegistry.@NonNull Change change, @NonNull SurfaceRegistry registry, long now) {
        final BlendKey key = new BlendKey(change.x(), change.z(), change.bottom());
        Blend blend = blendsByKey.get(key);
        // From where it is drawn now, which may be partway through an earlier change
        final float drawn = change.oldTop() + (blend == null ? 0 : blend.offset(now));
        final float duration = registry.blendTime(change.material());
        final float from = drawn - change.newTop();
        // Without a blend under way, one starts only if there is somewhere to ease from
        if (blend != null || (duration > 0 && from != 0)) {
            if (blend == null) {
                blend = new Blend(key);
                blends.add(blend);
                blendsByKey.put(key, blend);
            }
            blend.from = duration <= 0 ? 0 : from;
            blend.start = now;
            blend.duration = duration;
            blend.finishedFrames = 0;
        }
        // A surface that was there had prints keyed to its old top
        final int oldKey = DeformMath.heightKey(change.oldTop());
        final int newKey = DeformMath.heightKey(change.newTop());
        if (change.oldTop() != change.bottom() && oldKey != newKey && rekeyCount < MAX_REKEYS) {
            final int at = rekeyCount * 4;
            rekeys[at] = change.x();
            rekeys[at + 1] = change.z();
            rekeys[at + 2] = oldKey;
            rekeys[at + 3] = newKey;
            ++rekeyCount;
        }
    }

    /**
     * Write each easing top's offset into the table and this frame's copy of it, and forget those
     * finished once every frame in flight's copy is back at zero.
     *
     * @param frame The frame in flight.
     * @param now The time, from {@link System#nanoTime()}.
     */
    private void writeBlends(int frame, long now) {
        final long mapped = tables[frame].allocationInfo.pMappedData();
        for (int i = blends.size() - 1; i >= 0; --i) {
            final Blend blend = blends.get(i);
            final float offset = blend.offset(now);
            if (offset == 0 && ++blend.finishedFrames > GraphicsManager.MAX_FRAMES_IN_FLIGHT) {
                final int last = blends.size() - 1;
                blends.set(i, blends.get(last));
                blends.remove(last);
                blendsByKey.remove(blend.key);
                continue;
            }
            final BlendKey key = blend.key;
            for (int slot = 0; slot < DeformMath.SLOTS; ++slot) {
                final int at = entry(key.x(), key.z(), slot);
                if (table.getInt(at) != key.x()
                        || table.getInt(at + Integer.BYTES) != key.z()
                        || (table.getInt(at + 5 * Integer.BYTES) & SurfaceRegistry.PRESENT) == 0) {
                    break;
                }
                if (table.getFloat(at + 3 * Integer.BYTES) == key.bottom()) {
                    table.putFloat(at + EASE_OFFSET, offset);
                    MemoryUtil.memPutFloat(mapped + at + EASE_OFFSET, offset);
                    break;
                }
            }
        }
    }

    /**
     * Write a frame's patch header, and its instances if the camera's column or the table changed:
     * one per pressable surface within {@link #PATCH_RADIUS} columns of the camera's, finest level
     * first. Until something is pressed there are none, and the flat tops stay.
     *
     * @param frame The frame in flight.
     * @param camera The camera's position.
     */
    private void writePatches(int frame, @NonNull Vector3dc camera) {
        final SharedBuffer buffer = patchBuffers[frame];
        final int bytes = (int) (PATCH_HEADER_SIZE + (long) MAX_PATCHES * PATCH_INSTANCE_SIZE);
        final ByteBuffer out = buffer.mapped(bytes);
        final int cameraX = (int) Math.floor(camera.x());
        final int cameraZ = (int) Math.floor(camera.z());
        out.putLong(0, field.deviceAddress);
        out.putLong(Long.BYTES, tables[frame].deviceAddress);
        out.putInt(2 * Long.BYTES, cameraX);
        out.putInt(2 * Long.BYTES + Integer.BYTES, cameraZ);
        out.putFloat(2 * Long.BYTES + 2 * Integer.BYTES, (float) (camera.x() - cameraX));
        out.putFloat(2 * Long.BYTES + 3 * Integer.BYTES, (float) (camera.z() - cameraZ));
        out.putFloat(2 * Long.BYTES + 4 * Integer.BYTES, (float) camera.y());
        out.putInt(RADIUS_OFFSET, pressed ? PATCH_RADIUS : -1);
        // Baked tops look their offsets up only while some are easing
        out.putInt(EASING_OFFSET, blends.isEmpty() ? 0 : 1);
        final int[] counts = patchCounts[frame];
        if (!pressed) {
            Arrays.fill(counts, 0);
            return;
        }
        final long[] key = patchKeys[frame];
        if (key[0] == cameraX && key[1] == cameraZ && key[2] == tableVersion) {
            return;
        }
        key[0] = cameraX;
        key[1] = cameraZ;
        key[2] = tableVersion;
        int at = PATCH_HEADER_SIZE;
        for (int level = 0; level < PATCH_LEVELS; ++level) {
            int count = 0;
            for (int dz = -PATCH_RADIUS; dz <= PATCH_RADIUS; ++dz) {
                for (int dx = -PATCH_RADIUS; dx <= PATCH_RADIUS; ++dx) {
                    if (patchLevel(dx, dz) != level) {
                        continue;
                    }
                    final int x = cameraX + dx;
                    final int z = cameraZ + dz;
                    for (int slot = 0; slot < DeformMath.SLOTS; ++slot) {
                        final int entry = entry(x, z, slot);
                        final int flags = table.getInt(entry + 5 * Integer.BYTES);
                        if (table.getInt(entry) != x
                                || table.getInt(entry + Integer.BYTES) != z
                                || (flags & SurfaceRegistry.PRESENT) == 0) {
                            break;
                        }
                        if ((flags & SurfaceRegistry.PRESSABLE) == 0) {
                            continue;
                        }
                        out.putInt(at, x);
                        out.putInt(at + Integer.BYTES, z);
                        out.putInt(at + 2 * Integer.BYTES, slot);
                        out.putInt(at + 3 * Integer.BYTES, level);
                        at += PATCH_INSTANCE_SIZE;
                        ++count;
                    }
                }
            }
            counts[level] = count;
        }
    }

    /**
     * The patch header and instances a frame in flight draws from, see {@code surface_patch.glsl}.
     *
     * @param frame The frame in flight.
     * @return The buffer's device address.
     */
    public long patchAddress(int frame) {
        return patchBuffers[frame].deviceAddress;
    }

    /**
     * How many patches a frame draws at a level; they follow the levels before.
     *
     * @param frame The frame in flight.
     * @param level The level.
     * @return The count, 0 while nothing has been pressed.
     */
    public int patchCount(int frame, int level) {
        return patchCounts[frame][level];
    }

    /**
     * Move the window to the camera.
     *
     * @param camera The camera's position.
     * @return The rectangles newly in the window.
     */
    private List<Clear> follow(@NonNull Vector3dc camera) {
        final int size = DeformMath.SIZE;
        final long x = (long) Math.floor(camera.x() * DeformMath.TEXELS_PER_METER) - size / 2;
        final long z = (long) Math.floor(camera.z() * DeformMath.TEXELS_PER_METER) - size / 2;
        final List<Clear> clears = new ArrayList<>(2);
        final long dx = x - originX;
        final long dz = z - originZ;
        if (!placed || Math.abs(dx) >= size || Math.abs(dz) >= size) {
            clears.add(new Clear(x, z, size, size));
            if (!pressed) {
                // Already all untouched
                clears.clear();
            }
        } else {
            if (dx > 0) {
                clears.add(new Clear(originX + size, z, (int) dx, size));
            } else if (dx < 0) {
                clears.add(new Clear(x, z, (int) -dx, size));
            }
            if (dz > 0) {
                clears.add(new Clear(x, originZ + size, size, (int) dz));
            } else if (dz < 0) {
                clears.add(new Clear(x, z, size, (int) -dz));
            }
        }
        placed = true;
        originX = x;
        originZ = z;
        return clears;
    }

    /**
     * Bring the column table up to date: every column when the layers changed or the camera jumped,
     * else the columns newly covered.
     *
     * @param camera The camera's position.
     * @param registry The surfaces.
     */
    private void updateTable(@NonNull Vector3dc camera, @NonNull SurfaceRegistry registry) {
        final int size = DeformMath.TABLE_SIZE;
        final int x0 = (int) Math.floor(camera.x()) - size / 2;
        final int z0 = (int) Math.floor(camera.z()) - size / 2;
        final long version = registry.version();
        final int dx = x0 - tableX0;
        final int dz = z0 - tableZ0;
        if (version != builtFrom || Math.abs(dx) >= size || Math.abs(dz) >= size) {
            fillColumns(registry, x0, z0, size, size);
        } else if (dx != 0 || dz != 0) {
            if (dx > 0) {
                fillColumns(registry, tableX0 + size, z0, dx, size);
            } else if (dx < 0) {
                fillColumns(registry, x0, z0, -dx, size);
            }
            if (dz > 0) {
                fillColumns(registry, x0, tableZ0 + size, size, dz);
            } else if (dz < 0) {
                fillColumns(registry, x0, z0, size, -dz);
            }
        } else {
            return;
        }
        builtFrom = version;
        tableX0 = x0;
        tableZ0 = z0;
        ++tableVersion;
    }

    /**
     * Write a rectangle of columns into the table, emptying them first.
     *
     * @param registry The surfaces.
     * @param x0 The first column along x.
     * @param z0 The first column along z.
     * @param width How many along x.
     * @param depth How many along z.
     */
    private void fillColumns(
            @NonNull SurfaceRegistry registry, int x0, int z0, int width, int depth) {
        for (int z = z0; z < z0 + depth; ++z) {
            for (int x = x0; x < x0 + width; ++x) {
                for (int slot = 0; slot < DeformMath.SLOTS; ++slot) {
                    final int at = entry(x, z, slot);
                    table.putInt(at, x);
                    table.putInt(at + Integer.BYTES, z);
                    table.putInt(at + 5 * Integer.BYTES, 0);
                }
            }
        }
        registry.fill(
                x0,
                z0,
                width,
                depth,
                (x, z, slot, top, bottom, refill, flags, material) -> {
                    final int at = entry(x, z, slot);
                    table.putFloat(at + 2 * Integer.BYTES, top);
                    table.putFloat(at + 3 * Integer.BYTES, bottom);
                    table.putFloat(at + 4 * Integer.BYTES, refill);
                    table.putInt(at + 5 * Integer.BYTES, flags);
                    table.putInt(at + MATERIAL_OFFSET, material);
                    // Easing tops are written again each frame, see writeBlends
                    table.putFloat(at + EASE_OFFSET, 0);
                });
    }

    /**
     * Where a column's slot is in the table, in bytes.
     *
     * @param x The world column along x.
     * @param z The world column along z.
     * @param slot The slot.
     * @return The byte offset.
     */
    private static int entry(int x, int z, int slot) {
        final int size = DeformMath.TABLE_SIZE;
        final int column = Math.floorMod(z, size) * size + Math.floorMod(x, size);
        return (column * DeformMath.SLOTS + slot) * ENTRY_SIZE;
    }

    /**
     * Write one stamp for the stamp pass, if any of it is in the window.
     *
     * @param at Where it goes.
     * @param stamp The stamp.
     * @param firstGroup The first workgroup it takes.
     * @return How many workgroups it takes, 0 if it is outside the window.
     */
    private int writeStamp(long at, @NonNull SurfaceStamp stamp, int firstGroup) {
        final double texels = DeformMath.TEXELS_PER_METER;
        final double reach =
                switch (stamp.shape()) {
                            case ELLIPSE -> Math.max(stamp.sizeA(), stamp.sizeB());
                            case BOX -> Math.hypot(stamp.sizeA(), stamp.sizeB());
                            case CAPSULE -> stamp.sizeA();
                        }
                        + Math.max(0, stamp.rimWidth());
        final double minX = Math.min(stamp.x(), stamp.toX()) - reach;
        final double maxX = Math.max(stamp.x(), stamp.toX()) + reach;
        final double minZ = Math.min(stamp.z(), stamp.toZ()) - reach;
        final double maxZ = Math.max(stamp.z(), stamp.toZ()) + reach;
        final long x0 = Math.max(originX, (long) Math.floor(minX * texels));
        final long z0 = Math.max(originZ, (long) Math.floor(minZ * texels));
        final long x1 = Math.min(originX + DeformMath.SIZE, (long) Math.ceil(maxX * texels));
        final long z1 = Math.min(originZ + DeformMath.SIZE, (long) Math.ceil(maxZ * texels));
        if (x1 <= x0 || z1 <= z0) {
            return 0;
        }
        final int width = (int) Math.min(MAX_STAMP_TEXELS, x1 - x0);
        final int depth = (int) Math.min(MAX_STAMP_TEXELS, z1 - z0);
        final int across = (width + STAMP_GROUP - 1) / STAMP_GROUP;
        final int down = (depth + STAMP_GROUP - 1) / STAMP_GROUP;
        final float angle = stamp.angle();
        MemoryUtil.memPutFloat(at, (float) ((stamp.x() * texels - originX) / texels));
        MemoryUtil.memPutFloat(at + 4, (float) ((stamp.z() * texels - originZ) / texels));
        MemoryUtil.memPutFloat(at + 8, (float) stamp.y());
        MemoryUtil.memPutFloat(at + 12, stamp.rimHeight());
        MemoryUtil.memPutFloat(at + 16, (float) ((stamp.toX() * texels - originX) / texels));
        MemoryUtil.memPutFloat(at + 20, (float) ((stamp.toZ() * texels - originZ) / texels));
        MemoryUtil.memPutFloat(at + 24, stamp.sizeA());
        MemoryUtil.memPutFloat(at + 28, stamp.sizeB());
        MemoryUtil.memPutFloat(at + 32, (float) Math.cos(angle));
        MemoryUtil.memPutFloat(at + 36, (float) Math.sin(angle));
        MemoryUtil.memPutFloat(at + 40, stamp.depth());
        MemoryUtil.memPutFloat(at + 44, Math.max(0, stamp.rimWidth()));
        MemoryUtil.memPutInt(at + 48, (int) (x0 - originX));
        MemoryUtil.memPutInt(at + 52, (int) (z0 - originZ));
        MemoryUtil.memPutInt(at + 56, width | (stamp.shape().ordinal() << 16));
        MemoryUtil.memPutInt(at + 60, firstGroup);
        return across * down;
    }

    /**
     * Save the field's window as a picture, for debugging: red how deep each texel is pressed, up
     * to a quarter meter, green how high its rim, up to 5 cm, blue where anything was pressed,
     * brighter by the top of the surface pressed, the camera in the middle, +x to the right and +z
     * down. Waits for the device. Render thread.
     *
     * @param state The Vulkan state.
     * @param path Where to write the PNG.
     */
    public void dump(@NonNull VulkanState state, @NonNull Path path) {
        final int size = DeformMath.SIZE;
        final long bytes = (long) size * size * Integer.BYTES;
        checkError(vkDeviceWaitIdle(state.device.logical));
        final SharedBuffer readback =
                SharedBuffer.allocate(bytes, state, VK_BUFFER_USAGE_TRANSFER_DST_BIT);
        try {
            state.immediateCommands.submit(
                    state,
                    commandBuffer -> {
                        try (MemoryStack stack = MemoryStack.stackPush()) {
                            vkCmdCopyBuffer(
                                    commandBuffer,
                                    field.buffer,
                                    readback.buffer,
                                    VkBufferCopy.calloc(1, stack).size(bytes));
                        }
                    });
            final long address = readback.allocationInfo.pMappedData();
            final BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
            for (int z = 0; z < size; ++z) {
                for (int x = 0; x < size; ++x) {
                    final int texel =
                            MemoryUtil.memGetInt(
                                    address
                                            + (long) DeformMath.index(originX + x, originZ + z)
                                                    * Integer.BYTES);
                    final double depth = DeformMath.depth(texel);
                    final int red = (int) Math.clamp(depth / 0.25 * 255, 0, 255);
                    final int green = (int) Math.clamp(-depth / 0.05 * 255, 0, 255);
                    // The stamped surface's top, in a band of 8 steps, to tell stacked ones apart
                    final int blue = texel == 0 ? 0 : 64 + (texel & 0x7) * 24;
                    image.setRGB(x, z, (red << 16) | (green << 8) | blue);
                }
            }
            ImageIO.write(image, "png", path.toFile());
            log.info("Saved the deformation field to {}", path);
        } catch (IOException e) {
            log.warn("Couldn't save the deformation field to {}", path, e);
        } finally {
            SharedBuffer.free(readback, state);
        }
    }

    /**
     * Free everything.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        SharedBuffer.free(field, state);
        for (SharedBuffer buffer : patchBuffers) {
            SharedBuffer.free(buffer, state);
        }
        for (int i = 0; i < tables.length; ++i) {
            SharedBuffer.free(tables[i], state);
            SharedBuffer.free(stampBuffers[i], state);
            SharedBuffer.free(rekeyBuffers[i], state);
        }
    }
}
