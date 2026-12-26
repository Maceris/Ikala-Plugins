package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.AnimationState;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import javax.annotation.Nullable;

/**
 * Tracks everything placed in the scene: which plugin owns each instance, its model, transform,
 * material overrides and animation, and which instances changed since the GPU's copy of the table
 * was last updated. This is only bookkeeping, with no Vulkan calls, so it can be tested on its own;
 * {@link InstanceTable} owns the GPU copy.
 *
 * <p>Each slot has a generation that goes up when its instance is removed, so a handle to a removed
 * instance never resolves to whatever takes the slot next. Removing an instance doesn't free its
 * slot, since frames in flight may still read it: the caller {@link #free(int) frees} it once those
 * frames are done.
 *
 * <p>Instances are placed and changed from any thread, and plugins are unloaded from the event
 * dispatcher thread while the main thread renders, so every method holds {@link #lock}.
 */
public class InstanceRegistry {

    /**
     * Receives an instance's transform, such as to draw its bounds.
     *
     * <p>Called with the registry locked, so it must not call back into the registry.
     */
    @FunctionalInterface
    public interface ChangeWriter {
        /**
         * Write one slot.
         *
         * @param slot The slot.
         * @param alive Whether the slot holds an instance. If not, the other values are zero.
         * @param position The world position.
         * @param rotation The rotation.
         * @param scale The uniform scale.
         */
        void write(
                int slot,
                boolean alive,
                @NonNull Vector3dc position,
                @NonNull Quaternionfc rotation,
                float scale);
    }

    /**
     * Receives the instances of a model, to draw them.
     *
     * <p>Called with the registry locked, so it must not call back into the registry.
     */
    @FunctionalInterface
    public interface InstanceVisitor {
        /**
         * Visit one instance.
         *
         * @param slot The instance's slot.
         * @param materials The material override for each mesh, null entries for none. Don't change
         *     it.
         * @param animation The animation state, or null if it isn't animating.
         */
        void visit(int slot, @NonNull Material[] materials, @Nullable AnimationState animation);
    }

    /**
     * Receives everything the GPU's copy needs this frame: each instance, model mesh list entry and
     * material override that changed, and the instance count of every model, all from one locked
     * snapshot so they agree with each other.
     *
     * <p>Called with the registry locked, so it must not call back into the registry.
     */
    public interface Changes {
        /**
         * An instance table entry changed.
         *
         * @param slot The slot.
         * @param generation The slot's generation, which changes when its instance is removed, so a
         *     new instance in it doesn't take the old one's motion.
         * @param alive Whether the slot holds an instance. If not, the other values are zero.
         * @param position The world position.
         * @param rotation The rotation.
         * @param scale The uniform scale.
         * @param meshFirst Where its model's meshes start in the model mesh list.
         * @param meshCount How many meshes its model has.
         * @param overrideFirst Where its material overrides start in the override list.
         * @param model Its model, or null if the slot holds none.
         * @param moving Whether it moved within the last {@link #SETTLE_ROUNDS} rounds of changes,
         *     so maps kept from frame to frame leave it out.
         * @param view The view that draws it, {@link #WORLD_VIEW} for the world.
         * @param cameraFade How much of it the camera sees through, 0 to 1.
         * @param fadeOnly Whether nothing but the fade changed, so it casts what it did.
         */
        void instance(
                int slot,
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
                boolean fadeOnly);

        /**
         * A model mesh list entry changed.
         *
         * @param index Where it is in the list.
         * @param mesh The mesh, or null if the model's mesh isn't registered.
         * @param material The mesh's own material, or null for the default.
         */
        void modelMesh(int index, @Nullable MeshHandle mesh, @Nullable Material material);

        /**
         * A material override changed.
         *
         * @param index Where it is in the override list.
         * @param material The override, or null for none.
         */
        void override(int index, @Nullable Material material);

        /**
         * A model that has instances, and how many. Every such model is reported whenever any
         * model's count changed since the last time, see {@link Capacities#modelsReported}.
         *
         * @param model The model.
         * @param instanceCount Its instance count.
         */
        void model(@NonNull Model model, int instanceCount);
    }

    /**
     * How many entries the GPU tables must hold, read along with the changes.
     *
     * @param slots The instance table.
     * @param modelMeshes The model mesh list.
     * @param overrides The material override list.
     * @param modelsReported Whether every model's instance count was reported, which happens only
     *     when one changed since the last time.
     */
    public record Capacities(int slots, int modelMeshes, int overrides, boolean modelsReported) {}

    /** The capacities last handed out. Guarded by the lock. */
    private Capacities lastCapacities;

    /**
     * The instances of one model, and where its meshes are in the model mesh list.
     *
     * @param slots The slots of its instances, in the order they were placed.
     * @param meshFirst Where its meshes start in the model mesh list.
     * @param meshCount How many meshes it has.
     */
    private record ModelState(LinkedHashSet<Integer> slots, int meshFirst, int meshCount) {}

    /**
     * How many rounds of changes, frames, an instance that moved must stay still before it counts
     * as still again. One that moves every frame or so stays moving, so what is kept from frame to
     * frame isn't drawn again for it each time; one put down stops moving a second or so later.
     */
    public static final int SETTLE_ROUNDS = 60;

    /** How many slots to add when the table runs out. */
    private static final int SLOT_GROWTH = 256;

    /** The most entries the model mesh and override lists can hold. */
    private static final int MAX_LIST_ENTRIES = Integer.MAX_VALUE / 64;

    /** An empty transform, written for removed slots. */
    private static final Vector3dc ZERO = new Vector3d();

    /** The identity rotation, written for removed slots. */
    private static final Quaternionfc IDENTITY = new Quaternionf();

    /** The view of the world, which instances are in unless placed in a preview. */
    public static final int WORLD_VIEW = 0;

    /** The highest view an instance can be in, set by the bits the GPU table keeps for it. */
    public static final int MAX_VIEW = 0xFFFF;

    /** Guards every field below. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The plugin that owns the instance in each slot, or null if the slot is free or retiring. */
    private String[] owners = new String[0];

    /** The handle given out for each slot, or null if the slot is free or retiring. */
    private InstanceHandle[] handles = new InstanceHandle[0];

    /** The world position of each slot. */
    private Vector3d[] positions = new Vector3d[0];

    /** The rotation of each slot. */
    private Quaternionf[] rotations = new Quaternionf[0];

    /** The uniform scale of each slot. */
    private float[] scales = new float[0];

    /** The material override of each mesh, per slot. */
    private Material[][] materials = new Material[0][];

    /** The animation state of each slot, or null. */
    private AnimationState[] animations = new AnimationState[0];

    /** The generation of each slot, which handles must match. */
    private int[] generations = new int[0];

    /** The view each slot is drawn in, {@link #WORLD_VIEW} for the world. */
    private int[] views = new int[0];

    /** How much of each slot's instance the camera sees through, 0 to 1. */
    private float[] cameraFades = new float[0];

    /** Slots that are free to reuse, taken lowest first, which keeps the table compact. */
    private final BitSet freeSlots = new BitSet();

    /** No slot below this is free. */
    private int lowestFree;

    /** Slots whose GPU copy is out of date. */
    private final BitSet changed = new BitSet();

    /** Changed slots where more than the camera fade changed. */
    private final BitSet recast = new BitSet();

    /** Each model that has instances. */
    private final Map<Model, ModelState> byModel = new HashMap<>();

    /** Hands out room in the model mesh list, one entry per mesh of each model with instances. */
    private final RangeAllocator modelMeshes = new RangeAllocator(256, MAX_LIST_ENTRIES);

    /** Hands out room in the override list, one entry per mesh of each instance. */
    private final RangeAllocator overrides = new RangeAllocator(1024, MAX_LIST_ENTRIES);

    /** Where each slot's material overrides start in the override list. */
    private int[] overrideFirsts = new int[0];

    /** Models whose model mesh list entries are out of date. */
    private final Set<Model> changedModels = new LinkedHashSet<>();

    /** Whether any model's instance count changed since they were last reported. */
    private boolean countsChanged = true;

    /** Slots whose material overrides are out of date. */
    private final BitSet changedOverrides = new BitSet();

    /** How many instances are placed and not removed. */
    private int liveCount;

    /** Slots whose instance was handed over at least once, so a transform is a move. */
    private final BitSet reported = new BitSet();

    /** Slots whose instance moved within the last {@link #SETTLE_ROUNDS} rounds. */
    private final BitSet moving = new BitSet();

    /** The round each moving slot last moved in. */
    private int[] movedRounds = new int[0];

    /** How many rounds of changes have been taken. */
    private int round;

    /**
     * Place an instance. It is drawn from the next frame on.
     *
     * @param owner The key of the plugin that owns it.
     * @param model The model to place.
     * @param position The world position.
     * @param rotation The rotation.
     * @param scale The uniform scale.
     * @return The handle.
     */
    public InstanceHandle place(
            @NonNull String owner,
            @NonNull Model model,
            @NonNull Vector3dc position,
            @NonNull Quaternionfc rotation,
            float scale) {
        return place(owner, model, position, rotation, scale, WORLD_VIEW);
    }

    /**
     * Place an instance that only one view draws, like a model in a preview. It is drawn from the
     * next frame on.
     *
     * @param owner The key of the plugin that owns it.
     * @param model The model to place.
     * @param position The world position.
     * @param rotation The rotation.
     * @param scale The uniform scale.
     * @param view The view that draws it, {@link #WORLD_VIEW} for the world.
     * @return The handle.
     * @throws IllegalArgumentException If the view is out of range.
     */
    public InstanceHandle place(
            @NonNull String owner,
            @NonNull Model model,
            @NonNull Vector3dc position,
            @NonNull Quaternionfc rotation,
            float scale,
            int view) {
        if (view < 0 || view > MAX_VIEW) {
            throw new IllegalArgumentException("View " + view + " is outside 0 to " + MAX_VIEW);
        }
        lock.lock();
        try {
            final int slot = takeSlot();
            views[slot] = view;
            cameraFades[slot] = 0;
            final InstanceHandle handle = new InstanceHandle(slot, generations[slot], model);
            owners[slot] = owner;
            handles[slot] = handle;
            positions[slot].set(position);
            rotations[slot].set(rotation);
            scales[slot] = scale;
            final int meshCount = model.getMeshDataList().size();
            materials[slot] = new Material[meshCount];
            animations[slot] = null;
            ModelState state = byModel.get(model);
            if (state == null) {
                state =
                        new ModelState(
                                new LinkedHashSet<>(), allocate(modelMeshes, meshCount), meshCount);
                byModel.put(model, state);
                changedModels.add(model);
            }
            state.slots().add(slot);
            countsChanged = true;
            reported.clear(slot);
            moving.clear(slot);
            overrideFirsts[slot] = allocate(overrides, meshCount);
            changedOverrides.set(slot);
            changeLocked(slot);
            liveCount += 1;
            return handle;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change an instance's transform.
     *
     * @param owner The key of the plugin asking, which must own it, or null to skip the check.
     * @param handle The instance.
     * @param position The new position, or null to keep it.
     * @param rotation The new rotation, or null to keep it.
     * @param scale The new scale, or NaN to keep it.
     * @return False if the handle is stale or owned by another plugin.
     */
    public boolean transform(
            @Nullable String owner,
            @Nullable InstanceHandle handle,
            @Nullable Vector3dc position,
            @Nullable Quaternionfc rotation,
            float scale) {
        lock.lock();
        try {
            if (!isOwnedLocked(owner, handle)) {
                return false;
            }
            final int slot = handle.slot();
            if (position != null) {
                positions[slot].set(position);
            }
            if (rotation != null) {
                rotations[slot].set(rotation);
            }
            if (!Float.isNaN(scale)) {
                scales[slot] = scale;
            }
            if (reported.get(slot)) {
                moving.set(slot);
                movedRounds[slot] = round;
            }
            changeLocked(slot);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change the material one of an instance's meshes is drawn with.
     *
     * @param owner The key of the plugin asking, which must own it, or null to skip the check.
     * @param handle The instance.
     * @param meshIndex The mesh, by its index in the model.
     * @param material The material, or null to use the mesh's own.
     * @return False if the handle is stale or owned by another plugin.
     * @throws IndexOutOfBoundsException If the model has no such mesh.
     */
    public boolean setMaterial(
            @Nullable String owner,
            @Nullable InstanceHandle handle,
            int meshIndex,
            @Nullable Material material) {
        lock.lock();
        try {
            if (!isOwnedLocked(owner, handle)) {
                return false;
            }
            Material[] slotMaterials = materials[handle.slot()];
            if (meshIndex < 0 || meshIndex >= slotMaterials.length) {
                throw new IndexOutOfBoundsException(
                        "Mesh " + meshIndex + " of " + slotMaterials.length);
            }
            slotMaterials[meshIndex] = material;
            changedOverrides.set(handle.slot());
            // Handed over again too, so maps kept from frame to frame draw it again
            changeLocked(handle.slot());
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change how much of an instance the camera sees through.
     *
     * @param owner The key of the plugin asking, which must own it, or null to skip the check.
     * @param handle The instance.
     * @param fade From 0, drawn whole, to 1, not drawn.
     * @return False if the handle is stale or owned by another plugin.
     * @throws IllegalArgumentException If the fade is outside 0 to 1.
     */
    public boolean setCameraFade(
            @Nullable String owner, @Nullable InstanceHandle handle, float fade) {
        if (!(fade >= 0 && fade <= 1)) {
            throw new IllegalArgumentException("Camera fade " + fade + " is outside 0 to 1");
        }
        lock.lock();
        try {
            if (!isOwnedLocked(owner, handle)) {
                return false;
            }
            final int slot = handle.slot();
            if (cameraFades[slot] != fade) {
                cameraFades[slot] = fade;
                changed.set(slot);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change an instance's animation.
     *
     * @param owner The key of the plugin asking, which must own it, or null to skip the check.
     * @param handle The instance.
     * @param animation The animation state, or null to stop animating.
     * @return False if the handle is stale or owned by another plugin.
     */
    public boolean setAnimation(
            @Nullable String owner,
            @Nullable InstanceHandle handle,
            @Nullable AnimationState animation) {
        lock.lock();
        try {
            if (!isOwnedLocked(owner, handle)) {
                return false;
            }
            animations[handle.slot()] = animation;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Read an instance's position.
     *
     * @param handle The instance.
     * @param dest Where to store the position.
     * @return False if the handle is stale, leaving dest unchanged.
     */
    public boolean getPosition(@Nullable InstanceHandle handle, @NonNull Vector3d dest) {
        lock.lock();
        try {
            if (!isValidLocked(handle)) {
                return false;
            }
            dest.set(positions[handle.slot()]);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Read an instance's rotation.
     *
     * @param handle The instance.
     * @param dest Where to store the rotation.
     * @return False if the handle is stale, leaving dest unchanged.
     */
    public boolean getRotation(@Nullable InstanceHandle handle, @NonNull Quaternionf dest) {
        lock.lock();
        try {
            if (!isValidLocked(handle)) {
                return false;
            }
            dest.set(rotations[handle.slot()]);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether a handle still refers to a placed instance.
     *
     * @param handle The handle.
     * @return True if it hasn't been removed.
     */
    public boolean isValid(@Nullable InstanceHandle handle) {
        lock.lock();
        try {
            return isValidLocked(handle);
        } finally {
            lock.unlock();
        }
    }

    /**
     * The plugin that owns an instance.
     *
     * @param handle The instance.
     * @return The owner's key, or null if the handle is null or stale.
     */
    public String ownerOf(@Nullable InstanceHandle handle) {
        lock.lock();
        try {
            return isValidLocked(handle) ? owners[handle.slot()] : null;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove an instance. Its handle goes stale and it stops being drawn from the next frame, but
     * its slot stays taken until the caller frees it.
     *
     * @param owner The key of the plugin asking, which must own it, or null to skip the check.
     * @param handle The instance.
     * @return The slot to free once no frame in flight can read it, or -1 if the handle was stale
     *     or owned by another plugin.
     */
    public int remove(@Nullable String owner, @Nullable InstanceHandle handle) {
        lock.lock();
        try {
            return isOwnedLocked(owner, handle) ? removeLocked(handle.slot()) : -1;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove every instance a plugin owns.
     *
     * @param owner The plugin's key.
     * @return The slots to free once no frame in flight can read them.
     */
    public List<Integer> removeAllOwnedBy(@NonNull String owner) {
        lock.lock();
        try {
            List<Integer> removed = new ArrayList<>();
            for (int slot = 0; slot < handles.length; ++slot) {
                if (handles[slot] != null && owner.equals(owners[slot])) {
                    removed.add(removeLocked(slot));
                }
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Remove every instance of a model, such as when the model is replaced in the scene.
     *
     * @param model The model.
     * @return The slots to free once no frame in flight can read them.
     */
    public List<Integer> removeAllOf(@NonNull Model model) {
        lock.lock();
        try {
            List<Integer> removed = new ArrayList<>();
            ModelState state = byModel.get(model);
            if (state != null) {
                for (int slot : List.copyOf(state.slots())) {
                    removed.add(removeLocked(slot));
                }
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Free a removed instance's slot for reuse. Only call this once no frame in flight can read it.
     *
     * @param slot The slot.
     */
    public void free(int slot) {
        lock.lock();
        try {
            freeSlots.set(slot);
            lowestFree = Math.min(lowestFree, slot);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Hand everything that changed since the last call to the GPU's copy, and forget the changes:
     * instances that were placed, moved or removed, model mesh lists of models that got their first
     * instance, and material overrides. Every model with instances is reported too, from the same
     * snapshot, so the space set aside for each model's draws matches the instances culled.
     *
     * @param changes Receives the changes, each kind lowest index first.
     * @return How big the GPU tables must be.
     */
    public Capacities takeChanges(@NonNull Changes changes) {
        lock.lock();
        try {
            round += 1;
            // Instances still long enough count as still again, handed over to say so
            for (int slot = moving.nextSetBit(0); slot >= 0; slot = moving.nextSetBit(slot + 1)) {
                if (round - movedRounds[slot] > SETTLE_ROUNDS) {
                    moving.clear(slot);
                    changeLocked(slot);
                }
            }
            for (int slot = changed.nextSetBit(0); slot >= 0; slot = changed.nextSetBit(slot + 1)) {
                final InstanceHandle handle = handles[slot];
                if (handle != null) {
                    ModelState state = byModel.get(handle.model());
                    changes.instance(
                            slot,
                            handle.generation(),
                            true,
                            positions[slot],
                            rotations[slot],
                            scales[slot],
                            state.meshFirst(),
                            state.meshCount(),
                            overrideFirsts[slot],
                            handle.model(),
                            moving.get(slot),
                            views[slot],
                            cameraFades[slot],
                            !recast.get(slot));
                    reported.set(slot);
                } else {
                    changes.instance(
                            slot,
                            generations[slot],
                            false,
                            ZERO,
                            IDENTITY,
                            0,
                            0,
                            0,
                            0,
                            null,
                            false,
                            WORLD_VIEW,
                            0,
                            false);
                }
            }
            changed.clear();
            recast.clear();
            // Most frames change no models, so no iterator is made for them
            for (Model model :
                    changedModels.isEmpty()
                            ? java.util.Collections.<Model>emptySet()
                            : changedModels) {
                ModelState state = byModel.get(model);
                List<MeshData> meshes = model.getMeshDataList();
                for (int i = 0; i < state.meshCount(); ++i) {
                    MeshData mesh = meshes.get(i);
                    // Animated models draw from their pose copies, which culling doesn't know
                    changes.modelMesh(
                            state.meshFirst() + i,
                            model.isAnimated() ? null : mesh.getMesh(),
                            mesh.getMaterial());
                }
            }
            changedModels.clear();
            for (int slot = changedOverrides.nextSetBit(0);
                    slot >= 0;
                    slot = changedOverrides.nextSetBit(slot + 1)) {
                final Material[] slotMaterials = materials[slot];
                for (int i = 0; i < slotMaterials.length; ++i) {
                    changes.override(overrideFirsts[slot] + i, slotMaterials[i]);
                }
            }
            changedOverrides.clear();
            // Only when they changed, so a still scene reports nothing a frame
            final boolean report = countsChanged;
            if (report) {
                byModel.forEach((model, state) -> changes.model(model, state.slots().size()));
                countsChanged = false;
            }
            // The last again while they are the same, as a still scene asks every frame
            final Capacities last = lastCapacities;
            if (last != null
                    && last.slots() == handles.length
                    && last.modelMeshes() == modelMeshes.getCapacity()
                    && last.overrides() == overrides.getCapacity()
                    && last.modelsReported() == report) {
                return last;
            }
            final Capacities made =
                    new Capacities(
                            handles.length,
                            modelMeshes.getCapacity(),
                            overrides.getCapacity(),
                            report);
            lastCapacities = made;
            return made;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Visit the instances of a model, in the order they were placed.
     *
     * @param model The model.
     * @param visitor Receives each instance.
     * @return How many instances it has.
     */
    public int visit(@NonNull Model model, @NonNull InstanceVisitor visitor) {
        lock.lock();
        try {
            ModelState state = byModel.get(model);
            if (state == null) {
                return 0;
            }
            for (int slot : state.slots()) {
                visitor.visit(slot, materials[slot], animations[slot]);
            }
            return state.slots().size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Visit the transform of every instance of a model, such as to draw its bounds.
     *
     * @param model The model.
     * @param visitor Receives each instance's position, rotation and scale. Don't keep them.
     */
    public void visitTransforms(@NonNull Model model, @NonNull ChangeWriter visitor) {
        lock.lock();
        try {
            ModelState state = byModel.get(model);
            if (state != null) {
                for (int slot : state.slots()) {
                    visitor.write(slot, true, positions[slot], rotations[slot], scales[slot]);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Receives an instance's place and what its meshes are drawn with. */
    @FunctionalInterface
    public interface PlacedVisitor {
        /**
         * Visit an instance. Don't keep or change what is passed.
         *
         * @param slot The instance's slot.
         * @param position Where it is, in the world.
         * @param scale Its scale.
         * @param materials The material override for each mesh, null entries for none.
         */
        void visit(
                int slot, @NonNull Vector3d position, float scale, @NonNull Material[] materials);
    }

    /**
     * Visit where every instance of a model is and what its meshes are drawn with.
     *
     * @param model The model.
     * @param visitor Receives each instance.
     */
    public void visitPlaced(@NonNull Model model, @NonNull PlacedVisitor visitor) {
        lock.lock();
        try {
            ModelState state = byModel.get(model);
            if (state != null) {
                for (int slot : state.slots()) {
                    visitor.visit(slot, positions[slot], scales[slot], materials[slot]);
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many instances a model has.
     *
     * @param model The model.
     * @return The number of instances.
     */
    public int countOf(@NonNull Model model) {
        lock.lock();
        try {
            ModelState state = byModel.get(model);
            return state == null ? 0 : state.slots().size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Count the instances a plugin owns.
     *
     * @param owner The plugin's key.
     * @return The number of instances it owns.
     */
    public int countOwnedBy(@NonNull String owner) {
        lock.lock();
        try {
            int count = 0;
            for (int slot = 0; slot < handles.length; ++slot) {
                if (handles[slot] != null && owner.equals(owners[slot])) {
                    ++count;
                }
            }
            return count;
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many instances are placed.
     *
     * @return The number of instances not removed.
     */
    public int getInstanceCount() {
        lock.lock();
        try {
            return liveCount;
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many slots the table has, which the GPU copy must hold.
     *
     * @return The slot count.
     */
    public int getSlotCapacity() {
        lock.lock();
        try {
            return handles.length;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take a free slot, growing the table if there is none. The lock must be held.
     *
     * @return The slot.
     */
    private int takeSlot() {
        int slot = freeSlots.nextSetBit(lowestFree);
        if (slot < 0) {
            final int oldLength = handles.length;
            final int newLength = oldLength + SLOT_GROWTH;
            owners = Arrays.copyOf(owners, newLength);
            handles = Arrays.copyOf(handles, newLength);
            positions = Arrays.copyOf(positions, newLength);
            rotations = Arrays.copyOf(rotations, newLength);
            scales = Arrays.copyOf(scales, newLength);
            materials = Arrays.copyOf(materials, newLength);
            animations = Arrays.copyOf(animations, newLength);
            generations = Arrays.copyOf(generations, newLength);
            views = Arrays.copyOf(views, newLength);
            cameraFades = Arrays.copyOf(cameraFades, newLength);
            overrideFirsts = Arrays.copyOf(overrideFirsts, newLength);
            movedRounds = Arrays.copyOf(movedRounds, newLength);
            for (int added = oldLength; added < newLength; ++added) {
                positions[added] = new Vector3d();
                rotations[added] = new Quaternionf();
            }
            freeSlots.set(oldLength, newLength);
            slot = oldLength;
        }
        freeSlots.clear(slot);
        lowestFree = slot + 1;
        return slot;
    }

    /**
     * Allocate room in one of the lists. The lock must be held.
     *
     * @param list The list's allocator.
     * @param length How many entries.
     * @return Where they start.
     * @throws IllegalStateException If the list is full.
     */
    private static int allocate(RangeAllocator list, int length) {
        final int first = list.allocate(length);
        if (first < 0) {
            throw new IllegalStateException("No room for " + length + " more list entries");
        }
        return first;
    }

    /**
     * Note that a slot's GPU copy is out of date, in more than its camera fade. The lock must be
     * held.
     *
     * @param slot The slot.
     */
    private void changeLocked(int slot) {
        changed.set(slot);
        recast.set(slot);
    }

    /**
     * Check a handle against the tracked state. The lock must be held.
     *
     * @param handle The handle.
     * @return Whether the handle refers to the live instance in its slot.
     */
    private boolean isValidLocked(@Nullable InstanceHandle handle) {
        if (handle == null) {
            return false;
        }
        final int slot = handle.slot();
        return slot >= 0 && slot < handles.length && handle.equals(handles[slot]);
    }

    /**
     * Check a handle is valid and owned by a plugin. The lock must be held.
     *
     * @param owner The plugin's key, or null to only check the handle.
     * @param handle The handle.
     * @return Whether the handle is live and owned by that plugin.
     */
    private boolean isOwnedLocked(@Nullable String owner, @Nullable InstanceHandle handle) {
        return isValidLocked(handle) && (owner == null || owner.equals(owners[handle.slot()]));
    }

    /**
     * Clear a slot's instance and bump its generation, keeping the slot taken. The lock must be
     * held, and the slot must hold an instance.
     *
     * @param slot The slot.
     * @return The slot.
     */
    private int removeLocked(int slot) {
        final InstanceHandle handle = handles[slot];
        final Model model = handle.model();
        final int meshCount = materials[slot].length;
        // The entry written for the removed slot is not alive, so nothing reads these anymore
        overrides.free(overrideFirsts[slot], meshCount);
        changedOverrides.clear(slot);
        ModelState state = byModel.get(model);
        if (state != null) {
            state.slots().remove(slot);
            countsChanged = true;
            if (state.slots().isEmpty()) {
                modelMeshes.free(state.meshFirst(), state.meshCount());
                byModel.remove(model);
                changedModels.remove(model);
            }
        }
        owners[slot] = null;
        handles[slot] = null;
        materials[slot] = null;
        animations[slot] = null;
        generations[slot] += 1;
        reported.clear(slot);
        moving.clear(slot);
        changeLocked(slot);
        liveCount -= 1;
        return slot;
    }
}
