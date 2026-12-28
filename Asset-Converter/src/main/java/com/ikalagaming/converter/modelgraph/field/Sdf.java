package com.ikalagaming.converter.modelgraph.field;

/**
 * A signed distance field in meters: negative inside the shape, positive outside, 0 on its surface,
 * with a slot for each place on it. Every field the nodes make is a bound on the distance to its
 * surface: it changes by at most a meter per meter, so a box whose middle is further from the
 * surface than half the box's diagonal holds none of it, and meshing can skip it. Fields are
 * immutable, and safe to read from several threads.
 */
public interface Sdf {
    /**
     * The distance from a point to the surface, or a bound on it.
     *
     * @param x The point's x, in meters.
     * @param y The point's y.
     * @param z The point's z.
     * @return The distance, negative inside.
     */
    double distance(double x, double y, double z);

    /**
     * The slot of the surface near a point: that of the shape nearest it.
     *
     * @param x The point's x, in meters.
     * @param y The point's y.
     * @param z The point's z.
     * @return The slot's name, or empty for the model's first slot.
     */
    String slot(double x, double y, double z);

    /**
     * A box holding the whole surface; outside it the field is positive.
     *
     * @return The box.
     */
    Aabb bounds();

    /**
     * A box holding everywhere the field is at most some amount, which what combines and changes
     * fields grows its box by. As a field may be less than the distance to its surface, this can
     * reach further past {@link #bounds} than the amount. This one is for fields that are the
     * distance itself outside their box; others override it.
     *
     * @param amount The amount, in meters, 0 or more.
     * @return The box.
     */
    default Aabb within(double amount) {
        return bounds().grow(amount);
    }
}
