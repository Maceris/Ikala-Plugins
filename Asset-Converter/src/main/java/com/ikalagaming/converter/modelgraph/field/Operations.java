package com.ikalagaming.converter.modelgraph.field;

import com.ikalagaming.converter.noise.Noise;

import lombok.NonNull;

import java.util.List;
import java.util.function.ToIntFunction;

/**
 * What fields are combined and changed with. Each keeps its result a bound on the distance: smooth
 * blends and moves, turns, mirrors and repeats do so by their nature, a scale by multiplying by its
 * smallest factor, and a bend, twist, taper or displacement, which stretch space, by dividing by
 * how much they can stretch it ({@link Warped#stretch}).
 */
public final class Operations {
    /** How fast the noise kernel changes, at most, per unit of its input: measured, with room. */
    static final double NOISE_SLOPE = 3.0;

    /**
     * How far past its box a warped field stays a bound, in meters: meshing reads a field a little
     * past its box, by at most a sample spacing.
     */
    public static final double READ_MARGIN = 0.02;

    /** Steps each edge of a bent box is followed round its arc to find the bent box. */
    private static final int BEND_STEPS = 32;

    /** Not made. */
    private Operations() {}

    /** How fields are combined. */
    public enum Blend {
        /** Inside either. */
        UNION,
        /** Inside the first and not the second. */
        SUBTRACT,
        /** Inside both. */
        INTERSECT
    }

    /**
     * Two fields blended, with a rounded seam where they meet as wide as the blend radius, 0 for a
     * sharp one. The slot is the one of whichever shape decides the distance there.
     *
     * @param blend How they are combined.
     * @param first The first field.
     * @param second The second.
     * @param radius The blend radius, 0 or more.
     */
    public record Combined(
            @NonNull Blend blend, @NonNull Sdf first, @NonNull Sdf second, double radius)
            implements Sdf {
        /**
         * Check the radius.
         *
         * @param blend How they are combined.
         * @param first The first field.
         * @param second The second.
         * @param radius The blend radius.
         */
        public Combined {
            if (radius < 0 || Double.isInfinite(radius)) {
                throw new IllegalArgumentException("A blend radius is 0 or more, not " + radius);
            }
        }

        @Override
        public double distance(double x, double y, double z) {
            final double a = first.distance(x, y, z);
            final double b = second.distance(x, y, z);
            return switch (blend) {
                case UNION -> smoothMin(a, b, radius);
                case SUBTRACT -> -smoothMin(-a, b, radius);
                case INTERSECT -> -smoothMin(-a, -b, radius);
            };
        }

        @Override
        public String slot(double x, double y, double z) {
            final double a = first.distance(x, y, z);
            final double b = second.distance(x, y, z);
            final boolean firstDecides =
                    switch (blend) {
                        case UNION -> a <= b;
                        case SUBTRACT -> a >= -b;
                        case INTERSECT -> a >= b;
                    };
            return firstDecides ? first.slot(x, y, z) : second.slot(x, y, z);
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            // A smooth minimum is at most a quarter of the radius below the sharp one
            return switch (blend) {
                case UNION -> {
                    final double each = amount + radius / 4;
                    yield first.within(each).union(second.within(each));
                }
                case SUBTRACT -> first.within(amount);
                case INTERSECT -> first.within(amount).intersect(second.within(amount));
            };
        }
    }

    /**
     * The polynomial smooth minimum, which changes no faster than its inputs do.
     *
     * @param a One value.
     * @param b The other.
     * @param k The blend radius; 0 for the plain minimum.
     * @return The blended minimum.
     */
    static double smoothMin(double a, double b, double k) {
        if (k <= 0) {
            return Math.min(a, b);
        }
        final double h = Math.max(k - Math.abs(a - b), 0) / k;
        return Math.min(a, b) - h * h * k / 4;
    }

    /**
     * A field moved, turned and scaled: it is read at the point taken back through the change.
     *
     * @param field The field.
     * @param matrix The change's 3x3 part, row by row, taking the field's space to the result's.
     * @param offset Where the field's origin goes.
     */
    public record Placed(double @NonNull [] matrix, double @NonNull [] offset, @NonNull Sdf field)
            implements Sdf {
        /**
         * Check the change keeps distances, as moves and turns do.
         *
         * @param matrix The 3x3 part.
         * @param offset The move.
         * @param field The field.
         */
        public Placed {
            if (matrix.length != 9 || offset.length != 3) {
                throw new IllegalArgumentException("A placement is a 3x3 matrix and a move");
            }
            matrix = matrix.clone();
            offset = offset.clone();
        }

        /**
         * A field moved.
         *
         * @param field The field.
         * @param by The move, x, y, z.
         * @return The moved field.
         */
        public static Placed moved(@NonNull Sdf field, double @NonNull [] by) {
            Primitives.checkPoint(by);
            return new Placed(new double[] {1, 0, 0, 0, 1, 0, 0, 0, 1}, by, field);
        }

        /**
         * A field turned about a point, about x, then y, then z.
         *
         * @param field The field.
         * @param degrees The turn about each axis.
         * @param about The point it turns about.
         * @return The turned field.
         */
        public static Placed turned(
                @NonNull Sdf field, double @NonNull [] degrees, double @NonNull [] about) {
            Primitives.checkPoint(degrees);
            Primitives.checkPoint(about);
            final double[] m = rotation(degrees);
            // p' = M (p - about) + about
            final double[] offset = new double[3];
            for (int row = 0; row < 3; ++row) {
                offset[row] =
                        about[row]
                                - (m[row * 3] * about[0]
                                        + m[row * 3 + 1] * about[1]
                                        + m[row * 3 + 2] * about[2]);
            }
            return new Placed(m, offset, field);
        }

        @Override
        public double distance(double x, double y, double z) {
            final double[] p = back(x, y, z);
            return field.distance(p[0], p[1], p[2]);
        }

        @Override
        public String slot(double x, double y, double z) {
            final double[] p = back(x, y, z);
            return field.slot(p[0], p[1], p[2]);
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            final Aabb inner = field.within(amount);
            if (inner.isEmpty()) {
                return inner;
            }
            final double[][] corners = new double[8][];
            for (int i = 0; i < 8; ++i) {
                final double[] c = inner.corner(i);
                corners[i] =
                        new double[] {
                            matrix[0] * c[0] + matrix[1] * c[1] + matrix[2] * c[2] + offset[0],
                            matrix[3] * c[0] + matrix[4] * c[1] + matrix[5] * c[2] + offset[1],
                            matrix[6] * c[0] + matrix[7] * c[1] + matrix[8] * c[2] + offset[2]
                        };
            }
            return Aabb.of(corners);
        }

        /**
         * Take a point back into the field's space; the matrix is a rotation, so its inverse is its
         * transpose.
         *
         * @param x The point's x.
         * @param y Its y.
         * @param z Its z.
         * @return The point in the field's space.
         */
        private double[] back(double x, double y, double z) {
            final double dx = x - offset[0];
            final double dy = y - offset[1];
            final double dz = z - offset[2];
            return new double[] {
                matrix[0] * dx + matrix[3] * dy + matrix[6] * dz,
                matrix[1] * dx + matrix[4] * dy + matrix[7] * dz,
                matrix[2] * dx + matrix[5] * dy + matrix[8] * dz
            };
        }
    }

    /**
     * A rotation matrix turning about x, then y, then z, row by row.
     *
     * @param degrees The turn about each axis.
     * @return The matrix.
     */
    static double[] rotation(double[] degrees) {
        final double cx = Math.cos(Math.toRadians(degrees[0]));
        final double sx = Math.sin(Math.toRadians(degrees[0]));
        final double cy = Math.cos(Math.toRadians(degrees[1]));
        final double sy = Math.sin(Math.toRadians(degrees[1]));
        final double cz = Math.cos(Math.toRadians(degrees[2]));
        final double sz = Math.sin(Math.toRadians(degrees[2]));
        // Rz * Ry * Rx
        return new double[] {
            cz * cy,
            cz * sy * sx - sz * cx,
            cz * sy * cx + sz * sx,
            sz * cy,
            sz * sy * sx + cz * cx,
            sz * sy * cx - cz * sx,
            -sy,
            cy * sx,
            cy * cx
        };
    }

    /**
     * A field scaled about a point, by a factor along each axis. Read at the point scaled back and
     * multiplied by the smallest factor, it changes no faster than the field did.
     *
     * @param field The field.
     * @param factors The factor along each axis, above 0.
     * @param about The point that stays put.
     */
    public record Scaled(@NonNull Sdf field, double @NonNull [] factors, double @NonNull [] about)
            implements Sdf {
        /**
         * Check the factors.
         *
         * @param field The field.
         * @param factors The factors.
         * @param about The point.
         */
        public Scaled {
            Primitives.checkPoint(factors);
            Primitives.checkPoint(about);
            for (double factor : factors) {
                if (factor <= 0) {
                    throw new IllegalArgumentException("A scale is above 0, not " + factor);
                }
            }
            factors = factors.clone();
            about = about.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            final double smallest = Math.min(factors[0], Math.min(factors[1], factors[2]));
            return field.distance(backX(x), backY(y), backZ(z)) * smallest;
        }

        @Override
        public String slot(double x, double y, double z) {
            return field.slot(backX(x), backY(y), backZ(z));
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            final double smallest = Math.min(factors[0], Math.min(factors[1], factors[2]));
            final Aabb inner = field.within(amount / smallest);
            if (inner.isEmpty()) {
                return inner;
            }
            final double[] low = new double[3];
            final double[] high = new double[3];
            for (int axis = 0; axis < 3; ++axis) {
                low[axis] = about[axis] + (inner.min(axis) - about[axis]) * factors[axis];
                high[axis] = about[axis] + (inner.max(axis) - about[axis]) * factors[axis];
            }
            return new Aabb(low, high);
        }

        private double backX(double x) {
            return about[0] + (x - about[0]) / factors[0];
        }

        private double backY(double y) {
            return about[1] + (y - about[1]) / factors[1];
        }

        private double backZ(double z) {
            return about[2] + (z - about[2]) / factors[2];
        }
    }

    /**
     * A field mirrored across planes through a point: what is on the low side of each mirrored axis
     * is thrown away, and the high side is copied over, as a left side copied to the right.
     *
     * @param field The field.
     * @param axes Whether each axis is mirrored.
     * @param about The point the planes pass through.
     */
    public record Mirrored(@NonNull Sdf field, boolean @NonNull [] axes, double @NonNull [] about)
            implements Sdf {
        /**
         * Check the axes.
         *
         * @param field The field.
         * @param axes The axes.
         * @param about The point.
         */
        public Mirrored {
            if (axes.length != 3) {
                throw new IllegalArgumentException("A mirror says yes or no for three axes");
            }
            Primitives.checkPoint(about);
            axes = axes.clone();
            about = about.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            return field.distance(fold(x, 0), fold(y, 1), fold(z, 2));
        }

        @Override
        public String slot(double x, double y, double z) {
            return field.slot(fold(x, 0), fold(y, 1), fold(z, 2));
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            final Aabb inner = field.within(amount);
            if (inner.isEmpty()) {
                return inner;
            }
            final double[] low = new double[3];
            final double[] high = new double[3];
            for (int axis = 0; axis < 3; ++axis) {
                if (axes[axis]) {
                    final double reach =
                            Math.max(
                                    Math.abs(inner.min(axis) - about[axis]),
                                    Math.abs(inner.max(axis) - about[axis]));
                    low[axis] = about[axis] - reach;
                    high[axis] = about[axis] + reach;
                } else {
                    low[axis] = inner.min(axis);
                    high[axis] = inner.max(axis);
                }
            }
            return new Aabb(low, high);
        }

        private double fold(double value, int axis) {
            return axes[axis] ? about[axis] + Math.abs(value - about[axis]) : value;
        }
    }

    /**
     * Copies of a field in a row, each a step from the one before. The slot is the nearest copy's.
     *
     * @param field The field.
     * @param count How many, counting the first.
     * @param step The move from one to the next.
     */
    public record Repeated(@NonNull Sdf field, int count, double @NonNull [] step) implements Sdf {
        /**
         * Check the count.
         *
         * @param field The field.
         * @param count The count.
         * @param step The step.
         */
        public Repeated {
            if (count < 1) {
                throw new IllegalArgumentException("A repeat makes 1 copy or more, not " + count);
            }
            Primitives.checkPoint(step);
            step = step.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < count; ++i) {
                best =
                        Math.min(
                                best,
                                field.distance(x - step[0] * i, y - step[1] * i, z - step[2] * i));
            }
            return best;
        }

        @Override
        public String slot(double x, double y, double z) {
            double best = Double.POSITIVE_INFINITY;
            int nearest = 0;
            for (int i = 0; i < count; ++i) {
                final double d = field.distance(x - step[0] * i, y - step[1] * i, z - step[2] * i);
                if (d < best) {
                    best = d;
                    nearest = i;
                }
            }
            return field.slot(x - step[0] * nearest, y - step[1] * nearest, z - step[2] * nearest);
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            final Aabb inner = field.within(amount);
            if (inner.isEmpty()) {
                return inner;
            }
            final double[] last = {
                step[0] * (count - 1), step[1] * (count - 1), step[2] * (count - 1)
            };
            return inner.union(
                    new Aabb(
                            new double[] {
                                inner.min(0) + last[0],
                                inner.min(1) + last[1],
                                inner.min(2) + last[2]
                            },
                            new double[] {
                                inner.max(0) + last[0],
                                inner.max(1) + last[1],
                                inner.max(2) + last[2]
                            }));
        }
    }

    /** How a warp moves space: bend, twist or taper. */
    public enum Warp {
        /** Curls a shape along its length toward a side. */
        BEND,
        /** Turns a shape's cross sections about its length, more the further along. */
        TWIST,
        /** Narrows or widens a shape's cross sections along its length. */
        TAPER
    }

    /**
     * A field bent, twisted or tapered along an axis through a point. These stretch space, so the
     * result is divided by the most they stretch it within the field's box ({@link #stretch}),
     * which keeps it a bound there; far outside the box it may not be one, and meshing only reads a
     * field inside its box.
     *
     * @param warp Which warp.
     * @param field The field.
     * @param axis The axis along the shape's length: 0, 1 or 2.
     * @param toward For a bend, the axis it curls toward; else unused.
     * @param about The point the axis passes through.
     * @param rate For a bend or twist, degrees per meter along the axis; for a taper, the scale at
     *     {@code end}.
     * @param start For a taper, where along the axis the scale is 1.
     * @param end For a taper, where along the axis the scale is {@code rate}.
     * @param stretch The most the warp stretches space within the field's box, 1 or more.
     */
    public record Warped(
            @NonNull Warp warp,
            @NonNull Sdf field,
            int axis,
            int toward,
            double @NonNull [] about,
            double rate,
            double start,
            double end,
            double stretch)
            implements Sdf {
        /**
         * A bend: the shape's length along the axis curls toward another axis, by some degrees a
         * meter from the point.
         *
         * @param field The field.
         * @param axis The length axis.
         * @param toward The axis it curls toward.
         * @param about Where the bend starts.
         * @param degreesPerMeter How fast it curls; negative curls the other way.
         * @return The bent field.
         */
        public static Warped bend(
                @NonNull Sdf field,
                int axis,
                int toward,
                double @NonNull [] about,
                double degreesPerMeter) {
            checkAxes(axis, toward);
            Primitives.checkPoint(about);
            if (!Double.isFinite(degreesPerMeter)) {
                throw new IllegalArgumentException("A bend's rate is a number");
            }
            final double k = Math.abs(Math.toRadians(degreesPerMeter));
            final Aabb inner = field.bounds();
            double stretch = 1;
            if (k > 0 && !inner.isEmpty()) {
                final double radius = 1 / k;
                final double inward =
                        degreesPerMeter > 0
                                ? inner.max(toward) - about[toward]
                                : about[toward] - inner.min(toward);
                if (inward + READ_MARGIN >= radius) {
                    throw new IllegalArgumentException(
                            "A bend this tight curls round a center the shape reaches past;"
                                    + " its radius is "
                                    + radius
                                    + " m");
                }
                if (k * (inner.max(axis) - about[axis]) >= Math.PI) {
                    throw new IllegalArgumentException("A bend turns less than half a turn");
                }
                // Along the arc, space nearer the center is stretched by the radius over the
                // distance from the center
                stretch = Math.max(1, radius / (radius - Math.max(inward, 0) - READ_MARGIN));
            }
            return new Warped(
                    Warp.BEND, field, axis, toward, about.clone(), degreesPerMeter, 0, 0, stretch);
        }

        /**
         * Where a bend takes a point of the straight shape, relative to the bend's start.
         *
         * @param p The point, changed in place.
         */
        private void bendForward(double[] p) {
            final double l = p[axis];
            final double k = Math.toRadians(rate);
            if (l <= 0 || k == 0) {
                return;
            }
            final double sign = Math.signum(k);
            final double radius = 1 / Math.abs(k);
            // Nothing is bent from past the center, nor from further round than half a turn
            final double fromCenter = Math.max(radius - p[toward] * sign, 0);
            final double angle = Math.min(Math.abs(k) * l, Math.PI);
            p[axis] = fromCenter * Math.sin(angle);
            p[toward] = sign * (radius - fromCenter * Math.cos(angle));
        }

        /**
         * A twist about the axis, by some degrees a meter from the point.
         *
         * @param field The field.
         * @param axis The axis.
         * @param about A point on it.
         * @param degreesPerMeter How fast it turns.
         * @return The twisted field.
         */
        public static Warped twist(
                @NonNull Sdf field, int axis, double @NonNull [] about, double degreesPerMeter) {
            checkAxes(axis, (axis + 1) % 3);
            Primitives.checkPoint(about);
            final double k = Math.toRadians(degreesPerMeter);
            // The twisted box is square about the axis, its corners further out by a root of 2
            final double r = (reach(field.bounds(), about, axis) + READ_MARGIN) * Math.sqrt(2);
            // A move around the axis slides along the turn as well, so the most is the larger
            // singular value of that shear
            final double shear = Math.abs(k) * r;
            return new Warped(
                    Warp.TWIST,
                    field,
                    axis,
                    axis,
                    about.clone(),
                    degreesPerMeter,
                    0,
                    0,
                    (shear + Math.sqrt(shear * shear + 4)) / 2);
        }

        /**
         * A taper: cross sections across the axis are scaled from 1 at the start to a factor at the
         * end, and held at those beyond them.
         *
         * @param field The field.
         * @param axis The axis.
         * @param about A point on it.
         * @param start Where along the axis the scale is 1.
         * @param end Where it is the factor.
         * @param factor The scale at the end, above 0.
         * @return The tapered field.
         */
        public static Warped taper(
                @NonNull Sdf field,
                int axis,
                double @NonNull [] about,
                double start,
                double end,
                double factor) {
            checkAxes(axis, (axis + 1) % 3);
            Primitives.checkPoint(about);
            if (factor <= 0 || !Double.isFinite(start) || !Double.isFinite(end) || start == end) {
                throw new IllegalArgumentException(
                        "A taper has a scale above 0 and a start apart from its end");
            }
            final double small = Math.min(1, factor);
            final double slope = Math.abs(factor - 1) / Math.abs(end - start);
            // The field is read at the cross section divided by the scale: across, that stretches
            // by 1 / scale; along, a point r off the axis moves r * slope / scale^2 a meter
            final double r =
                    (reach(field.bounds(), about, axis) * Math.max(1, factor) + READ_MARGIN)
                            * Math.sqrt(2);
            final double across = 1 / small;
            final double along = 1 + r * slope / (small * small);
            return new Warped(
                    Warp.TAPER,
                    field,
                    axis,
                    axis,
                    about.clone(),
                    factor,
                    start,
                    end,
                    Math.sqrt(2 * across * across + along * along));
        }

        @Override
        public double distance(double x, double y, double z) {
            final double[] p = back(x, y, z);
            return field.distance(p[0], p[1], p[2]) / stretch;
        }

        @Override
        public String slot(double x, double y, double z) {
            final double[] p = back(x, y, z);
            return field.slot(p[0], p[1], p[2]);
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            final Aabb inner = field.within(amount * stretch);
            if (inner.isEmpty()) {
                return inner;
            }
            return switch (warp) {
                    // Every point turns about the start, so stays as far from it
                case BEND -> {
                    // Follow each edge along the axis round its arc
                    final List<double[]> points = new java.util.ArrayList<>();
                    double furthest = 0;
                    for (int corner = 0; corner < 8; ++corner) {
                        final double[] c = inner.corner(corner);
                        for (int step = 0; step <= BEND_STEPS; ++step) {
                            final double[] p = {c[0] - about[0], c[1] - about[1], c[2] - about[2]};
                            final double from = inner.min(axis) - about[axis];
                            final double to = inner.max(axis) - about[axis];
                            p[axis] = from + (to - from) * step / BEND_STEPS;
                            furthest = Math.max(furthest, Primitives.length(p[0], p[1], p[2]));
                            bendForward(p);
                            points.add(
                                    new double[] {
                                        p[0] + about[0], p[1] + about[1], p[2] + about[2]
                                    });
                        }
                    }
                    // Between steps an arc bulges out by at most this much
                    final double bulge = furthest * (1 - Math.cos(Math.PI / BEND_STEPS / 2)) + 1e-9;
                    yield Aabb.of(points.toArray(double[][]::new)).grow(bulge);
                }
                case TWIST -> {
                    final double r = reach(inner, about, axis);
                    final double[] low = new double[3];
                    final double[] high = new double[3];
                    for (int i = 0; i < 3; ++i) {
                        low[i] = i == axis ? inner.min(i) : about[i] - r;
                        high[i] = i == axis ? inner.max(i) : about[i] + r;
                    }
                    yield new Aabb(low, high);
                }
                case TAPER -> {
                    final double grow = Math.max(1, rate);
                    final double[] low = new double[3];
                    final double[] high = new double[3];
                    for (int i = 0; i < 3; ++i) {
                        if (i == axis) {
                            low[i] = inner.min(i);
                            high[i] = inner.max(i);
                        } else {
                            low[i] = about[i] + Math.min(inner.min(i) - about[i], 0) * grow;
                            high[i] = about[i] + Math.max(inner.max(i) - about[i], 0) * grow;
                        }
                    }
                    yield new Aabb(low, high);
                }
            };
        }

        /**
         * Take a point back to where the warp brought it from.
         *
         * @param x The point's x.
         * @param y Its y.
         * @param z Its z.
         * @return The point in the field's space.
         */
        private double[] back(double x, double y, double z) {
            final double[] p = {x - about[0], y - about[1], z - about[2]};
            final double along = p[axis];
            switch (warp) {
                case BEND -> {
                    // Past the start, a point's angle round the bend's center gives how far along
                    // the straight shape it was, and its distance from the center how far across
                    final double k = Math.toRadians(rate);
                    if (along > 0 && k != 0) {
                        final double sign = Math.signum(k);
                        final double radius = 1 / Math.abs(k);
                        final double across = radius - p[toward] * sign;
                        final double angle = Math.atan2(along, across);
                        if (angle > 0) {
                            p[axis] = angle * radius;
                            p[toward] = sign * (radius - Math.hypot(along, across));
                        }
                    }
                }
                case TWIST -> {
                    final int u = (axis + 1) % 3;
                    final int v = (axis + 2) % 3;
                    final double angle = -Math.toRadians(rate) * along;
                    final double c = Math.cos(angle);
                    final double s = Math.sin(angle);
                    final double a = p[u];
                    final double b = p[v];
                    p[u] = c * a - s * b;
                    p[v] = s * a + c * b;
                }
                case TAPER -> {
                    final double t =
                            Math.clamp((along + about[axis] - start) / (end - start), 0.0, 1.0);
                    final double scale = 1 + (rate - 1) * t;
                    for (int i = 0; i < 3; ++i) {
                        if (i != axis) {
                            p[i] /= scale;
                        }
                    }
                }
            }
            return new double[] {p[0] + about[0], p[1] + about[1], p[2] + about[2]};
        }
    }

    /**
     * Check two axes are axes and differ.
     *
     * @param axis One.
     * @param other The other.
     */
    private static void checkAxes(int axis, int other) {
        if (axis < 0 || axis > 2 || other < 0 || other > 2 || axis == other) {
            throw new IllegalArgumentException("A warp's axes are two different ones of x, y, z");
        }
    }

    /**
     * The furthest a box's corner is from a point, or from a line along an axis through it.
     *
     * @param box The box.
     * @param about The point.
     * @param axis The line's axis, or -1 for the point itself.
     * @return The distance.
     */
    static double reach(Aabb box, double[] about, int axis) {
        if (box.isEmpty()) {
            return 0;
        }
        double furthest = 0;
        for (int i = 0; i < 8; ++i) {
            final double[] c = box.corner(i);
            double sum = 0;
            for (int a = 0; a < 3; ++a) {
                if (a != axis) {
                    sum += (c[a] - about[a]) * (c[a] - about[a]);
                }
            }
            furthest = Math.max(furthest, Math.sqrt(sum));
        }
        return furthest;
    }

    /**
     * A field with noise added to its surface, pushing it out and in by up to an amount, at a size.
     * The noise is the shared kernel's gradient noise; the result is divided by how fast it can
     * change, so it stays a bound.
     *
     * @param field The field.
     * @param amount How far the surface moves at most, in meters.
     * @param size The size of the noise's bumps, in meters.
     * @param octaves Layers of finer noise, 1 or more.
     * @param seed The noise's seed.
     */
    public record Displaced(@NonNull Sdf field, double amount, double size, int octaves, long seed)
            implements Sdf {
        /**
         * Check the settings.
         *
         * @param field The field.
         * @param amount The amount.
         * @param size The size.
         * @param octaves The octaves.
         * @param seed The seed.
         */
        public Displaced {
            if (amount < 0 || size <= 0 || Double.isInfinite(amount + size)) {
                throw new IllegalArgumentException(
                        "Displacement has an amount of 0 or more and a size above 0");
            }
            if (octaves < 1 || octaves > 8) {
                throw new IllegalArgumentException(
                        "Displacement has 1 to 8 octaves, not " + octaves);
            }
        }

        /**
         * The most the result can change a meter before it is divided down: the field's 1 and the
         * noise's slope, which is twice the kernel's (it runs -1 to 1) at each octave's size.
         *
         * @return The factor.
         */
        double stretch() {
            // Octaves of persistence 1/2 at twice the frequency each add the same slope again,
            // averaged over their total weight
            double slope = 0;
            double weight = 0;
            double amplitude = 1;
            for (int octave = 0; octave < octaves; ++octave) {
                slope += amplitude * (1L << octave);
                weight += amplitude;
                amplitude /= 2;
            }
            return 1 + amount * 2 * NOISE_SLOPE * slope / weight / size;
        }

        @Override
        public double distance(double x, double y, double z) {
            final double noise =
                    Noise.fractal(
                            Noise.Kind.GRADIENT, x / size, y / size, z / size, octaves, 0.5f, seed);
            return (field.distance(x, y, z) + amount * (2 * noise - 1)) / stretch();
        }

        @Override
        public String slot(double x, double y, double z) {
            return field.slot(x, y, z);
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double reach) {
            return field.within(reach * stretch() + amount);
        }
    }

    /**
     * A field whose slots are picked by a formula of the place: a number from 1 picks that slot of
     * the model's, and 0 keeps the field's own.
     *
     * @param field The field.
     * @param pick The formula, from a point to a slot number.
     * @param slots The model's slots.
     */
    public record Painted(
            @NonNull Sdf field, @NonNull ToIntFunction<double[]> pick, @NonNull List<String> slots)
            implements Sdf {
        @Override
        public double distance(double x, double y, double z) {
            return field.distance(x, y, z);
        }

        @Override
        public String slot(double x, double y, double z) {
            final int number = pick.applyAsInt(new double[] {x, y, z});
            if (number < 0 || number > slots.size()) {
                throw new IllegalArgumentException(
                        "paint gave "
                                + number
                                + ", not 0 or a slot's number from 1 to "
                                + slots.size());
            }
            return number == 0 ? field.slot(x, y, z) : slots.get(number - 1);
        }

        @Override
        public Aabb bounds() {
            return within(0);
        }

        @Override
        public Aabb within(double amount) {
            return field.within(amount);
        }
    }
}
