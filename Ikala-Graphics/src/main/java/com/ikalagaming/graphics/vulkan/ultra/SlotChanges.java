package com.ikalagaming.graphics.vulkan.ultra;

import com.ikalagaming.graphics.vulkan.MeshRegistry;

import lombok.NonNull;
import org.joml.Vector3fc;

import java.util.Arrays;

/**
 * The latest change of each mesh table slot that is still to be acted on, in the order the slots
 * first changed. Keeps its room, so noting changes and acting on them makes nothing once there has
 * been room for as many.
 *
 * <p>To act on them, go through the indices under {@link #size()}, {@link #remove} the ones that
 * are done with, then {@link #squeeze()}. Render thread only.
 */
final class SlotChanges implements MeshRegistry.EntryWriter {

    /** The slot of a change that was removed. */
    private static final int REMOVED = -1;

    /** How many changes there is room for at first. */
    private static final int MIN_ROOM = 64;

    /** Each change's slot, or {@link #REMOVED}. */
    private int[] slots = new int[MIN_ROOM];

    /** Whether each change's slot holds a mesh that can be drawn. */
    private boolean[] residents = new boolean[MIN_ROOM];

    /** Each change's slot's generation. */
    private int[] generations = new int[MIN_ROOM];

    /** Where each change's mesh's vertices start. */
    private int[] vertexOffsets = new int[MIN_ROOM];

    /** Where each change's mesh's indices start. */
    private int[] firstIndices = new int[MIN_ROOM];

    /** How many indices each change's mesh has. */
    private int[] indexCounts = new int[MIN_ROOM];

    /** One more than each slot's change's index, or 0 for a slot with none. */
    private int[] places = new int[MIN_ROOM];

    /** How many changes there are, with the removed ones until they are squeezed out. */
    private int size;

    @Override
    public void write(
            int slot,
            boolean resident,
            int generation,
            int vertexOffset,
            int firstIndex,
            int indexCount,
            @NonNull Vector3fc aabbMin,
            @NonNull Vector3fc aabbMax) {
        put(slot, resident, generation, vertexOffset, firstIndex, indexCount);
    }

    /**
     * Note a slot's change. It takes the place of one the slot already has.
     *
     * @param slot The slot.
     * @param resident Whether it holds a mesh that can be drawn.
     * @param generation The slot's generation.
     * @param vertexOffset Where its vertices start.
     * @param firstIndex Where its indices start.
     * @param indexCount How many indices it has.
     */
    void put(
            int slot,
            boolean resident,
            int generation,
            int vertexOffset,
            int firstIndex,
            int indexCount) {
        if (slot >= places.length) {
            places = Arrays.copyOf(places, Math.max(slot + 1, 2 * places.length));
        }
        if (places[slot] == 0) {
            if (size == slots.length) {
                grow(2 * size);
            }
            places[slot] = ++size;
        }
        final int at = places[slot] - 1;
        slots[at] = slot;
        residents[at] = resident;
        generations[at] = generation;
        vertexOffsets[at] = vertexOffset;
        firstIndices[at] = firstIndex;
        indexCounts[at] = indexCount;
    }

    /**
     * Make room for more changes.
     *
     * @param room How many.
     */
    private void grow(int room) {
        slots = Arrays.copyOf(slots, room);
        residents = Arrays.copyOf(residents, room);
        generations = Arrays.copyOf(generations, room);
        vertexOffsets = Arrays.copyOf(vertexOffsets, room);
        firstIndices = Arrays.copyOf(firstIndices, room);
        indexCounts = Arrays.copyOf(indexCounts, room);
    }

    /**
     * How many changes there are, counting removed ones until {@link #squeeze()}.
     *
     * @return The count.
     */
    int size() {
        return size;
    }

    /**
     * Which slot changed.
     *
     * @param index The change.
     * @return The slot.
     */
    int slot(int index) {
        return slots[index];
    }

    /**
     * Whether the slot holds a mesh that can be drawn.
     *
     * @param index The change.
     * @return True if it does.
     */
    boolean resident(int index) {
        return residents[index];
    }

    /**
     * The slot's generation.
     *
     * @param index The change.
     * @return The generation.
     */
    int generation(int index) {
        return generations[index];
    }

    /**
     * Where the mesh's vertices start.
     *
     * @param index The change.
     * @return The first vertex.
     */
    int vertexOffset(int index) {
        return vertexOffsets[index];
    }

    /**
     * Where the mesh's indices start.
     *
     * @param index The change.
     * @return The first index.
     */
    int firstIndex(int index) {
        return firstIndices[index];
    }

    /**
     * How many indices the mesh has.
     *
     * @param index The change.
     * @return The count.
     */
    int indexCount(int index) {
        return indexCounts[index];
    }

    /**
     * Take a change out. The others keep their indices until {@link #squeeze()}, which must be
     * called before another change is noted.
     *
     * @param index The change, not yet removed.
     */
    void remove(int index) {
        places[slots[index]] = 0;
        slots[index] = REMOVED;
    }

    /** Close the gaps removed changes left, keeping the order of the rest. */
    void squeeze() {
        int kept = 0;
        for (int i = 0; i < size; ++i) {
            if (slots[i] == REMOVED) {
                continue;
            }
            if (kept != i) {
                slots[kept] = slots[i];
                residents[kept] = residents[i];
                generations[kept] = generations[i];
                vertexOffsets[kept] = vertexOffsets[i];
                firstIndices[kept] = firstIndices[i];
                indexCounts[kept] = indexCounts[i];
                places[slots[kept]] = kept + 1;
            }
            ++kept;
        }
        size = kept;
    }
}
