package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MaterialCache;
import com.ikalagaming.graphics.graph.Model;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Quaternionfc;
import org.joml.Vector3dc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;
import javax.annotation.Nullable;

/**
 * The GPU's copy of every instance in the scene, kept in device-local memory across frames, in
 * three tables:
 *
 * <ul>
 *   <li>The instance table, one entry per {@link InstanceRegistry} slot.
 *   <li>The model mesh list: for each model with instances, its meshes, as mesh table slots with
 *       their generations and the meshes' own materials.
 *   <li>The override list: for each instance, the material override of each mesh, 0 for none.
 *   <li>The visibility history: for each mesh of each instance, indexed like the override list,
 *       whether it was visible last frame. Only the culling shader writes it; it is grown and
 *       cleared here.
 *   <li>The motion history: for each slot, where its instance was when last transformed, for motion
 *       vectors. Only the transform shader writes it; it is grown and cleared here.
 * </ul>
 *
 * <p>Only the entries that changed are copied in, at the start of a frame, so a scene that isn't
 * changing costs nothing to keep up to date. The same snapshot also gives each model's instance
 * count, which the draw stage uses to set aside room for each mesh's visible instances.
 *
 * <p>World positions are doubles on the CPU. Each entry stores one as two floats, a high part and
 * the low part left over, and the camera is split the same way, so shaders work out camera-relative
 * positions as {@code (high - cameraHigh) + (low - cameraLow)}: exact near the camera wherever it
 * is, without doubles on the GPU. See {@link #high(double)} and {@link #low(double)}.
 *
 * <p>Instance entry layout (std430), {@link #ENTRY_SIZE} bytes:
 *
 * <pre>
 * vec4 positionHigh;  // xyz: high part of the world position, w: uniform scale
 * vec4 positionLow;   // xyz: low part of the world position, w: the slot's generation plus 1,
 *                     //    as int bits, so a new instance in a slot takes no old motion
 * vec4 rotation;      // quaternion x, y, z, w
 * uvec4 info;         // x: flags (FLAG_ALIVE, FLAG_MOVING, camera fade in bits 2-7,
 *                     //    visibility mask in bits 8-15, view in bits 16-31),
 *                     // y: first model mesh, z: mesh count, w: first override
 * </pre>
 *
 * <p>Motion history entry, {@link #MOTION_SIZE} bytes: the instance entry's first three vec4s as
 * they were when the transform shader last saw the slot, zero for none yet.
 *
 * <p>Model mesh entry, {@link #MODEL_MESH_SIZE} bytes: {@code uvec4(meshSlot, meshGeneration,
 * material, kind)}, with {@link #NO_MESH} as the slot when the mesh isn't registered, and the
 * {@link com.ikalagaming.graphics.MeshKind} ordinal, which picks the mesh table the slot is in.
 */
public class InstanceTable {

    /** The size of one instance entry, in bytes. */
    public static final int ENTRY_SIZE = 4 * 4 * Float.BYTES;

    /** Where the high part of the position and the scale start in an entry. */
    public static final int POSITION_HIGH_OFFSET = 0;

    /** Where the low part of the position starts in an entry. */
    public static final int POSITION_LOW_OFFSET = 4 * Float.BYTES;

    /** Where the rotation starts in an entry. */
    public static final int ROTATION_OFFSET = 2 * 4 * Float.BYTES;

    /** Where the flags start in an entry. */
    public static final int INFO_OFFSET = 3 * 4 * Float.BYTES;

    /** Where the view that draws the instance starts in the flags, see {@link InstanceRegistry}. */
    public static final int VIEW_SHIFT = 16;

    /** Set in the flags when the slot holds an instance. */
    public static final int FLAG_ALIVE = 1;

    /**
     * Set in the flags while the instance is moving, see {@link InstanceRegistry#SETTLE_ROUNDS}, so
     * the sky occlusion map, kept from frame to frame, leaves it out.
     */
    public static final int FLAG_MOVING = 2;

    /**
     * Where the camera fade starts in the flags: how much of the instance the camera sees through,
     * from 0 to {@link #CAMERA_FADE_GONE}. Everything but the camera's own view ignores it.
     */
    public static final int CAMERA_FADE_SHIFT = 2;

    /** The camera fade of an instance the camera doesn't draw at all, and the bits it takes. */
    public static final int CAMERA_FADE_GONE = 0x3F;

    /** Where the visibility mask starts in the flags, for ray tracing to filter instances by. */
    public static final int VISIBILITY_MASK_SHIFT = 8;

    /** Every visibility bit, which is what instances get until something needs fewer. */
    public static final int VISIBLE_TO_ALL = 0xFF;

    /** The size of one model mesh entry, in bytes. */
    public static final int MODEL_MESH_SIZE = 4 * Integer.BYTES;

    /** The mesh slot of a model mesh entry whose mesh isn't registered. */
    public static final int NO_MESH = -1;

    /** The size of one material override entry, in bytes. */
    public static final int OVERRIDE_SIZE = Integer.BYTES;

    /** The size of one visibility history entry, in bytes. */
    public static final int HISTORY_SIZE = Integer.BYTES;

    /** The size of one motion history entry, in bytes: position high, low and rotation. */
    public static final int MOTION_SIZE = 3 * 4 * Float.BYTES;

    /** Where the generation tag is in an entry: the low position's w. */
    public static final int GENERATION_OFFSET = POSITION_LOW_OFFSET + 3 * Float.BYTES;

    /** How many slots the instance table starts out holding. */
    public static final int INITIAL_SLOTS = 1024;

    /**
     * A model with instances this frame, and how many.
     *
     * @param model The model.
     * @param instanceCount How many instances it has.
     */
    public record ModelCount(@NonNull Model model, int instanceCount) {}

    /**
     * What the tables held after this frame's upload.
     *
     * @param models Every model with instances, and how many each has.
     * @param slotCapacity How many instance slots there are.
     */
    public record Snapshot(@NonNull List<ModelCount> models, int slotCapacity) {}

    /**
     * Which instances are where. -- GETTER -- Which instances are where.
     *
     * @return The instance registry.
     */
    @Getter private final InstanceRegistry registry = new InstanceRegistry();

    /**
     * The instance table. -- GETTER -- The instance table.
     *
     * @return The instance table.
     */
    @Getter private final DeviceTable instances;

    /**
     * The model mesh list. -- GETTER -- The model mesh list.
     *
     * @return The model mesh list.
     */
    @Getter private final DeviceTable modelMeshes;

    /**
     * The material override list. -- GETTER -- The material override list.
     *
     * @return The material override list.
     */
    @Getter private final DeviceTable overrides;

    /**
     * The visibility history, one entry per override. -- GETTER -- The visibility history.
     *
     * @return The visibility history.
     */
    @Getter private final DeviceTable history;

    /**
     * The motion history, one entry per instance slot. -- GETTER -- The motion history.
     *
     * @return The motion history.
     */
    @Getter private final DeviceTable motion;

    /**
     * What the tables held after the last upload. Render thread only. -- GETTER -- What the tables
     * held after the last upload.
     *
     * @return The snapshot.
     */
    @Getter private Snapshot snapshot = new Snapshot(List.of(), 0);

    /**
     * How many meshes each visible list drew, as last read back from the GPU, then how many the
     * occlusion test hid, see {@code InstanceDrawUpdate}. -- GETTER -- How many meshes each list
     * drew.
     *
     * @return The counts, or an empty array before any are read back. Don't change it.
     */
    @Getter private volatile int[] drawnCounts = new int[0];

    /**
     * How many override entries the tables hold after the last upload: one per mesh of each
     * instance, which is also how many instances the ray tracing scene has room for. Render thread
     * only. -- GETTER -- The override capacity.
     *
     * @return The override entry count.
     */
    @Getter private int overrideCapacity;

    /** Removed instances whose slots can be reused once frames in flight are done with them. */
    private final Queue<Integer> retiring = new ConcurrentLinkedQueue<>();

    /** Which instances the sky occlusion map holds, to draw it again where they change. */
    private final SkyCasters skyCasters = new SkyCasters();

    /** Instance entries changed this frame, kept between frames. Render thread. */
    private DeviceTable.Entries instanceEntries = new DeviceTable.Entries(ENTRY_SIZE);

    /** Model mesh entries changed this frame, kept between frames. Render thread. */
    private DeviceTable.Entries meshEntries = new DeviceTable.Entries(MODEL_MESH_SIZE);

    /** Override entries changed this frame, kept between frames. Render thread. */
    private DeviceTable.Entries overrideEntries = new DeviceTable.Entries(OVERRIDE_SIZE);

    /** History entries cleared this frame, kept between frames. Render thread. */
    private DeviceTable.Entries historyEntries = new DeviceTable.Entries(HISTORY_SIZE);

    /** Always empty: only the transform shader writes the motion history. */
    private DeviceTable.Entries motionEntries = new DeviceTable.Entries(MOTION_SIZE);

    /**
     * Create the tables.
     *
     * @param state The Vulkan state.
     */
    public InstanceTable(@NonNull VulkanState state) {
        instances = new DeviceTable(state, "instance", ENTRY_SIZE, INITIAL_SLOTS);
        modelMeshes = new DeviceTable(state, "model mesh", MODEL_MESH_SIZE, 256);
        overrides = new DeviceTable(state, "material override", OVERRIDE_SIZE, 1024);
        history = new DeviceTable(state, "visibility history", HISTORY_SIZE, 1024);
        motion = new DeviceTable(state, "motion history", MOTION_SIZE, INITIAL_SLOTS);
    }

    /**
     * The high part of a coordinate: the nearest float.
     *
     * @param value The coordinate.
     * @return The high part.
     */
    public static float high(double value) {
        return (float) value;
    }

    /**
     * The low part of a coordinate: what the high part leaves over, as a float.
     *
     * @param value The coordinate.
     * @return The low part.
     */
    public static float low(double value) {
        return (float) (value - (float) value);
    }

    /**
     * Write one instance entry.
     *
     * @param out Where to write it, at its position, which is left unchanged.
     * @param generation The slot's generation.
     * @param alive Whether the slot holds an instance.
     * @param position The world position.
     * @param rotation The rotation.
     * @param scale The uniform scale.
     * @param meshFirst Where its model's meshes start in the model mesh list.
     * @param meshCount How many meshes its model has.
     * @param overrideFirst Where its material overrides start in the override list.
     * @param moving Whether it is moving, see {@link #FLAG_MOVING}.
     * @param view The view that draws it, {@link InstanceRegistry#WORLD_VIEW} for the world.
     * @param cameraFade How much of it the camera sees through, 0 to 1.
     */
    public static void writeEntry(
            @NonNull ByteBuffer out,
            int generation,
            boolean alive,
            @NonNull Vector3dc position,
            @NonNull Quaternionfc rotation,
            float scale,
            int meshFirst,
            int meshCount,
            int overrideFirst,
            boolean moving,
            int view,
            float cameraFade) {
        final int base = out.position();
        out.putFloat(base + POSITION_HIGH_OFFSET, high(position.x()));
        out.putFloat(base + POSITION_HIGH_OFFSET + Float.BYTES, high(position.y()));
        out.putFloat(base + POSITION_HIGH_OFFSET + 2 * Float.BYTES, high(position.z()));
        out.putFloat(base + POSITION_HIGH_OFFSET + 3 * Float.BYTES, scale);
        out.putFloat(base + POSITION_LOW_OFFSET, low(position.x()));
        out.putFloat(base + POSITION_LOW_OFFSET + Float.BYTES, low(position.y()));
        out.putFloat(base + POSITION_LOW_OFFSET + 2 * Float.BYTES, low(position.z()));
        // Plus 1, so a zeroed motion history entry never matches
        out.putInt(base + GENERATION_OFFSET, generation + 1);
        out.putFloat(base + ROTATION_OFFSET, rotation.x());
        out.putFloat(base + ROTATION_OFFSET + Float.BYTES, rotation.y());
        out.putFloat(base + ROTATION_OFFSET + 2 * Float.BYTES, rotation.z());
        out.putFloat(base + ROTATION_OFFSET + 3 * Float.BYTES, rotation.w());
        // A preview's models are left out of the world's ray queries
        final int rays = view == InstanceRegistry.WORLD_VIEW ? VISIBLE_TO_ALL : 0;
        final int flags =
                alive
                        ? FLAG_ALIVE
                                | (moving ? FLAG_MOVING : 0)
                                | packCameraFade(cameraFade) << CAMERA_FADE_SHIFT
                                | rays << VISIBILITY_MASK_SHIFT
                                | view << VIEW_SHIFT
                        : 0;
        out.putInt(base + INFO_OFFSET, flags);
        out.putInt(base + INFO_OFFSET + Integer.BYTES, alive ? meshFirst : 0);
        out.putInt(base + INFO_OFFSET + 2 * Integer.BYTES, alive ? meshCount : 0);
        out.putInt(base + INFO_OFFSET + 3 * Integer.BYTES, alive ? overrideFirst : 0);
    }

    /**
     * A camera fade as the flags hold it. Only a fade of exactly 0 is drawn whole and only one of
     * exactly 1 is left out, so an instance on its way between them is always dithered.
     *
     * @param fade From 0 to 1.
     * @return From 0 to {@link #CAMERA_FADE_GONE}.
     */
    static int packCameraFade(float fade) {
        if (fade <= 0) {
            return 0;
        }
        if (fade >= 1) {
            return CAMERA_FADE_GONE;
        }
        return Math.clamp(Math.round(fade * CAMERA_FADE_GONE), 1, CAMERA_FADE_GONE - 1);
    }

    /**
     * Write one model mesh entry.
     *
     * @param out Where to write it, at its position, which is left unchanged.
     * @param mesh The mesh, or null if it isn't registered.
     * @param materialIndex The mesh's own material index.
     */
    public static void writeModelMesh(
            @NonNull ByteBuffer out, @Nullable MeshHandle mesh, int materialIndex) {
        final int base = out.position();
        out.putInt(base, mesh == null ? NO_MESH : mesh.slot());
        out.putInt(base + Integer.BYTES, mesh == null ? 0 : mesh.generation());
        out.putInt(base + 2 * Integer.BYTES, materialIndex);
        out.putInt(base + 3 * Integer.BYTES, mesh == null ? 0 : mesh.kind().ordinal());
    }

    /**
     * Note that an instance was removed, so its slot is reused once no frame in flight can read it.
     * Safe from any thread.
     *
     * @param slot The slot {@link InstanceRegistry} returned, or -1 for nothing.
     */
    public void retire(int slot) {
        if (slot >= 0) {
            retiring.add(slot);
        }
    }

    /**
     * Note how many meshes each list drew, and how many were hidden, as read back from the GPU.
     *
     * @param counts The counts.
     */
    public void setDrawnCounts(int @NonNull [] counts) {
        // Two arrays taken in turn, as the counts change most frames: a reader holds one only
        // while it shows the counts, well within a frame
        if (!java.util.Arrays.equals(drawnCounts, counts)) {
            int[] next = drawnSpare;
            if (next == null || next.length != counts.length) {
                next = new int[counts.length];
            }
            System.arraycopy(counts, 0, next, 0, counts.length);
            drawnSpare = drawnCounts;
            drawnCounts = next;
        }
    }

    /**
     * Copy in everything that changed, growing the tables if needed, and take this frame's
     * snapshot. Render thread only, at the start of a frame, before anything reads the tables.
     *
     * @param state The Vulkan state.
     * @param commandBuffer The frame's command buffer, recording.
     * @param materials Looks up material indices for the GPU.
     */
    public void record(
            @NonNull VulkanState state,
            @NonNull VkCommandBuffer commandBuffer,
            @NonNull MaterialCache materials) {
        Integer slot;
        while ((slot = retiring.poll()) != null) {
            final int free = slot;
            state.deferFree(() -> registry.free(free));
        }

        // One kept recorder, so the callbacks are not made again every frame
        final Recorder recorder = this.recorder;
        recorder.state = state;
        recorder.materials = materials;
        final List<ModelCount> models = recorder.models;
        models.clear();
        skyCasters.settle(recorder.resident, recorder.sky);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final InstanceRegistry.Capacities capacities = registry.takeChanges(recorder);
            overrideCapacity = capacities.overrides();
            if (capacities.modelsReported()) {
                snapshot = new Snapshot(List.copyOf(models), capacities.slots());
            } else if (snapshot.slotCapacity() != capacities.slots()) {
                snapshot = new Snapshot(snapshot.models(), capacities.slots());
            }

            final boolean work =
                    instances.hasWork(capacities.slots(), instanceEntries)
                            || modelMeshes.hasWork(capacities.modelMeshes(), meshEntries)
                            || overrides.hasWork(capacities.overrides(), overrideEntries)
                            || history.hasWork(capacities.overrides(), historyEntries)
                            || motion.hasWork(capacities.slots(), motionEntries);
            if (!work) {
                return;
            }
            DeviceTable.barrierBefore(commandBuffer, stack);
            instances.record(state, commandBuffer, capacities.slots(), instanceEntries, stack);
            modelMeshes.record(state, commandBuffer, capacities.modelMeshes(), meshEntries, stack);
            overrides.record(state, commandBuffer, capacities.overrides(), overrideEntries, stack);
            history.record(state, commandBuffer, capacities.overrides(), historyEntries, stack);
            motion.record(state, commandBuffer, capacities.slots(), motionEntries, stack);
            DeviceTable.barrierAfter(commandBuffer, stack);
        } finally {
            instanceEntries.clear();
            meshEntries.clear();
            overrideEntries.clear();
            historyEntries.clear();
            recorder.state = null;
            recorder.materials = null;
            recorder.models.clear();
        }
    }

    /**
     * Takes the registry's changes into the tables. Kept, with its callbacks, since changes are
     * taken every frame; its frame's state is set before and cleared after. Render thread.
     */
    private final class Recorder implements InstanceRegistry.Changes {
        /** The frame's Vulkan state. */
        private VulkanState state;

        /** The frame's material lookup. */
        private MaterialCache materials;

        /** The models reported, with their instance counts. */
        private final List<ModelCount> models = new ArrayList<>();

        /** Whether a mesh is resident in the geometry arena. */
        private final Predicate<MeshHandle> resident =
                mesh -> state.geometry.getRegistry().isResident(mesh);

        /** Marks part of the sky map as needing to be drawn again. */
        private final ShadowInvalidation.Visitor sky =
                (min, max) -> {
                    if (state.skyOcclusion != null) {
                        state.skyOcclusion.invalidate(min, max);
                    }
                };

        @Override
        public void instance(
                int changed,
                int generation,
                boolean alive,
                @NonNull Vector3dc position,
                @NonNull Quaternionfc rotation,
                float scale,
                int meshFirst,
                int meshCount,
                int overrideFirst,
                @Nullable Model model,
                boolean moving,
                int view,
                float cameraFade,
                boolean fadeOnly) {
            writeEntry(
                    instanceEntries.next(changed),
                    generation,
                    alive,
                    position,
                    rotation,
                    scale,
                    meshFirst,
                    meshCount,
                    overrideFirst,
                    moving,
                    view,
                    cameraFade);
            if (fadeOnly) {
                // What the camera sees through still casts, so the sky map is still right
                return;
            }
            // Previews' models cast nothing into the world's sky map
            skyCasters.changed(
                    changed,
                    alive && view == InstanceRegistry.WORLD_VIEW,
                    position,
                    rotation,
                    scale,
                    model,
                    moving,
                    resident,
                    sky);
        }

        @Override
        public void modelMesh(int index, @Nullable MeshHandle mesh, @Nullable Material material) {
            writeModelMesh(meshEntries.next(index), mesh, materials.getMaterialIndex(material));
        }

        @Override
        public void override(int index, @Nullable Material material) {
            ByteBuffer out = overrideEntries.next(index);
            out.putInt(out.position(), materials.getMaterialIndex(material));
        }

        @Override
        public void model(@NonNull Model model, int instanceCount) {
            models.add(new ModelCount(model, instanceCount));
        }
    }

    /** Takes changes each frame. */
    private final Recorder recorder = new Recorder();

    /**
     * Free the tables, when shutting down. The GPU must be idle.
     *
     * @param state The Vulkan state.
     */
    public void cleanup(@NonNull VulkanState state) {
        retiring.clear();
        instances.cleanup(state);
        modelMeshes.cleanup(state);
        overrides.cleanup(state);
        history.cleanup(state);
        motion.cleanup(state);
        instanceEntries.free();
        instanceEntries = new DeviceTable.Entries(ENTRY_SIZE);
        meshEntries.free();
        meshEntries = new DeviceTable.Entries(MODEL_MESH_SIZE);
        overrideEntries.free();
        overrideEntries = new DeviceTable.Entries(OVERRIDE_SIZE);
        historyEntries.free();
        historyEntries = new DeviceTable.Entries(HISTORY_SIZE);
        motionEntries.free();
        motionEntries = new DeviceTable.Entries(MOTION_SIZE);
    }

    /** The counts array not shown now, written next. Render thread. */
    private int[] drawnSpare;
}
