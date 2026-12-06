package com.ikalagaming.converter.modelgraph.grid;

import com.ikalagaming.graphics.bake.Face;

import lombok.NonNull;

import java.util.EnumMap;
import java.util.Map;

/**
 * One shape of a model and how it is drawn: the material slot of its faces, any faces in other
 * slots, whether it hides faces of other parts it touches, and where its texture starts.
 *
 * @param name The part's name, unique in its model; reports and errors use it.
 * @param shape The shape.
 * @param slot The material slot its faces belong to.
 * @param faceSlots Slots for some faces, by the way they face, in place of {@code slot}.
 * @param hides Whether it hides faces of other parts that it touches.
 * @param uvFromPart Whether its texture starts at its own low corner instead of the model's origin.
 * @param uvMeters Whether a finer voxel part keeps 16 texels per meter, instead of a texel per
 *     voxel face.
 */
public record Part(
        @NonNull String name,
        @NonNull Primitive shape,
        @NonNull String slot,
        @NonNull Map<Face, String> faceSlots,
        boolean hides,
        boolean uvFromPart,
        boolean uvMeters) {
    /**
     * Check the names and keep a copy of the face slots.
     *
     * @param name The part's name, unique in its model; reports and errors use it.
     * @param shape The shape.
     * @param slot The material slot its faces belong to.
     * @param faceSlots Slots for some faces, by the way they face, in place of {@code slot}.
     * @param hides Whether it hides faces of other parts that it touches.
     * @param uvFromPart Whether its texture starts at its own low corner instead of the model's
     *     origin.
     * @param uvMeters Whether a finer voxel part keeps 16 texels per meter.
     */
    public Part {
        if (name.isBlank()) {
            throw new GridException("a part needs a name");
        }
        if (slot.isBlank()) {
            throw new GridException("a slot needs a name").inPart(name);
        }
        faceSlots = Map.copyOf(faceSlots);
    }

    /**
     * A part whose finer voxels, if any, get a texel per voxel face.
     *
     * @param name The part's name, unique in its model.
     * @param shape The shape.
     * @param slot The material slot its faces belong to.
     * @param faceSlots Slots for some faces, by the way they face, in place of {@code slot}.
     * @param hides Whether it hides faces of other parts that it touches.
     * @param uvFromPart Whether its texture starts at its own low corner.
     */
    public Part(
            @NonNull String name,
            @NonNull Primitive shape,
            @NonNull String slot,
            @NonNull Map<Face, String> faceSlots,
            boolean hides,
            boolean uvFromPart) {
        this(name, shape, slot, faceSlots, hides, uvFromPart, false);
    }

    /**
     * The same part with another shape and name, as voxel operations make.
     *
     * @param newName The new part's name.
     * @param newShape Its shape.
     * @return The part.
     */
    public Part withShape(@NonNull String newName, @NonNull Primitive newShape) {
        return new Part(newName, newShape, slot, faceSlots, hides, uvFromPart, uvMeters);
    }

    /**
     * How many times a texture repeats per meter, over once: a finer voxel part's resolution, so a
     * texel covers a voxel face, unless it keeps meters.
     *
     * @return 1, 2 or 4.
     */
    public int uvScale() {
        return !uvMeters && shape instanceof VoxelGrid grid ? grid.getResolution() : 1;
    }

    /**
     * A part with one slot and the usual rules: boxes and voxels hide what they touch, planes
     * don't, and the texture starts at the model's origin.
     *
     * @param name The part's name.
     * @param shape The shape.
     * @param slot The material slot.
     * @return The part.
     */
    public static Part of(@NonNull String name, @NonNull Primitive shape, @NonNull String slot) {
        return new Part(name, shape, slot, Map.of(), !(shape instanceof Plane), false);
    }

    /**
     * A box part from corners in recipe steps, with any error about the box naming the part.
     *
     * @param name The part's name.
     * @param from The near corner, in steps.
     * @param to The far corner, in steps.
     * @param slot The material slot.
     * @return The part.
     * @throws GridException If the box is bad, naming the part.
     */
    public static Part box(
            @NonNull String name, int @NonNull [] from, int @NonNull [] to, @NonNull String slot) {
        try {
            return of(name, Box.steps(from[0], from[1], from[2], to[0], to[1], to[2]), slot);
        } catch (GridException e) {
            throw e.inPart(name);
        }
    }

    /**
     * The slot a face of this part is drawn in.
     *
     * @param face The way the face faces.
     * @return Its slot.
     */
    public String slotOf(@NonNull Face face) {
        return faceSlots.getOrDefault(face, slot);
    }

    /**
     * A copy of this part, placed by a transform and renamed. Face slots follow their faces.
     *
     * @param transform The placement.
     * @param copyName The copy's name.
     * @return The copy.
     */
    public Part transformed(@NonNull Transform transform, @NonNull String copyName) {
        final Map<Face, String> turned = new EnumMap<>(Face.class);
        faceSlots.forEach((face, faceSlot) -> turned.put(transform.face(face), faceSlot));
        final Primitive placed;
        try {
            placed = shape.transformed(transform);
        } catch (GridException e) {
            throw e.inPart(copyName);
        }
        return new Part(copyName, placed, slot, turned, hides, uvFromPart, uvMeters);
    }
}
