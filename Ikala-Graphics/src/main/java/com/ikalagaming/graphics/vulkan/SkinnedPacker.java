package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.SkinnedDecal;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.graph.CascadeShadowSplit;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.vulkan.stages.InstanceDrawUpdate;

import lombok.NonNull;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Packs a frame's skinned instances into what {@code skinning.glsl} reads, and the draw commands
 * that draw them. Everything is rewritten each frame, since posed instances change every frame.
 *
 * <p>The data buffer holds the instances, then their palettes, then their palettes as last packed:
 *
 * <ul>
 *   <li>Each instance is {@value #INSTANCE_SIZE} bytes: its model matrix relative to the camera,
 *       the index of its first palette matrix, counted in matrices from the start of the buffer,
 *       its hidden regions' mask as two halves, the index of its first last-packed palette matrix,
 *       and its {@value Skins#TINT_SLOTS} tint colors, packed sRGB with red in the low byte; then
 *       its decal's box matrix and its art's bindless index (0 for none), tint slots (a byte each,
 *       255 for none) and fallback colors (see {@link SkinnedDecal}); then its model matrix as last
 *       packed, relative to this frame's camera.
 *   <li>Palettes start at the next multiple of {@value #MATRIX_SIZE} bytes after the instances, so
 *       the whole buffer can be read as matrices too. The last-packed palettes follow in the same
 *       order.
 * </ul>
 *
 * <p>What was last packed is where the instance was and how it was posed last frame, for motion
 * vectors. An instance that wasn't packed last frame, or whose bone count changed, takes this
 * frame's instead, so it doesn't move.
 *
 * <p>The draws buffer holds a {@value #DRAW_SIZE} byte record per drawn part: its instance, its
 * material, its packed tint slots, with {@value #DECAL_BIT} set on the instance for parts that take
 * decals, and its tint mask's bindless index, 0 for none, then its four fallback tint colors (see
 * {@link SkinnedPart#fallbacks}), then where its fur scales start in the data buffer, counted in
 * 32-bit words, 0 for none, how many joints have one, and two unused words. Fur scales follow the palettes, one byte a joint
 * (0 to 255 for 0 to 1), four to a word, for parts with fur and scales (see {@link
 * SkinnedPart#furScales}). Each draw command's first instance is its record's index. Scene
 * commands come first, for the parts of instances the camera can see that aren't shadow-only (see
 * {@link SkinnedPart#shadowOnly}); shadow commands start at {@link Counts#shadowFirst()}, for every
 * instance that casts shadows, seen or not. After those, {@link #packShadowMaps} writes each shadow
 * map's own run, the casters inside its volume only, {@link Counts#shadowFirst()} commands apart.
 *
 * @author Ches Burks
 */
public final class SkinnedPacker {
    /** The size of a 4x4 float matrix, in bytes. */
    public static final int MATRIX_SIZE = 16 * Float.BYTES;

    /** The size of one instance in the data buffer, in bytes. */
    public static final int INSTANCE_SIZE =
            MATRIX_SIZE
                    + 4 * Integer.BYTES
                    + Skins.TINT_SLOTS * Integer.BYTES
                    + MATRIX_SIZE
                    + 4 * Integer.BYTES
                    + MATRIX_SIZE;

    /** Where an instance's decal starts in the data buffer, from the instance's start. */
    public static final int DECAL_OFFSET =
            MATRIX_SIZE + 4 * Integer.BYTES + Skins.TINT_SLOTS * Integer.BYTES;

    /**
     * Where an instance's index of its first last-packed palette matrix is, from the instance's
     * start.
     */
    public static final int PREVIOUS_PALETTE_OFFSET = MATRIX_SIZE + 3 * Integer.BYTES;

    /** Where an instance's last-packed model matrix starts, from the instance's start. */
    public static final int PREVIOUS_MODEL_OFFSET = DECAL_OFFSET + MATRIX_SIZE + 4 * Integer.BYTES;

    /** The bit of a draw record's instance word marking parts that take decals. */
    public static final int DECAL_BIT = 1 << 31;

    /** A tint slot byte for none, see {@link SkinnedDecal}. */
    private static final int NO_SLOT = 0xFF;

    /** The size of one draw record, in bytes. */
    public static final int DRAW_SIZE = 12 * Integer.BYTES;

    /** Where a draw record's fur scales word is, from the record's start. */
    public static final int FUR_SCALES_OFFSET = 8 * Integer.BYTES;

    /** Finds where a mesh is in the skinned geometry buffers. */
    @FunctionalInterface
    public interface Locator {
        /**
         * Find a mesh.
         *
         * @param part The part whose mesh to find.
         * @return Where it is, or null if it isn't uploaded or was released.
         */
        MeshRegistry.Location locate(@NonNull SkinnedPart part);
    }

    /** Hands out the buffers to pack into, once the sizes are known. */
    public interface Buffers {
        /**
         * The data buffer: instances, then palettes.
         *
         * @param bytes How many bytes are needed.
         * @return A buffer with at least that many bytes from position 0.
         */
        ByteBuffer data(long bytes);

        /**
         * The draw records.
         *
         * @param bytes How many bytes are needed.
         * @return A buffer with at least that many bytes from position 0.
         */
        ByteBuffer draws(long bytes);

        /**
         * The draw commands.
         *
         * @param bytes How many bytes are needed.
         * @return A buffer with at least that many bytes from position 0.
         */
        ByteBuffer commands(long bytes);
    }

    /**
     * What was packed.
     *
     * @param instances How many instances were packed.
     * @param sceneCommands How many scene draw commands there are, from the first.
     * @param shadowFirst The index of the first shadow draw command.
     * @param shadowCommands How many shadow draw commands there are.
     * @param furFirst The index of the first fur layer draw command.
     * @param furCommands How many fur layer draw commands there are: one for each scene draw whose
     *     material has fur, drawn again for its fur layer.
     */
    public record Counts(
            int instances,
            int sceneCommands,
            int shadowFirst,
            int shadowCommands,
            int furFirst,
            int furCommands) {
        /** Nothing packed. */
        public static final Counts NONE = new Counts(0, 0, 0, 0, 0, 0);
    }

    /** Scratch for each instance's model matrix. */
    private final Matrix4f model = new Matrix4f();

    /** Scratch for the instance's position relative to the camera. */
    private final Vector3d relative = new Vector3d();

    /** Scratch for the instance's render space bounds. */
    private final Vector3f boundsMin = new Vector3f();

    /** Scratch for the instance's render space bounds. */
    private final Vector3f boundsMax = new Vector3f();

    /** Scratch for the bounds' center. */
    private final Vector3f center = new Vector3f();

    /** Scratch for the bounds' half size. */
    private final Vector3f extents = new Vector3f();

    /** How many times {@link #pack} ran, so instances know whether they were packed last time. */
    private long round;

    /** Whether each packed instance is seen by the camera, kept to avoid allocating. */
    private boolean[] seen = new boolean[0];

    /** How many shadow maps {@link #packShadowMaps} can cull shadow casters into. */
    public static final int SHADOW_MAPS = CascadeShadowSplit.SHADOW_MAP_CASCADE_COUNT;

    /** Floats per caster in {@link #casterBounds}: its bounds' center, then half size. */
    private static final int BOUNDS_FLOATS = 6;

    /**
     * The render space bounds of each shadow caster packed last, in the order their commands come,
     * for {@link #packShadowMaps}.
     */
    private float[] casterBounds = new float[0];

    /** The first shadow command of each caster packed last. */
    private int[] casterFirst = new int[0];

    /** How many shadow commands each caster packed last has. */
    private int[] casterCommands = new int[0];

    /** How many shadow casters were packed last. */
    private int casters;

    /** How many draw records were packed last, which sizes each run of commands. */
    private int packedDraws;

    /** Ints in a draw command. */
    private static final int COMMAND_INTS = InstanceDrawUpdate.DRAW_COMMAND_SIZE / Integer.BYTES;

    /**
     * The shadow commands packed last, kept here as well: copying them from the mapped buffer would
     * read memory the CPU only writes quickly, which took milliseconds a frame.
     */
    private int[] shadowWords = new int[0];

    /**
     * Pack every drawable instance in a registry.
     *
     * @param registry The instances.
     * @param locator Finds the meshes.
     * @param materials Turns a material into its index in the materials buffer.
     * @param textures Turns a texture into its bindless index.
     * @param camera The camera's world position, the origin of render space.
     * @param scenePlanes The frustum planes to cull the scene against, in render space, see {@link
     *     FrustumPlanes}.
     * @param buffers Where to pack.
     * @return What was packed.
     */
    public Counts pack(
            @NonNull SkinnedRegistry registry,
            @NonNull Locator locator,
            @NonNull ToIntFunction<Material> materials,
            @NonNull ToIntFunction<TextureHandle> textures,
            @NonNull Vector3dc camera,
            float @NonNull [] scenePlanes,
            @NonNull Buffers buffers) {
        final Counts[] result = {Counts.NONE};
        registry.read(
                entries ->
                        result[0] =
                                pack(
                                        entries,
                                        locator,
                                        materials,
                                        textures,
                                        camera,
                                        scenePlanes,
                                        buffers));
        return result[0];
    }

    /**
     * Pack instances, which mustn't change while this runs.
     *
     * @param entries The instances.
     * @param locator Finds the meshes.
     * @param materials Turns a material into its index in the materials buffer.
     * @param textures Turns a texture into its bindless index.
     * @param camera The camera's world position.
     * @param scenePlanes The frustum planes to cull the scene against.
     * @param buffers Where to pack.
     * @return What was packed.
     */
    Counts pack(
            @NonNull List<SkinnedRegistry.Entry> entries,
            @NonNull Locator locator,
            @NonNull ToIntFunction<Material> materials,
            @NonNull ToIntFunction<TextureHandle> textures,
            @NonNull Vector3dc camera,
            float @NonNull [] scenePlanes,
            @NonNull Buffers buffers) {
        if (seen.length < entries.size()) {
            seen = new boolean[entries.size() * 2];
        }
        if (casterFirst.length < entries.size()) {
            casterBounds = new float[entries.size() * 2 * BOUNDS_FLOATS];
            casterFirst = new int[entries.size() * 2];
            casterCommands = new int[entries.size() * 2];
        }
        casters = 0;
        packedDraws = 0;
        ++round;
        // First work out what is drawn, to size the buffers
        int instances = 0;
        int matrices = 0;
        int draws = 0;
        int furWords = 0;
        for (int i = 0; i < entries.size(); ++i) {
            SkinnedRegistry.Entry entry = entries.get(i);
            seen[i] = inView(entry, camera, scenePlanes);
            // For its owner to pick how often to pose it; the registry's lock is held
            entry.seen = seen[i];
            entry.viewDistance = center.length();
            entry.viewRadius = extents.length();
            if (!seen[i] && !entry.castsShadows) {
                continue;
            }
            if (entry.castsShadows) {
                // Bounds in the order the casters are packed below, for culling them per map
                final int at = casters * BOUNDS_FLOATS;
                casterBounds[at] = center.x;
                casterBounds[at + 1] = center.y;
                casterBounds[at + 2] = center.z;
                casterBounds[at + 3] = extents.x;
                casterBounds[at + 4] = extents.y;
                casterBounds[at + 5] = extents.z;
                ++casters;
            }
            ++instances;
            matrices += entry.boneCount;
            draws += entry.parts.size();
            for (SkinnedPart part : entry.parts) {
                if (pressesFur(part)) {
                    furWords += (part.furScaleCount() + 3) / 4;
                }
            }
        }
        if (instances == 0) {
            return Counts.NONE;
        }

        final long paletteStart = SharedBuffer.align((long) instances * INSTANCE_SIZE, MATRIX_SIZE);
        final long furStart = paletteStart + 2L * matrices * MATRIX_SIZE;
        final ByteBuffer data =
                buffers.data(furStart + (long) furWords * Integer.BYTES)
                        .order(ByteOrder.LITTLE_ENDIAN);
        int furWord = (int) (furStart / Integer.BYTES);
        final ByteBuffer drawRecords =
                buffers.draws((long) draws * DRAW_SIZE).order(ByteOrder.LITTLE_ENDIAN);
        // The scene's commands, every caster's shadow commands, room for each shadow map's, then
        // the fur layers'
        final ByteBuffer commands =
                buffers.commands((3L + SHADOW_MAPS) * draws * InstanceDrawUpdate.DRAW_COMMAND_SIZE)
                        .order(ByteOrder.LITTLE_ENDIAN);
        final int furFirst = (2 + SHADOW_MAPS) * draws;
        packedDraws = draws;
        if (shadowWords.length < draws * COMMAND_INTS) {
            shadowWords = new int[draws * 2 * COMMAND_INTS];
        }

        int instance = 0;
        int caster = 0;
        int paletteMatrix = (int) (paletteStart / MATRIX_SIZE);
        int draw = 0;
        int sceneCommands = 0;
        int shadowCommands = 0;
        int furCommands = 0;
        for (int i = 0; i < entries.size(); ++i) {
            SkinnedRegistry.Entry entry = entries.get(i);
            final boolean shadows = entry.castsShadows;
            if (!seen[i] && !shadows) {
                continue;
            }
            modelMatrix(entry, camera).get(instance * INSTANCE_SIZE, data);
            final int base = instance * INSTANCE_SIZE + MATRIX_SIZE;
            data.putInt(base, paletteMatrix);
            data.putInt(base + Integer.BYTES, (int) entry.hiddenRegions);
            data.putInt(base + 2 * Integer.BYTES, (int) (entry.hiddenRegions >>> 32));
            data.putInt(base + 3 * Integer.BYTES, paletteMatrix + matrices);
            for (int t = 0; t < Skins.TINT_SLOTS; ++t) {
                data.putInt(base + (4 + t) * Integer.BYTES, entry.tints[t]);
            }
            writeDecal(data, instance * INSTANCE_SIZE + DECAL_OFFSET, entry.decal, textures);
            if (shadows) {
                casterFirst[caster] = draws + shadowCommands;
            }
            final int paletteFloats = entry.boneCount * SkinnedRegistry.MATRIX_FLOATS;
            final int paletteByte = paletteMatrix * MATRIX_SIZE;
            for (int f = 0; f < paletteFloats; ++f) {
                data.putFloat(paletteByte + f * Float.BYTES, entry.palette[f]);
            }
            writePrevious(entry, camera, data, instance, paletteByte + matrices * MATRIX_SIZE);

            for (SkinnedPart part : entry.parts) {
                MeshRegistry.Location location = locator.locate(part);
                if (location == null) {
                    continue;
                }
                drawRecords.putInt(
                        draw * DRAW_SIZE, part.decals() ? instance | DECAL_BIT : instance);
                drawRecords.putInt(
                        draw * DRAW_SIZE + Integer.BYTES, materials.applyAsInt(part.material()));
                drawRecords.putInt(draw * DRAW_SIZE + 2 * Integer.BYTES, part.tintSlots());
                drawRecords.putInt(
                        draw * DRAW_SIZE + 3 * Integer.BYTES,
                        part.tintMask() == null ? 0 : textures.applyAsInt(part.tintMask()));
                for (int c = 0; c < SkinnedPart.CHANNELS; ++c) {
                    drawRecords.putInt(
                            draw * DRAW_SIZE + (4 + c) * Integer.BYTES, part.fallbacks()[c]);
                }
                int scalesAt = 0;
                if (pressesFur(part)) {
                    scalesAt = furWord;
                    furWord = writeFurScales(data, furWord, part);
                }
                drawRecords.putInt(draw * DRAW_SIZE + FUR_SCALES_OFFSET, scalesAt);
                drawRecords.putInt(
                        draw * DRAW_SIZE + FUR_SCALES_OFFSET + Integer.BYTES,
                        scalesAt == 0 ? 0 : part.furScaleCount());
                for (int w = 2; w < 4; ++w) {
                    drawRecords.putInt(
                            draw * DRAW_SIZE + FUR_SCALES_OFFSET + w * Integer.BYTES, 0);
                }
                final int indexCount = part.mesh().mesh().indexCount();
                if (seen[i] && !part.shadowOnly()) {
                    writeCommand(commands, sceneCommands++, indexCount, location, draw);
                    if (part.material() != null && part.material().hasFur()) {
                        writeCommand(
                                commands, furFirst + furCommands++, indexCount, location, draw);
                    }
                }
                if (shadows) {
                    final int word = shadowCommands * COMMAND_INTS;
                    shadowWords[word] = indexCount;
                    shadowWords[word + 1] = 1;
                    shadowWords[word + 2] = location.firstIndex();
                    shadowWords[word + 3] = location.vertexOffset();
                    shadowWords[word + 4] = draw;
                    writeCommand(commands, draws + shadowCommands++, indexCount, location, draw);
                }
                ++draw;
            }
            if (shadows) {
                casterCommands[caster] = draws + shadowCommands - casterFirst[caster];
                ++caster;
            }
            ++instance;
            paletteMatrix += entry.boneCount;
        }
        return new Counts(instance, sceneCommands, draws, shadowCommands, furFirst, furCommands);
    }

    /**
     * Whether a part has fur with scales to pack.
     *
     * @param part The part.
     * @return Whether its material has fur and it scales it per joint.
     */
    private static boolean pressesFur(SkinnedPart part) {
        return part.furScaleCount() > 0 && part.material() != null && part.material().hasFur();
    }

    /**
     * Write a part's fur scales, a byte a joint, four to a word.
     *
     * @param data The data buffer.
     * @param word The word to start at.
     * @param part The part.
     * @return The word after the last one written.
     */
    private static int writeFurScales(ByteBuffer data, int word, SkinnedPart part) {
        final int count = part.furScaleCount();
        for (int j = 0; j < count; j += 4) {
            int packed = 0;
            for (int b = 0; b < 4; ++b) {
                final float scale = j + b < count ? part.furScale(j + b) : 1;
                packed |= Math.round(scale * 255) << (8 * b);
            }
            data.putInt(word * Integer.BYTES, packed);
            ++word;
        }
        return word;
    }

    /**
     * Write each shadow map's own shadow commands, after the ones {@link #pack} wrote last, for
     * only the casters whose bounds are inside the map's volume, as rigid instances are culled per
     * cascade. Call after packing, once the maps' volumes are known, with the same buffer.
     *
     * @param planes Each map's frustum planes, in render space (see {@link FrustumPlanes}), up to
     *     {@link #SHADOW_MAPS}.
     * @param commands The command buffer {@link #pack} wrote, from its start.
     * @param out Each map's first command and count, in turn, written.
     */
    public void packShadowMaps(
            float @NonNull [] @NonNull [] planes,
            @NonNull ByteBuffer commands,
            int @NonNull [] out) {
        if (planes.length > SHADOW_MAPS) {
            throw new IllegalArgumentException(
                    "At most " + SHADOW_MAPS + " shadow maps, not " + planes.length);
        }
        commands.order(ByteOrder.LITTLE_ENDIAN);
        final int size = InstanceDrawUpdate.DRAW_COMMAND_SIZE;
        for (int map = 0; map < planes.length; ++map) {
            final int first = (2 + map) * packedDraws;
            int count = 0;
            for (int c = 0; c < casters; ++c) {
                final int at = c * BOUNDS_FLOATS;
                center.set(casterBounds[at], casterBounds[at + 1], casterBounds[at + 2]);
                extents.set(casterBounds[at + 3], casterBounds[at + 4], casterBounds[at + 5]);
                if (!FrustumPlanes.boxInside(planes[map], center, extents)) {
                    continue;
                }
                // From the copy kept, not the buffer, which is slow to read
                final int from = (casterFirst[c] - packedDraws) * COMMAND_INTS;
                final int to = (first + count) * size;
                for (int w = 0; w < casterCommands[c] * COMMAND_INTS; ++w) {
                    commands.putInt(to + w * Integer.BYTES, shadowWords[from + w]);
                }
                count += casterCommands[c];
            }
            out[2 * map] = first;
            out[2 * map + 1] = count;
        }
    }

    /**
     * Write where an instance was and how it was posed when last packed, for motion vectors, then
     * remember this frame's: the model matrix relative to this frame's camera into the instance,
     * and the palette at its place after this frame's palettes. An instance that wasn't packed last
     * time, or whose bone count changed, takes this frame's, so it doesn't move.
     *
     * @param entry The instance.
     * @param camera The camera's world position.
     * @param data The data buffer.
     * @param instance Which packed instance it is.
     * @param paletteByte Where its last-packed palette goes.
     */
    private void writePrevious(
            SkinnedRegistry.Entry entry,
            Vector3dc camera,
            ByteBuffer data,
            int instance,
            int paletteByte) {
        final int paletteFloats = entry.boneCount * SkinnedRegistry.MATRIX_FLOATS;
        if (entry.packedPalette == null || entry.packedPalette.length != paletteFloats) {
            entry.packedPalette = new float[paletteFloats];
            entry.packedRound = -1;
        }
        if (entry.packedRound != round - 1) {
            System.arraycopy(entry.palette, 0, entry.packedPalette, 0, paletteFloats);
            entry.packedPosition.set(entry.position);
            entry.packedRotation.set(entry.rotation);
            entry.packedScale = entry.scale;
        }
        entry.packedPosition.sub(camera, relative);
        model.translationRotateScale(
                        (float) relative.x,
                        (float) relative.y,
                        (float) relative.z,
                        entry.packedRotation.x,
                        entry.packedRotation.y,
                        entry.packedRotation.z,
                        entry.packedRotation.w,
                        entry.packedScale,
                        entry.packedScale,
                        entry.packedScale)
                .get(instance * INSTANCE_SIZE + PREVIOUS_MODEL_OFFSET, data);
        final float[] packed = entry.packedPalette;
        for (int f = 0; f < paletteFloats; ++f) {
            data.putFloat(paletteByte + f * Float.BYTES, packed[f]);
        }
        System.arraycopy(entry.palette, 0, packed, 0, paletteFloats);
        entry.packedPosition.set(entry.position);
        entry.packedRotation.set(entry.rotation);
        entry.packedScale = entry.scale;
        entry.packedRound = round;
    }

    /**
     * Work out an instance's model matrix relative to the camera, subtracting in double precision.
     *
     * @param entry The instance.
     * @param camera The camera's world position.
     * @return The matrix, in scratch space.
     */
    private Matrix4f modelMatrix(SkinnedRegistry.Entry entry, Vector3dc camera) {
        entry.position.sub(camera, relative);
        return model.translationRotateScale(
                (float) relative.x,
                (float) relative.y,
                (float) relative.z,
                entry.rotation.x,
                entry.rotation.y,
                entry.rotation.z,
                entry.rotation.w,
                entry.scale,
                entry.scale,
                entry.scale);
    }

    /**
     * Whether an instance's posed bounds are in the camera's view.
     *
     * @param entry The instance.
     * @param camera The camera's world position.
     * @param planes The frustum planes, in render space.
     * @return True if it may be seen.
     */
    private boolean inView(SkinnedRegistry.Entry entry, Vector3dc camera, float[] planes) {
        modelMatrix(entry, camera)
                .transformAab(
                        entry.boundsMin.x,
                        entry.boundsMin.y,
                        entry.boundsMin.z,
                        entry.boundsMax.x,
                        entry.boundsMax.y,
                        entry.boundsMax.z,
                        boundsMin,
                        boundsMax);
        boundsMin.add(boundsMax, center).mul(0.5f);
        boundsMax.sub(boundsMin, extents).mul(0.5f);
        return FrustumPlanes.boxInside(planes, center, extents);
    }

    /**
     * Write an instance's decal: its box matrix, then its art's bindless index, its tint slots and
     * its fallback colors.
     *
     * @param data The data buffer.
     * @param at Where the decal starts.
     * @param decal The decal, or null for none.
     * @param textures Finds a texture's bindless index.
     */
    private static void writeDecal(
            ByteBuffer data, int at, SkinnedDecal decal, ToIntFunction<TextureHandle> textures) {
        if (decal == null) {
            new Matrix4f().get(at, data);
            data.putInt(at + MATRIX_SIZE, 0);
            data.putInt(at + MATRIX_SIZE + Integer.BYTES, NO_SLOT | NO_SLOT << 8);
            data.putInt(at + MATRIX_SIZE + 2 * Integer.BYTES, SkinnedPart.WHITE);
            data.putInt(at + MATRIX_SIZE + 3 * Integer.BYTES, SkinnedPart.WHITE);
            return;
        }
        decal.restToBox().get(at, data);
        data.putInt(at + MATRIX_SIZE, textures.applyAsInt(decal.art()));
        data.putInt(
                at + MATRIX_SIZE + Integer.BYTES,
                (decal.slotA() < 0 ? NO_SLOT : decal.slotA())
                        | (decal.slotB() < 0 ? NO_SLOT : decal.slotB()) << 8);
        data.putInt(at + MATRIX_SIZE + 2 * Integer.BYTES, decal.fallbackA());
        data.putInt(at + MATRIX_SIZE + 3 * Integer.BYTES, decal.fallbackB());
    }

    /**
     * Write one VkDrawIndexedIndirectCommand.
     *
     * @param commands The command buffer.
     * @param index Which command.
     * @param indexCount The mesh's index count.
     * @param location Where the mesh is.
     * @param draw The draw record, which goes in as the first instance.
     */
    private static void writeCommand(
            ByteBuffer commands,
            int index,
            int indexCount,
            MeshRegistry.Location location,
            int draw) {
        final int at = index * InstanceDrawUpdate.DRAW_COMMAND_SIZE;
        commands.putInt(at, indexCount);
        commands.putInt(at + Integer.BYTES, 1);
        commands.putInt(at + 2 * Integer.BYTES, location.firstIndex());
        commands.putInt(at + 3 * Integer.BYTES, location.vertexOffset());
        commands.putInt(at + 4 * Integer.BYTES, draw);
    }
}
