package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;
import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws a mesh's edges the way a pen would: a flat strip along each sharp edge, on both faces that
 * meet there, and a slightly bigger copy of the mesh turned inside out. Of that only the far side
 * is seen, which makes a line around the whole. Both are plain triangles in a slot of their own, so
 * they are lit like everything else.
 */
public final class EdgeLines {

    /**
     * How lines are drawn.
     *
     * @param slot The slot the lines belong to.
     * @param width How wide they are, in meters.
     * @param angle How many degrees two faces turn from one to the other before their edge gets a
     *     line.
     * @param without Slots that get no lines, like flames.
     * @param outline Whether there is a line around the whole, too.
     */
    public record Settings(
            @NonNull String slot,
            double width,
            double angle,
            @NonNull Set<String> without,
            boolean outline) {

        /** Keeps a copy of the slots and checks the numbers. */
        public Settings {
            without = Set.copyOf(without);
            if (!(width > 0)) {
                throw new GridException("lines need a width above 0, not " + width);
            }
            if (!(angle >= 0 && angle < 180)) {
                throw new GridException("the angle of lines is from 0 to 180, not " + angle);
            }
        }
    }

    /** Positions closer than one over this, in meters, are the same corner. */
    private static final double WELD = 1 << 14;

    /** How far strips stand off the face they are on, as a share of their width. */
    private static final double LIFT = 0.15;

    /** The most of a face a strip may cover, from one side. */
    private static final double MOST_OF_FACE = 0.25;

    /** The furthest a corner of the outline goes out, in widths. */
    private static final double FURTHEST = 2;

    /** Faces turned less than this from each other, as a cosine, are one flat face. */
    private static final double FLAT = 0.9999;

    /** Lengths below this are nothing. */
    private static final double NOTHING = 1e-9;

    /** A corner by its place, rounded. */
    private record Corner(long x, long y, long z) {}

    /** A side of a triangle, one way round. */
    private record Side(int from, int to) {}

    /**
     * A triangle.
     *
     * @param corners Its three corners.
     * @param normal The way it faces, of length 1.
     */
    private record Face(int @NonNull [] corners, @NonNull Vector3d normal) {}

    /** Where each corner is. */
    private final List<Vector3d> places = new ArrayList<>();

    /** The faces that get lines. */
    private final List<Face> faces = new ArrayList<>();

    /** The faces each side belongs to, by their number. */
    private final Map<Side, List<Integer>> sides = new HashMap<>();

    private final MeshBuffer lines = new MeshBuffer();
    private final Settings settings;

    private EdgeLines(@NonNull Settings settings) {
        this.settings = settings;
    }

    /**
     * Add lines to a mesh.
     *
     * @param built The mesh.
     * @param slots The model's slots, in order.
     * @param settings How to draw them.
     * @return The mesh with its lines. Everything it says about the grid is about the mesh without
     *     them.
     * @throws GridException If the model has no such slot.
     */
    public static BuiltMesh add(
            @NonNull BuiltMesh built, @NonNull List<String> slots, @NonNull Settings settings) {
        if (!slots.contains(settings.slot())) {
            throw new GridException(
                    "lines go in slot " + settings.slot() + ", which the model doesn't have");
        }
        for (String slot : settings.without()) {
            if (!slots.contains(slot)) {
                throw new GridException(
                        "no lines on slot " + slot + ", which the model doesn't have");
            }
        }
        final EdgeLines work = new EdgeLines(settings);
        work.gather(built);
        work.strips();
        if (settings.outline()) {
            work.shell();
        }
        return work.join(built, slots);
    }

    private void gather(@NonNull BuiltMesh built) {
        final float[] vertices = built.mesh().getVertexData();
        final int[] indices = built.mesh().getIndices();
        final Map<Corner, Integer> known = new HashMap<>();
        for (SlotSection.Slot slot : built.slots()) {
            if (settings.without().contains(slot.name()) || settings.slot().equals(slot.name())) {
                continue;
            }
            for (int t = 0; t < slot.triangleCount(); ++t) {
                final int[] corners = new int[3];
                for (int i = 0; i < 3; ++i) {
                    final int at = indices[(slot.firstTriangle() + t) * 3 + i] * MeshBuffer.STRIDE;
                    corners[i] = corner(known, vertices, at);
                }
                final Vector3d a = places.get(corners[0]);
                final Vector3d normal =
                        new Vector3d(places.get(corners[1]))
                                .sub(a)
                                .cross(new Vector3d(places.get(corners[2])).sub(a));
                if (normal.length() < NOTHING) {
                    continue;
                }
                for (int i = 0; i < 3; ++i) {
                    sides.computeIfAbsent(
                                    new Side(corners[i], corners[(i + 1) % 3]),
                                    k -> new ArrayList<>(1))
                            .add(faces.size());
                }
                faces.add(new Face(corners, normal.normalize()));
            }
        }
    }

    private int corner(@NonNull Map<Corner, Integer> known, float @NonNull [] vertices, int at) {
        final Corner corner =
                new Corner(
                        Math.round(vertices[at] * WELD),
                        Math.round(vertices[at + 1] * WELD),
                        Math.round(vertices[at + 2] * WELD));
        return known.computeIfAbsent(
                corner,
                k -> {
                    places.add(new Vector3d(vertices[at], vertices[at + 1], vertices[at + 2]));
                    return places.size() - 1;
                });
    }

    /** A strip on every face along each of its sharp sides. */
    private void strips() {
        final int[] flats = flats();
        final Map<Integer, List<Side>> sharp = new LinkedHashMap<>();
        for (int i = 0; i < faces.size(); ++i) {
            for (int side = 0; side < 3; ++side) {
                final Side at = side(faces.get(i), side);
                if (isSharp(i, at)) {
                    sharp.computeIfAbsent(flats[i], k -> new ArrayList<>()).add(at);
                }
            }
        }
        final Map<Integer, List<Vector3d>> spans = new HashMap<>();
        for (int i = 0; i < faces.size(); ++i) {
            final List<Vector3d> span = spans.computeIfAbsent(flats[i], k -> new ArrayList<>());
            for (int corner : faces.get(i).corners()) {
                span.add(places.get(corner));
            }
        }
        sharp.forEach(
                (flat, list) ->
                        straight(list)
                                .forEach(
                                        side ->
                                                strip(
                                                        side,
                                                        faces.get(flat).normal(),
                                                        spans.get(flat))));
    }

    private static Side side(@NonNull Face face, int number) {
        return new Side(face.corners()[number], face.corners()[(number + 1) % 3]);
    }

    /**
     * Which flat face each triangle is part of.
     *
     * @return For each triangle, the number of the first one in its flat face.
     */
    private int[] flats() {
        final int[] out = new int[faces.size()];
        for (int i = 0; i < out.length; ++i) {
            out[i] = -1;
        }
        final List<Integer> next = new ArrayList<>();
        for (int i = 0; i < out.length; ++i) {
            if (out[i] >= 0) {
                continue;
            }
            out[i] = i;
            next.add(i);
            while (!next.isEmpty()) {
                final int at = next.removeLast();
                for (int side = 0; side < 3; ++side) {
                    for (int other : across(side(faces.get(at), side))) {
                        if (out[other] < 0
                                && faces.get(other).normal().dot(faces.get(i).normal()) > FLAT) {
                            out[other] = i;
                            next.add(other);
                        }
                    }
                }
            }
        }
        return out;
    }

    private List<Integer> across(@NonNull Side side) {
        return sides.getOrDefault(new Side(side.to(), side.from()), List.of());
    }

    /** Whether the faces at a side turn enough. One without a neighbor is an edge, too. */
    private boolean isSharp(int face, @NonNull Side side) {
        final List<Integer> others = across(side);
        final double least = Math.cos(Math.toRadians(settings.angle()));
        return others.isEmpty()
                || others.stream()
                        .anyMatch(
                                other ->
                                        faces.get(other).normal().dot(faces.get(face).normal())
                                                < Math.min(least, FLAT));
    }

    /**
     * Join sides that go on in a straight line, so that each line is one strip.
     *
     * @param pieces Sides of one flat face.
     * @return The joined ones.
     */
    private List<Side> straight(@NonNull List<Side> pieces) {
        final Map<Integer, List<Side>> starts = new HashMap<>();
        final Map<Integer, List<Side>> ends = new HashMap<>();
        for (Side side : pieces) {
            starts.computeIfAbsent(side.from(), k -> new ArrayList<>()).add(side);
            ends.computeIfAbsent(side.to(), k -> new ArrayList<>()).add(side);
        }
        final List<Side> out = new ArrayList<>();
        for (Side side : pieces) {
            if (next(ends.get(side.from()), side) != null) {
                // Part of the one that starts further back
                continue;
            }
            Side last = side;
            for (Side more = next(starts.get(last.to()), last);
                    more != null;
                    more = next(starts.get(last.to()), last)) {
                last = more;
            }
            out.add(new Side(side.from(), last.to()));
        }
        return out;
    }

    private Side next(List<Side> options, @NonNull Side side) {
        if (options == null) {
            return null;
        }
        final Vector3d way = way(side);
        return options.stream()
                .filter(option -> way(option).dot(way) > 1 - NOTHING * WELD)
                .findFirst()
                .orElse(null);
    }

    private Vector3d way(@NonNull Side side) {
        return new Vector3d(places.get(side.to())).sub(places.get(side.from())).normalize();
    }

    private void strip(@NonNull Side side, @NonNull Vector3d normal, @NonNull List<Vector3d> span) {
        final Vector3d from = places.get(side.from());
        final Vector3d to = places.get(side.to());
        // Sides go counterclockwise, so the face is on their left
        final Vector3d along = way(side);
        final Vector3d inward = new Vector3d(normal).cross(along).normalize();
        double across = 0;
        for (Vector3d place : span) {
            across = Math.max(across, new Vector3d(place).sub(from).dot(inward));
        }
        final double width = Math.min(settings.width(), across * MOST_OF_FACE);
        if (width < NOTHING) {
            return;
        }
        final Vector3d lift = new Vector3d(normal).mul(settings.width() * LIFT);
        final Vector3d in = new Vector3d(inward).mul(width);
        final Vector3d a = new Vector3d(from).add(lift);
        final Vector3d b = new Vector3d(to).add(lift);
        final int first = lines.vertexCount();
        vertex(a, normal, along);
        vertex(b, normal, along);
        vertex(new Vector3d(b).add(in), normal, along);
        vertex(new Vector3d(a).add(in), normal, along);
        lines.triangle(first, first + 1, first + 2);
        lines.triangle(first, first + 2, first + 3);
    }

    /** The bigger copy, turned inside out. */
    private void shell() {
        final List<List<Vector3d>> normals = new ArrayList<>();
        for (int i = 0; i < places.size(); ++i) {
            normals.add(new ArrayList<>());
        }
        for (Face face : faces) {
            for (int corner : face.corners()) {
                final List<Vector3d> here = normals.get(corner);
                if (here.stream().noneMatch(other -> other.dot(face.normal()) > FLAT)) {
                    here.add(face.normal());
                }
            }
        }
        final List<Vector3d> moved = new ArrayList<>();
        for (int i = 0; i < places.size(); ++i) {
            moved.add(out(normals.get(i)).add(places.get(i)));
        }
        for (Face face : faces) {
            final Vector3d normal = new Vector3d(face.normal()).negate();
            final int[] c = face.corners();
            final Vector3d along = new Vector3d(places.get(c[1])).sub(places.get(c[0])).normalize();
            final int first = lines.vertexCount();
            for (int i = 2; i >= 0; --i) {
                vertex(moved.get(c[i]), normal, along);
            }
            lines.triangle(first, first + 1, first + 2);
        }
    }

    /**
     * How far a corner has to go so that each face at it moves out by a line's width.
     *
     * @param normals The ways those faces face.
     * @return The step, or as close to it as there is one.
     */
    private Vector3d out(@NonNull List<Vector3d> normals) {
        // Least squares: the sum of n n^T times the step is the sum of n. The bit on the diagonal
        // keeps a corner with fewer than three ways to go from having no answer
        final Matrix3d sum = new Matrix3d().scaling(1e-6);
        final Vector3d all = new Vector3d();
        for (Vector3d n : normals) {
            sum.m00 += n.x * n.x;
            sum.m01 += n.x * n.y;
            sum.m02 += n.x * n.z;
            sum.m10 += n.y * n.x;
            sum.m11 += n.y * n.y;
            sum.m12 += n.y * n.z;
            sum.m20 += n.z * n.x;
            sum.m21 += n.z * n.y;
            sum.m22 += n.z * n.z;
            all.add(n);
        }
        final Vector3d step = sum.invert().transform(all);
        if (step.length() > FURTHEST) {
            step.normalize(FURTHEST);
        }
        return step.mul(settings.width());
    }

    private void vertex(@NonNull Vector3d at, @NonNull Vector3d normal, @NonNull Vector3d tangent) {
        final Vector3d bitangent = new Vector3d(normal).cross(tangent);
        lines.vertex(array(at), array(normal), array(tangent), array(bitangent), new double[2]);
    }

    private static double[] array(@NonNull Vector3d v) {
        return new double[] {v.x, v.y, v.z};
    }

    /** Put the lines in their slot, with the triangles that are there already. */
    private BuiltMesh join(@NonNull BuiltMesh built, @NonNull List<String> slots) {
        final MeshData mesh = built.mesh();
        final int own = mesh.getVertexCount();
        final float[] vertices = new float[(own + lines.vertexCount()) * MeshBuffer.STRIDE];
        System.arraycopy(mesh.getVertexData(), 0, vertices, 0, own * MeshBuffer.STRIDE);
        lines.copyVertices(vertices, own * MeshBuffer.STRIDE);
        final int[] indices = new int[mesh.getIndices().length + lines.triangleCount() * 3];
        final List<SlotSection.Slot> ranges = new ArrayList<>();
        int at = 0;
        for (String name : slots) {
            final int first = at;
            for (SlotSection.Slot slot : built.slots()) {
                if (slot.name().equals(name)) {
                    System.arraycopy(
                            mesh.getIndices(),
                            slot.firstTriangle() * 3,
                            indices,
                            at,
                            slot.triangleCount() * 3);
                    at += slot.triangleCount() * 3;
                }
            }
            if (name.equals(settings.slot())) {
                lines.copyIndices(indices, at, own);
                at += lines.triangleCount() * 3;
            }
            ranges.add(new SlotSection.Slot(name, first / 3, (at - first) / 3));
        }
        final Vector3f low = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f high = new Vector3f(Float.NEGATIVE_INFINITY);
        for (int i = 0; i < vertices.length; i += MeshBuffer.STRIDE) {
            final Vector3f place = new Vector3f(vertices[i], vertices[i + 1], vertices[i + 2]);
            low.min(place);
            high.max(place);
        }
        return new BuiltMesh(
                new MeshData(
                        low,
                        high,
                        vertices.length / MeshBuffer.STRIDE,
                        vertices,
                        indices,
                        0,
                        new byte[0]),
                ranges,
                built.warnings(),
                built.offGrid(),
                built.finestStep(),
                built.partTriangles());
    }
}
