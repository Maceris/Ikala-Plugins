package com.ikalagaming.converter.modelgraph.grid;

import lombok.NonNull;

/** The shape a part is made of: a box, a plane, a grid of voxels or a smooth round shape. */
public sealed interface Primitive permits Box, Plane, VoxelGrid, Round {
    /**
     * The smallest box around the shape, in units, flat on an axis for a plane facing along it.
     *
     * @return The bounds.
     */
    Bounds bounds();

    /**
     * The same shape, placed by a transform. The original is not changed.
     *
     * @param transform The placement.
     * @return The placed shape.
     */
    Primitive transformed(@NonNull Transform transform);
}
