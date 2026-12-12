package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.Round;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.graphics.bake.Face;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the smooth round parts of a model. Round parts about the same axis and middle, with the
 * same side count and wall, are stacked into one column: layers that touch share their edge, so no
 * cap is drawn between them except the ring where their radii differ, whichever slots they are in,
 * and touching layers of one radius, slot and texture origin become one band. Sides are smoothly
 * shaded. Round parts neither hide other parts' faces nor are hidden by them.
 *
 * <p>Texture coordinates run around the sides in meters of their length, and along the axis in
 * meters as a box side's do, so a texture keeps its texel size; caps are textured like the box
 * faces they face as.
 */
final class RoundWriter {
    /** Exactly representable meters per unit. */
    private static final double METERS_PER_UNIT = 1.0 / Grid.UNITS_PER_METER;

    /** How close to a whole number a polygon coordinate is snapped onto it. */
    private static final double SNAP = 1e-12;

    /** Finds a slot's index by its name, for a part. */
    @FunctionalInterface
    interface SlotIndex {
        /**
         * The index of a slot.
         *
         * @param part The part naming it, for errors.
         * @param name The slot's name.
         * @return Its index.
         */
        int of(@NonNull Part part, @NonNull String name);
    }

    /**
     * One band of a column: a stretch along the axis of one radius and slot.
     *
     * @param from Its low end along the axis, in units.
     * @param to Its high end.
     * @param doubledRadius Twice the radius to the middle of its flat sides, in units.
     * @param slot Its slot index.
     * @param part Its part's index in the model.
     * @param origin Where its texture starts, in units.
     */
    private record Band(
            int from, int to, int doubledRadius, int slot, int part, @NonNull Vec origin) {}

    /**
     * What round parts stack in one column by.
     *
     * @param axis The axis.
     * @param centerU Twice the middle along the first axis across.
     * @param centerV Twice the middle along the second.
     * @param sides The side count.
     * @param wall The wall, or 0.
     */
    private record Column(int axis, int centerU, int centerV, int sides, int wall) {}

    /** The model's parts. */
    private final List<Part> parts;

    /** Each slot's triangles. */
    private final MeshBuffer[] buffers;

    /** Each part's triangle count. */
    private final int[] partTriangles;

    /** Finds slot indices. */
    private final SlotIndex slotIndex;

    /** Each slot's vertices that are off the grid by design. */
    private final BitSet[] freeVertices;

    /**
     * Set up writing.
     *
     * @param parts The model's parts.
     * @param buffers Each slot's triangles.
     * @param partTriangles Each part's triangle count, added to.
     * @param slotIndex Finds slot indices.
     * @param freeVertices Each slot's vertices off the grid by design, added to.
     */
    RoundWriter(
            @NonNull List<Part> parts,
            @NonNull MeshBuffer @NonNull [] buffers,
            int @NonNull [] partTriangles,
            @NonNull SlotIndex slotIndex,
            @NonNull BitSet @NonNull [] freeVertices) {
        this.parts = parts;
        this.buffers = buffers;
        this.partTriangles = partTriangles;
        this.slotIndex = slotIndex;
        this.freeVertices = freeVertices;
    }

    /** Write every column of round parts, in the order of their first parts. */
    void write() {
        final Map<Column, List<Band>> columns = new LinkedHashMap<>();
        for (int index = 0; index < parts.size(); ++index) {
            final Part part = parts.get(index);
            if (!(part.shape() instanceof Round round)) {
                continue;
            }
            final Column column =
                    new Column(
                            round.axis(),
                            round.doubledCenter(round.uAxis()),
                            round.doubledCenter(round.vAxis()),
                            round.sides(),
                            round.wall());
            final Face side = Face.of(round.uAxis(), 1);
            final int slot = slotIndex.of(part, part.slotOf(side));
            final Vec origin = part.uvFromPart() ? round.bounds().low() : Vec.ZERO;
            final List<Band> bands = columns.computeIfAbsent(column, k -> new ArrayList<>());
            for (Box layer : round.layers()) {
                bands.add(
                        new Band(
                                layer.from().get(round.axis()),
                                layer.to().get(round.axis()),
                                round.doubledRadius(layer),
                                slot,
                                index,
                                origin));
            }
        }
        for (Map.Entry<Column, List<Band>> column : columns.entrySet()) {
            writeColumn(column.getKey(), stack(column.getValue()));
        }
    }

    /**
     * Sort a column's bands, check they don't overlap, and join touching bands that look alike.
     *
     * @param bands The bands, in part order.
     * @return The bands, lowest first.
     */
    private List<Band> stack(@NonNull List<Band> bands) {
        final List<Band> sorted = new ArrayList<>(bands);
        // Stable, so bands keep part order where they start together
        sorted.sort((a, b) -> Integer.compare(a.from(), b.from()));
        final List<Band> out = new ArrayList<>();
        for (Band band : sorted) {
            if (out.isEmpty()) {
                out.add(band);
                continue;
            }
            final Band last = out.get(out.size() - 1);
            if (band.from() < last.to()) {
                throw new GridException(
                                "it overlaps round part "
                                        + parts.get(last.part()).name()
                                        + " about the same axis")
                        .inPart(parts.get(band.part()).name());
            }
            if (band.from() == last.to()
                    && band.doubledRadius() == last.doubledRadius()
                    && band.slot() == last.slot()
                    && band.origin().equals(last.origin())) {
                out.set(
                        out.size() - 1,
                        new Band(
                                last.from(),
                                band.to(),
                                last.doubledRadius(),
                                last.slot(),
                                last.part(),
                                last.origin()));
            } else {
                out.add(band);
            }
        }
        return out;
    }

    /**
     * Write one column's bands: their sides and the caps not covered by the band beside them.
     *
     * @param column The column.
     * @param bands Its bands, lowest first.
     */
    private void writeColumn(@NonNull Column column, @NonNull List<Band> bands) {
        for (int i = 0; i < bands.size(); ++i) {
            final Band band = bands.get(i);
            final double outer = band.doubledRadius() / 2.0;
            final double inner = column.wall() > 0 ? outer - column.wall() : 0;
            writeSide(column, band, outer, true);
            if (inner > 0) {
                writeSide(column, band, inner, false);
            }
            final Band below =
                    i > 0 && bands.get(i - 1).to() == band.from() ? bands.get(i - 1) : null;
            final Band above =
                    i + 1 < bands.size() && bands.get(i + 1).from() == band.to()
                            ? bands.get(i + 1)
                            : null;
            for (double[] ring : uncovered(column, band, below)) {
                writeCap(column, band, band.from(), -1, ring[0], ring[1]);
            }
            for (double[] ring : uncovered(column, band, above)) {
                writeCap(column, band, band.to(), 1, ring[0], ring[1]);
            }
        }
    }

    /**
     * The rings of a band's end that the band beside it doesn't cover.
     *
     * @param column The column.
     * @param band The band.
     * @param beside The band touching that end, or null.
     * @return Rings as inner and outer radius, in units; an inner radius of 0 is a full disc.
     */
    private static List<double[]> uncovered(
            @NonNull Column column, @NonNull Band band, Band beside) {
        final double[] own = ring(column, band);
        final List<double[]> out = new ArrayList<>();
        if (beside == null) {
            out.add(own);
            return out;
        }
        final double[] other = ring(column, beside);
        if (own[0] < other[0]) {
            out.add(new double[] {own[0], Math.min(own[1], other[0])});
        }
        if (other[1] < own[1]) {
            out.add(new double[] {Math.max(own[0], other[1]), own[1]});
        }
        out.removeIf(ring -> ring[1] <= ring[0]);
        return out;
    }

    /**
     * A band's cross section as a ring.
     *
     * @param column The column, for its wall.
     * @param band The band.
     * @return Inner and outer radius, in units.
     */
    private static double[] ring(@NonNull Column column, @NonNull Band band) {
        final double outer = band.doubledRadius() / 2.0;
        final double inner = column.wall() > 0 ? Math.max(0, outer - column.wall()) : 0;
        return new double[] {inner, outer};
    }

    /**
     * A polygon corner's place across the axis, per unit of radius to the flat sides: corner {@code
     * i} sits half a side past angle {@code i} sides, so flat sides face along the axes.
     *
     * @param sides The side count.
     * @param i The corner, which may be the side count again, for the seam.
     * @return The offsets along the first and second axes across.
     */
    private static double[] corner(int sides, int i) {
        final double angle = (i + 0.5) * 2 * Math.PI / sides;
        final double scale = Math.cos(Math.PI / sides);
        return new double[] {snap(Math.cos(angle) / scale), snap(Math.sin(angle) / scale)};
    }

    /**
     * A number snapped to -1, 0 or 1 when it is that within rounding.
     *
     * @param value The number.
     * @return The number, maybe snapped.
     */
    private static double snap(double value) {
        for (double whole : new double[] {-1, 0, 1}) {
            if (Math.abs(value - whole) < SNAP) {
                return whole;
            }
        }
        return value;
    }

    /**
     * A point of the column, in meters.
     *
     * @param column The column.
     * @param along Where along the axis, in units.
     * @param radius The radius to the flat sides, in units.
     * @param offsets The corner's offsets, from {@link #corner}.
     * @return The point.
     */
    private static double[] point(
            @NonNull Column column, double along, double radius, double @NonNull [] offsets) {
        final double[] point = new double[3];
        final int u = column.axis() == 0 ? 1 : 0;
        final int v = column.axis() == 2 ? 1 : 2;
        point[column.axis()] = along * METERS_PER_UNIT;
        point[u] = (column.centerU() / 2.0 + radius * offsets[0]) * METERS_PER_UNIT;
        point[v] = (column.centerV() / 2.0 + radius * offsets[1]) * METERS_PER_UNIT;
        return point;
    }

    /**
     * Write a band's outer or inner side, smoothly shaded.
     *
     * @param column The column.
     * @param band The band.
     * @param radius The radius to the flat sides, in units.
     * @param outward True for the outer side, false for a wall's inner side.
     */
    private void writeSide(
            @NonNull Column column, @NonNull Band band, double radius, boolean outward) {
        final int sides = column.sides();
        final int u = column.axis() == 0 ? 1 : 0;
        final int v = column.axis() == 2 ? 1 : 2;
        final double outwardSign = outward ? 1 : -1;
        final double[] axisDirection = new double[3];
        axisDirection[column.axis()] = 1;
        // Bitangent points where texture v falls; v falls going up the axis, as on a box's side
        final double[] bitangent = axisDirection;
        // Run u around the way that keeps the tangent frame right-handed about the normal
        final double[] normal0 = direction(u, v, corner(sides, 0), outwardSign);
        final double[] tangent0 = tangentAt(u, v, corner(sides, 0), 1);
        final double handed = dot(cross(tangent0, bitangent), normal0) >= 0 ? 1 : -1;
        final double sideLength = 2 * radius * Math.tan(Math.PI / sides) * METERS_PER_UNIT;
        final MeshBuffer buffer = buffers[band.slot()];
        final int[] low = new int[sides + 1];
        final int[] high = new int[sides + 1];
        for (int i = 0; i <= sides; ++i) {
            final double[] offsets = corner(sides, i);
            final double[] normal = direction(u, v, offsets, outwardSign);
            final double[] tangent = tangentAt(u, v, offsets, handed);
            final double texU = handed * i * sideLength + 0.0;
            low[i] =
                    vertex(
                            buffer,
                            band.slot(),
                            point(column, band.from(), radius, offsets),
                            normal,
                            tangent,
                            bitangent,
                            new double[] {
                                texU,
                                -(band.from() - band.origin().get(column.axis())) * METERS_PER_UNIT
                                        + 0.0
                            });
            high[i] =
                    vertex(
                            buffer,
                            band.slot(),
                            point(column, band.to(), radius, offsets),
                            normal,
                            tangent,
                            bitangent,
                            new double[] {
                                texU,
                                -(band.to() - band.origin().get(column.axis())) * METERS_PER_UNIT
                                        + 0.0
                            });
        }
        for (int i = 0; i < sides; ++i) {
            final double[] middle = corner(sides, i);
            final double[] next = corner(sides, i + 1);
            final double[] facing =
                    direction(
                            u,
                            v,
                            new double[] {middle[0] + next[0], middle[1] + next[1]},
                            outwardSign);
            triangle(buffer, low[i], low[i + 1], high[i + 1], facing);
            triangle(buffer, low[i], high[i + 1], high[i], facing);
            partTriangles[band.part()] += 2;
        }
    }

    /**
     * Write a ring or disc of a band's end, flat shaded and textured like a box face facing the
     * same way.
     *
     * @param column The column.
     * @param band The band.
     * @param along Where along the axis, in units.
     * @param sign 1 for the high end, -1 for the low end.
     * @param inner The ring's inner radius, in units, 0 for a disc.
     * @param outer Its outer radius.
     */
    @SuppressWarnings("java:S107") // A cap needs all of these
    private void writeCap(
            @NonNull Column column,
            @NonNull Band band,
            int along,
            int sign,
            double inner,
            double outer) {
        final int sides = column.sides();
        final Face face = Face.of(column.axis(), sign);
        final double[] normal = new double[3];
        normal[column.axis()] = sign;
        final double[][] frame = ModelMesher.frame(face);
        final MeshBuffer buffer = buffers[band.slot()];
        final int[] outerRing = new int[sides];
        final int[] innerRing = new int[sides];
        for (int i = 0; i < sides; ++i) {
            final double[] offsets = corner(sides, i);
            final double[] position = point(column, along, outer, offsets);
            outerRing[i] =
                    vertex(
                            buffer,
                            band.slot(),
                            position,
                            normal,
                            frame[0],
                            frame[1],
                            ModelMesher.textureCoordinates(face, position, band.origin(), 1));
            if (inner > 0) {
                final double[] in = point(column, along, inner, offsets);
                innerRing[i] =
                        vertex(
                                buffer,
                                band.slot(),
                                in,
                                normal,
                                frame[0],
                                frame[1],
                                ModelMesher.textureCoordinates(face, in, band.origin(), 1));
            }
        }
        if (inner > 0) {
            for (int i = 0; i < sides; ++i) {
                final int next = (i + 1) % sides;
                triangle(buffer, innerRing[i], outerRing[i], outerRing[next], normal);
                triangle(buffer, innerRing[i], outerRing[next], innerRing[next], normal);
                partTriangles[band.part()] += 2;
            }
        } else {
            for (int i = 1; i + 1 < sides; ++i) {
                triangle(buffer, outerRing[0], outerRing[i], outerRing[i + 1], normal);
                ++partTriangles[band.part()];
            }
        }
    }

    /**
     * Add a vertex, marked as off the grid by design.
     *
     * @param buffer The slot's buffer.
     * @param slot The slot index.
     * @param position Where, in meters.
     * @param normal Its normal.
     * @param tangent Its tangent.
     * @param bitangent Its bitangent.
     * @param uv Its texture coordinates.
     * @return Its index in the buffer.
     */
    @SuppressWarnings("java:S107") // A vertex needs all of these
    private int vertex(
            @NonNull MeshBuffer buffer,
            int slot,
            double @NonNull [] position,
            double @NonNull [] normal,
            double @NonNull [] tangent,
            double @NonNull [] bitangent,
            double @NonNull [] uv) {
        final int index = buffer.vertex(position, normal, tangent, bitangent, uv);
        freeVertices[slot].set(index);
        return index;
    }

    /**
     * Add a triangle wound counter-clockwise seen from where it faces.
     *
     * @param buffer The slot's buffer.
     * @param a A corner.
     * @param b Another.
     * @param c The last.
     * @param facing The way it should face.
     */
    private static void triangle(
            @NonNull MeshBuffer buffer, int a, int b, int c, double @NonNull [] facing) {
        final double[] pa = buffer.position(a);
        final double[] pb = buffer.position(b);
        final double[] pc = buffer.position(c);
        final double[] normal =
                cross(
                        new double[] {pb[0] - pa[0], pb[1] - pa[1], pb[2] - pa[2]},
                        new double[] {pc[0] - pa[0], pc[1] - pa[1], pc[2] - pa[2]});
        if (dot(normal, facing) >= 0) {
            buffer.triangle(a, b, c);
        } else {
            buffer.triangle(a, c, b);
        }
    }

    /**
     * A direction across the axis.
     *
     * @param u The first axis across.
     * @param v The second.
     * @param offsets The direction along those axes.
     * @param sign 1 to keep it, -1 to reverse it.
     * @return The unit direction.
     */
    private static double[] direction(int u, int v, double @NonNull [] offsets, double sign) {
        final double length = Math.hypot(offsets[0], offsets[1]);
        final double[] out = new double[3];
        out[u] = sign * offsets[0] / length + 0.0;
        out[v] = sign * offsets[1] / length + 0.0;
        return out;
    }

    /**
     * The direction around the axis at a corner.
     *
     * @param u The first axis across.
     * @param v The second.
     * @param offsets The corner's offsets.
     * @param sign 1 for increasing angle, -1 for decreasing.
     * @return The unit direction.
     */
    private static double[] tangentAt(int u, int v, double @NonNull [] offsets, double sign) {
        return direction(u, v, new double[] {-offsets[1], offsets[0]}, sign);
    }

    /**
     * A cross product.
     *
     * @param a One vector.
     * @param b Another.
     * @return a x b.
     */
    private static double[] cross(double @NonNull [] a, double @NonNull [] b) {
        return new double[] {
            a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
        };
    }

    /**
     * A dot product.
     *
     * @param a One vector.
     * @param b Another.
     * @return a . b.
     */
    private static double dot(double @NonNull [] a, double @NonNull [] b) {
        return a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
    }
}
