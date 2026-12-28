package com.ikalagaming.converter.modelgraph.field;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The shapes fields are built from, in meters, each with one slot. Sphere, rounded box, capsule and
 * sweep give the exact distance; an ellipsoid gives a bound on it. A sweep is a tube along a smooth
 * curve, which toes, claws, legs, tails and horns are made of; a cone, straight or curled into a
 * hook, is a sweep tapering to a point.
 */
public final class Primitives {
    /** Pieces each span of a sweep's curve is cut into. */
    static final int PIECES_PER_SPAN = 8;

    /** Pieces a curled cone's arc is cut into. */
    static final int PIECES_PER_HOOK = 16;

    /** Not made. */
    private Primitives() {}

    /**
     * A ball.
     *
     * @param center Its middle, x, y, z.
     * @param radius Its radius.
     * @param slot Its slot.
     */
    public record Sphere(double @NonNull [] center, double radius, @NonNull String slot)
            implements Sdf {
        /**
         * Check the radius.
         *
         * @param center Its middle.
         * @param radius Its radius.
         * @param slot Its slot.
         */
        public Sphere {
            checkPoint(center);
            if (radius <= 0) {
                throw new IllegalArgumentException("A sphere's radius is above 0, not " + radius);
            }
            center = center.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            return length(x - center[0], y - center[1], z - center[2]) - radius;
        }

        @Override
        public String slot(double x, double y, double z) {
            return slot;
        }

        @Override
        public Aabb bounds() {
            return Aabb.around(center[0], center[1], center[2], radius);
        }
    }

    /**
     * A ball stretched along the axes. Its distance is a bound: the true distance is never less.
     *
     * @param center Its middle, x, y, z.
     * @param radii Its radius along each axis.
     * @param slot Its slot.
     */
    public record Ellipsoid(
            double @NonNull [] center, double @NonNull [] radii, @NonNull String slot)
            implements Sdf {
        /**
         * Check the radii.
         *
         * @param center Its middle.
         * @param radii Its radii.
         * @param slot Its slot.
         */
        public Ellipsoid {
            checkPoint(center);
            checkPoint(radii);
            for (double radius : radii) {
                if (radius <= 0) {
                    throw new IllegalArgumentException(
                            "An ellipsoid's radii are above 0, not " + radius);
                }
            }
            center = center.clone();
            radii = radii.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            // (|p / r| - 1) changes by at most 1 / min(r) a meter, so times min(r) it is a bound
            final double smallest = Math.min(radii[0], Math.min(radii[1], radii[2]));
            final double stretched =
                    length(
                            (x - center[0]) / radii[0],
                            (y - center[1]) / radii[1],
                            (z - center[2]) / radii[2]);
            return (stretched - 1) * smallest;
        }

        @Override
        public String slot(double x, double y, double z) {
            return slot;
        }

        @Override
        public Aabb bounds() {
            return new Aabb(
                    new double[] {center[0] - radii[0], center[1] - radii[1], center[2] - radii[2]},
                    new double[] {
                        center[0] + radii[0], center[1] + radii[1], center[2] + radii[2]
                    });
        }

        @Override
        public Aabb within(double amount) {
            // Where the field is the same is an ellipsoid too, each radius longer by the same part
            final double smallest = Math.min(radii[0], Math.min(radii[1], radii[2]));
            final double by = 1 + amount / smallest;
            return new Ellipsoid(
                            center,
                            new double[] {radii[0] * by, radii[1] * by, radii[2] * by},
                            slot)
                    .bounds();
        }
    }

    /**
     * A box with its edges and corners rounded.
     *
     * @param center Its middle, x, y, z.
     * @param size Its full size along each axis.
     * @param round The radius its edges are rounded to, at most half its smallest size.
     * @param slot Its slot.
     */
    public record RoundedBox(
            double @NonNull [] center, double @NonNull [] size, double round, @NonNull String slot)
            implements Sdf {
        /**
         * Check the sizes.
         *
         * @param center Its middle.
         * @param size Its size.
         * @param round Its rounding.
         * @param slot Its slot.
         */
        public RoundedBox {
            checkPoint(center);
            checkPoint(size);
            for (double side : size) {
                if (side <= 0) {
                    throw new IllegalArgumentException("A box's size is above 0, not " + side);
                }
            }
            final double smallest = Math.min(size[0], Math.min(size[1], size[2]));
            if (round < 0 || round > smallest / 2) {
                throw new IllegalArgumentException(
                        "A box's rounding is 0 to half its smallest side, "
                                + smallest / 2
                                + ", not "
                                + round);
            }
            center = center.clone();
            size = size.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            final double qx = Math.abs(x - center[0]) - (size[0] / 2 - round);
            final double qy = Math.abs(y - center[1]) - (size[1] / 2 - round);
            final double qz = Math.abs(z - center[2]) - (size[2] / 2 - round);
            final double outside = length(Math.max(qx, 0), Math.max(qy, 0), Math.max(qz, 0));
            return outside + Math.min(Math.max(qx, Math.max(qy, qz)), 0) - round;
        }

        @Override
        public String slot(double x, double y, double z) {
            return slot;
        }

        @Override
        public Aabb bounds() {
            return new Aabb(
                    new double[] {
                        center[0] - size[0] / 2, center[1] - size[1] / 2, center[2] - size[2] / 2
                    },
                    new double[] {
                        center[0] + size[0] / 2, center[1] + size[1] / 2, center[2] + size[2] / 2
                    });
        }
    }

    /**
     * A segment with a radius at each end, the hull of a ball at each: a capsule when the radii
     * match, a tapered capsule when they don't. When one ball holds the other, it is that ball.
     *
     * @param from One end, x, y, z.
     * @param to The other end.
     * @param fromRadius The radius at the first end, 0 or more.
     * @param toRadius The radius at the other.
     * @param slot Its slot.
     */
    public record Capsule(
            double @NonNull [] from,
            double @NonNull [] to,
            double fromRadius,
            double toRadius,
            @NonNull String slot)
            implements Sdf {
        /**
         * Check the radii.
         *
         * @param from One end.
         * @param to The other end.
         * @param fromRadius The first radius.
         * @param toRadius The other radius.
         * @param slot Its slot.
         */
        public Capsule {
            checkPoint(from);
            checkPoint(to);
            if (fromRadius < 0 || toRadius < 0 || fromRadius + toRadius <= 0) {
                throw new IllegalArgumentException(
                        "A capsule's radii are 0 or more, and not both 0: "
                                + fromRadius
                                + ", "
                                + toRadius);
            }
            from = from.clone();
            to = to.clone();
        }

        @Override
        public double distance(double x, double y, double z) {
            return roundCone(x, y, z, from, to, fromRadius, toRadius);
        }

        @Override
        public String slot(double x, double y, double z) {
            return slot;
        }

        @Override
        public Aabb bounds() {
            final double r = Math.max(fromRadius, toRadius);
            return Aabb.of(from, to).grow(r);
        }
    }

    /**
     * A tube along a curve: pieces of tapered capsule joined end to end, each with a box to skip it
     * by.
     *
     * @param points The curve's points, in order, x, y, z each.
     * @param radii The tube's radius at each point.
     * @param slot Its slot.
     */
    public record Sweep(
            @NonNull List<double[]> points, double @NonNull [] radii, @NonNull String slot)
            implements Sdf {
        /**
         * Check there is a piece.
         *
         * @param points The points.
         * @param radii The radii.
         * @param slot Its slot.
         */
        public Sweep {
            if (points.size() < 2 || points.size() != radii.length) {
                throw new IllegalArgumentException(
                        "A sweep has two points or more, each with a radius");
            }
            final List<double[]> copies = new ArrayList<>();
            for (double[] point : points) {
                checkPoint(point);
                copies.add(point.clone());
            }
            for (double radius : radii) {
                if (radius < 0) {
                    throw new IllegalArgumentException(
                            "A sweep's radii are 0 or more, not " + radius);
                }
            }
            points = List.copyOf(copies);
            radii = radii.clone();
        }

        /**
         * A tube through control points along a smooth curve (a Catmull-Rom spline), its radius
         * changing evenly from point to point.
         *
         * @param controls The points the curve passes through, two or more.
         * @param radii The radius at each.
         * @param slot Its slot.
         * @return The tube.
         */
        public static Sweep through(
                @NonNull List<double[]> controls, double @NonNull [] radii, @NonNull String slot) {
            if (controls.size() < 2 || controls.size() != radii.length) {
                throw new IllegalArgumentException(
                        "A sweep has two points or more, each with a radius");
            }
            final List<double[]> points = new ArrayList<>();
            final List<Double> sizes = new ArrayList<>();
            final int last = controls.size() - 1;
            for (int span = 0; span < last; ++span) {
                final double[] p0 = controls.get(Math.max(span - 1, 0));
                final double[] p1 = controls.get(span);
                final double[] p2 = controls.get(span + 1);
                final double[] p3 = controls.get(Math.min(span + 2, last));
                final int pieces = last == 1 ? 1 : PIECES_PER_SPAN;
                for (int i = 0; i < pieces; ++i) {
                    final double t = i / (double) pieces;
                    points.add(catmullRom(p0, p1, p2, p3, t));
                    sizes.add(radii[span] + (radii[span + 1] - radii[span]) * t);
                }
            }
            points.add(controls.get(last).clone());
            sizes.add(radii[last]);
            final double[] each = new double[sizes.size()];
            for (int i = 0; i < each.length; ++i) {
                each[i] = sizes.get(i);
            }
            return new Sweep(points, each, slot);
        }

        @Override
        public double distance(double x, double y, double z) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i + 1 < points.size(); ++i) {
                final double[] a = points.get(i);
                final double[] b = points.get(i + 1);
                final double r = Math.max(radii[i], radii[i + 1]);
                // A piece whose box, grown by its radius, is further than the best can't be nearer
                if (pieceBound(x, y, z, a, b) - r >= best) {
                    continue;
                }
                best = Math.min(best, roundCone(x, y, z, a, b, radii[i], radii[i + 1]));
            }
            return best;
        }

        @Override
        public String slot(double x, double y, double z) {
            return slot;
        }

        @Override
        public Aabb bounds() {
            Aabb box = Aabb.EMPTY;
            for (int i = 0; i < points.size(); ++i) {
                final double[] p = points.get(i);
                box = box.union(Aabb.around(p[0], p[1], p[2], radii[i]));
            }
            return box;
        }
    }

    /**
     * A pointed cone along a direction, curled along an arc toward a side when curl isn't 0: a
     * claw, a spike, a talon.
     *
     * @param base Where its wide end is.
     * @param direction Which way it points from there, any length.
     * @param length Its length along its middle.
     * @param baseRadius Its radius at the base.
     * @param tipRadius Its radius at the tip, small for a sharp point.
     * @param curl How far it turns from base to tip, in degrees.
     * @param toward Which way it curls; only its part across the direction counts.
     * @param slot Its slot.
     * @return The cone, as a sweep.
     */
    public static Sweep cone(
            double @NonNull [] base,
            double @NonNull [] direction,
            double length,
            double baseRadius,
            double tipRadius,
            double curl,
            double @NonNull [] toward,
            @NonNull String slot) {
        checkPoint(base);
        checkPoint(direction);
        checkPoint(toward);
        if (length <= 0) {
            throw new IllegalArgumentException("A cone's length is above 0, not " + length);
        }
        final double[] forward = normalized(direction, "A cone's direction");
        final double along = dot(toward, forward);
        final double[] side = {
            toward[0] - forward[0] * along,
            toward[1] - forward[1] * along,
            toward[2] - forward[2] * along
        };
        final boolean curled = curl != 0 && length(side[0], side[1], side[2]) > 1e-9;
        final double[] across = curled ? normalized(side, "A cone's curl") : new double[3];
        final int pieces = curled ? PIECES_PER_HOOK : 1;
        final double turn = Math.toRadians(curl);
        final List<double[]> points = new ArrayList<>();
        final double[] radii = new double[pieces + 1];
        for (int i = 0; i <= pieces; ++i) {
            final double t = i / (double) pieces;
            final double forwardBy;
            final double acrossBy;
            if (curled) {
                // An arc of the cone's length turning through the curl
                final double bend = length / turn;
                forwardBy = bend * Math.sin(turn * t);
                acrossBy = bend * (1 - Math.cos(turn * t));
            } else {
                forwardBy = length * t;
                acrossBy = 0;
            }
            points.add(
                    new double[] {
                        base[0] + forward[0] * forwardBy + across[0] * acrossBy,
                        base[1] + forward[1] * forwardBy + across[1] * acrossBy,
                        base[2] + forward[2] * forwardBy + across[2] * acrossBy
                    });
            radii[i] = baseRadius + (tipRadius - baseRadius) * t;
        }
        return new Sweep(points, radii, slot);
    }

    /**
     * A point on a Catmull-Rom spline.
     *
     * @param p0 The point before the span.
     * @param p1 The span's start.
     * @param p2 The span's end.
     * @param p3 The point after.
     * @param t How far along the span, 0 to 1.
     * @return The point.
     */
    static double[] catmullRom(double[] p0, double[] p1, double[] p2, double[] p3, double t) {
        final double t2 = t * t;
        final double t3 = t2 * t;
        final double[] out = new double[3];
        for (int i = 0; i < 3; ++i) {
            out[i] =
                    0.5
                            * (2 * p1[i]
                                    + (p2[i] - p0[i]) * t
                                    + (2 * p0[i] - 5 * p1[i] + 4 * p2[i] - p3[i]) * t2
                                    + (3 * p1[i] - p0[i] - 3 * p2[i] + p3[i]) * t3);
        }
        return out;
    }

    /**
     * The distance to a tapered capsule (Inigo Quilez's round cone), exact.
     *
     * @param x The point's x.
     * @param y The point's y.
     * @param z The point's z.
     * @param a One end.
     * @param b The other end.
     * @param ra The radius at a.
     * @param rb The radius at b.
     * @return The distance.
     */
    static double roundCone(
            double x, double y, double z, double[] a, double[] b, double ra, double rb) {
        final double bax = b[0] - a[0];
        final double bay = b[1] - a[1];
        final double baz = b[2] - a[2];
        final double l2 = bax * bax + bay * bay + baz * baz;
        final double rr = ra - rb;
        final double a2 = l2 - rr * rr;
        final double pax = x - a[0];
        final double pay = y - a[1];
        final double paz = z - a[2];
        if (a2 <= 1e-18) {
            // One ball holds the other, or the ends meet
            return Math.min(length(pax, pay, paz) - ra, length(x - b[0], y - b[1], z - b[2]) - rb);
        }
        final double il2 = 1.0 / l2;
        final double along = pax * bax + pay * bay + paz * baz;
        final double past = along - l2;
        final double cx = pax * l2 - bax * along;
        final double cy = pay * l2 - bay * along;
        final double cz = paz * l2 - baz * along;
        final double x2 = cx * cx + cy * cy + cz * cz;
        final double y2 = along * along * l2;
        final double z2 = past * past * l2;
        final double k = Math.signum(rr) * rr * rr * x2;
        if (Math.signum(past) * a2 * z2 > k) {
            return Math.sqrt(x2 + z2) * il2 - rb;
        }
        if (Math.signum(along) * a2 * y2 < k) {
            return Math.sqrt(x2 + y2) * il2 - ra;
        }
        return (Math.sqrt(x2 * a2 * il2) + along * rr) * il2 - ra;
    }

    /**
     * A bound on the distance from a point to a segment: the distance to the segment's box.
     *
     * @param x The point's x.
     * @param y The point's y.
     * @param z The point's z.
     * @param a One end.
     * @param b The other.
     * @return The distance to the box around them.
     */
    private static double pieceBound(double x, double y, double z, double[] a, double[] b) {
        final double dx = Math.max(0, Math.max(Math.min(a[0], b[0]) - x, x - Math.max(a[0], b[0])));
        final double dy = Math.max(0, Math.max(Math.min(a[1], b[1]) - y, y - Math.max(a[1], b[1])));
        final double dz = Math.max(0, Math.max(Math.min(a[2], b[2]) - z, z - Math.max(a[2], b[2])));
        return length(dx, dy, dz);
    }

    /**
     * A vector's length.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The length.
     */
    static double length(double x, double y, double z) {
        return Math.sqrt(x * x + y * y + z * z);
    }

    /**
     * Two vectors' dot product.
     *
     * @param a One.
     * @param b The other.
     * @return The product.
     */
    static double dot(double[] a, double[] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }

    /**
     * A vector scaled to length 1.
     *
     * @param v The vector.
     * @param what What it is, for errors.
     * @return The unit vector.
     */
    static double[] normalized(double[] v, String what) {
        final double length = length(v[0], v[1], v[2]);
        if (length <= 1e-12) {
            throw new IllegalArgumentException(what + " has no length");
        }
        return new double[] {v[0] / length, v[1] / length, v[2] / length};
    }

    /**
     * Check a point has three finite coordinates.
     *
     * @param point The point.
     */
    static void checkPoint(double[] point) {
        if (point == null || point.length != 3) {
            throw new IllegalArgumentException("A point has three coordinates");
        }
        for (double coordinate : point) {
            if (!Double.isFinite(coordinate)) {
                throw new IllegalArgumentException("A point's coordinates are finite numbers");
            }
        }
    }
}
