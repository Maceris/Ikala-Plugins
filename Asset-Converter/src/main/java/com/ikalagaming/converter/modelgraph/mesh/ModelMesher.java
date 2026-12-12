package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.converter.modelgraph.grid.Box;
import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.Grid;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.PartList;
import com.ikalagaming.converter.modelgraph.grid.Plane;
import com.ikalagaming.converter.modelgraph.grid.Primitive;
import com.ikalagaming.converter.modelgraph.grid.Round;
import com.ikalagaming.converter.modelgraph.grid.Vec;
import com.ikalagaming.converter.modelgraph.grid.VoxelGrid;
import com.ikalagaming.converter.scene.MeshExport;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.bake.Face;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.lod.LodTexturing;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Turns a model's parts into one mesh.
 *
 * <ol>
 *   <li><b>Emit</b> every face of every box, voxel grid and axis-aligned plane as unit faces on its
 *       plane, a grid as fine as the model's finest coordinate. A later part's face replaces an
 *       earlier one's in the same place.
 *   <li><b>Hide</b> each unit face whose voxel just outside is inside a part that hides.
 *   <li><b>Merge</b> what's left, per plane, direction and cell, into rectangles of one slot and
 *       texture origin, greedily, row by row.
 *   <li><b>Seal</b>: where a rectangle's corner lies on another's edge in the same plane, add a
 *       vertex there, so no T-junction is left.
 * </ol>
 *
 * <p>Diagonal planes skip all that and become their own quads, split at cell boundaries, and smooth
 * round parts are written by {@link RoundWriter}. Every triangle winds counter-clockwise seen from
 * outside. Texture coordinates are positions in meters along {@link LodTexturing}'s axes, from the
 * model's origin or a part's low corner, so a material tiles once per meter. A two-sided plane's
 * back takes its front's texture coordinates and tangent frame, so a cutout reads the same from
 * both sides, as the shipped grass tuft does.
 */
public final class ModelMesher {
    /** Exactly representable meters per unit. */
    private static final double METERS_PER_UNIT = 1.0 / Grid.UNITS_PER_METER;

    /**
     * How meshing runs.
     *
     * @param seal Whether to remove T-junctions within a plane.
     */
    public record Options(boolean seal) {
        /** Seal, the usual. */
        public static final Options DEFAULT = new Options(true);
    }

    /**
     * What a unit face is drawn with; faces merge only when these match.
     *
     * @param slot The slot index.
     * @param uvOrigin Where the texture starts, in units.
     * @param uvScale Texture repeats per meter: a finer part's resolution, or 1.
     * @param uvFace The face whose direction picks the texture axes: the face itself, or for the
     *     back of a two-sided plane, its front.
     */
    private record FaceKey(int slot, @NonNull Vec uvOrigin, @NonNull Face uvFace, int uvScale) {}

    /**
     * Where a plane of unit faces is.
     *
     * @param face The direction its faces face.
     * @param plane Its position on the face's axis, in units.
     */
    private record PlaneKey(@NonNull Face face, int plane) {}

    /**
     * A merged rectangle on a plane, in units along the face's u and v axes.
     *
     * @param u0 Low u.
     * @param v0 Low v.
     * @param u1 High u.
     * @param v1 High v.
     * @param key What it is drawn with.
     */
    private record Rect(int u0, int v0, int u1, int v1, @NonNull FaceKey key, int part) {}

    /** The unit faces on one plane: a key id per cell, 0 for none, and the part that put it. */
    private static final class FacePlane {
        /** Cells along the face's u axis. */
        final int countU;

        /** Cells along the face's v axis. */
        final int countV;

        /** The key id of each cell, v rows of u, 0 for no face. */
        final int[] keys;

        /** The part that put each cell's face, for overlap warnings. */
        final int[] parts;

        /**
         * Make an empty plane.
         *
         * @param countU Cells along u.
         * @param countV Cells along v.
         */
        FacePlane(int countU, int countV) {
            this.countU = countU;
            this.countV = countV;
            keys = new int[countU * countV];
            parts = new int[countU * countV];
        }
    }

    /** The model being meshed. */
    private final PartList parts;

    /** Slot names, in order. */
    private final List<String> slotNames;

    /** How meshing runs. */
    private final Options options;

    /** The unit face edge, in units: the largest step every coordinate is a multiple of. */
    private final int unit;

    /** The footprint's size in units. */
    private final Vec extent;

    /** Voxels in units of {@link #unit} that parts which hide fill. */
    private final BitSet occupied = new BitSet();

    /** Unit faces by plane. */
    private final Map<PlaneKey, FacePlane> planes = new TreeMap<>(PLANE_ORDER);

    /** Interned face keys; id 0 means none, so id n is entry n - 1. */
    private final List<FaceKey> keys = new ArrayList<>();

    /** Face key ids. */
    private final Map<FaceKey, Integer> keyIds = new HashMap<>();

    /** Warnings, without repeats. */
    private final Set<String> warnings = new LinkedHashSet<>();

    /** Each part's triangles, in part order; a merged face counts for the part of its first. */
    private final int[] partTriangles;

    /** The triangles of each slot. */
    private final MeshBuffer[] buffers;

    /** Each slot's vertices of round parts, which are off the grid by design. */
    private final BitSet[] freeVertices;

    /** Planes in a fixed order, so the same model always gives the same bytes. */
    private static final Comparator<PlaneKey> PLANE_ORDER =
            Comparator.comparingInt((PlaneKey key) -> key.face().ordinal())
                    .thenComparingInt(PlaneKey::plane);

    /**
     * Set up meshing.
     *
     * @param parts The model.
     * @param slotNames The slots, in order.
     * @param options How meshing runs.
     */
    private ModelMesher(
            @NonNull PartList parts, @NonNull List<String> slotNames, @NonNull Options options) {
        this.parts = parts;
        this.slotNames = List.copyOf(slotNames);
        this.options = options;
        final Footprint footprint = parts.getFootprint();
        extent = footprint.box().to();
        unit = unitOf(parts);
        partTriangles = new int[parts.size()];
        buffers = new MeshBuffer[slotNames.size()];
        freeVertices = new BitSet[slotNames.size()];
        for (int i = 0; i < buffers.length; ++i) {
            buffers[i] = new MeshBuffer();
            freeVertices[i] = new BitSet();
        }
    }

    /**
     * Mesh a model.
     *
     * @param parts The model's parts.
     * @param slotNames Its slots, in order; the first is the default.
     * @return The mesh.
     * @throws GridException If a part names a slot the model doesn't have, or nothing has a face.
     */
    public static BuiltMesh build(@NonNull PartList parts, @NonNull List<String> slotNames) {
        return build(parts, slotNames, Options.DEFAULT);
    }

    /**
     * Mesh a model.
     *
     * @param parts The model's parts.
     * @param slotNames Its slots, in order; the first is the default.
     * @param options How meshing runs.
     * @return The mesh.
     * @throws GridException If a part names a slot the model doesn't have, or nothing has a face.
     */
    public static BuiltMesh build(
            @NonNull PartList parts, @NonNull List<String> slotNames, @NonNull Options options) {
        if (slotNames.isEmpty()) {
            throw new GridException("a model needs at least one slot");
        }
        return new ModelMesher(parts, slotNames, options).run();
    }

    /**
     * The largest step every coordinate of every part is a whole number of, at most a cell.
     *
     * @param parts The parts.
     * @return The unit face edge, in units.
     */
    private static int unitOf(@NonNull PartList parts) {
        int unit = Grid.UNITS_PER_CELL;
        for (Part part : parts.parts()) {
            final Primitive shape = part.shape();
            if (shape instanceof Plane plane && !plane.isAxisAligned() || shape instanceof Round) {
                continue;
            }
            final Vec low = shape.bounds().low();
            final Vec high = shape.bounds().high();
            for (int axis = 0; axis < 3; ++axis) {
                unit = gcd(unit, low.get(axis));
                unit = gcd(unit, high.get(axis));
            }
            if (shape instanceof VoxelGrid grid) {
                unit = gcd(unit, Grid.voxelSize(grid.getResolution()));
            }
        }
        return unit;
    }

    /**
     * The greatest common divisor.
     *
     * @param a One number.
     * @param b Another.
     * @return Their greatest common divisor, positive.
     */
    private static int gcd(int a, int b) {
        int x = Math.abs(a);
        int y = Math.abs(b);
        while (y != 0) {
            final int r = x % y;
            x = y;
            y = r;
        }
        return x;
    }

    /**
     * Run every stage.
     *
     * @return The mesh.
     */
    private BuiltMesh run() {
        final List<Part> list = parts.parts();
        for (int index = 0; index < list.size(); ++index) {
            emit(list.get(index), index + 1);
        }
        hide();
        final Map<PlaneKey, List<Rect>> merged = new TreeMap<>(PLANE_ORDER);
        for (Map.Entry<PlaneKey, FacePlane> entry : planes.entrySet()) {
            merged.put(entry.getKey(), merge(entry.getValue()));
        }
        // Every rectangle corner, by the axis and position of the planes it lies in, so a face is
        // split wherever another face's corner lies on its edge, in its own plane or across a seam
        final Map<Long, Set<Long>> corners = new HashMap<>();
        if (options.seal()) {
            for (Map.Entry<PlaneKey, List<Rect>> entry : merged.entrySet()) {
                final Face face = entry.getKey().face();
                for (Rect rect : entry.getValue()) {
                    for (int[] uv :
                            new int[][] {
                                {rect.u0, rect.v0},
                                {rect.u1, rect.v0},
                                {rect.u1, rect.v1},
                                {rect.u0, rect.v1}
                            }) {
                        final int[] point = new int[3];
                        point[face.getAxis()] = entry.getKey().plane();
                        point[face.getUAxis()] = uv[0];
                        point[face.getVAxis()] = uv[1];
                        for (int axis = 0; axis < 3; ++axis) {
                            final int u = axis == 0 ? 1 : 0;
                            final int v = axis == 2 ? 1 : 2;
                            corners.computeIfAbsent(
                                            pack(axis, point[axis]), k -> new LinkedHashSet<>())
                                    .add(pack(point[u], point[v]));
                        }
                    }
                }
            }
        }
        for (Map.Entry<PlaneKey, List<Rect>> entry : merged.entrySet()) {
            final Face face = entry.getKey().face();
            final List<long[]> onPlane = new ArrayList<>();
            for (long packed :
                    corners.getOrDefault(pack(face.getAxis(), entry.getKey().plane()), Set.of())) {
                final int first = (int) (packed >> 32);
                final int second = (int) packed;
                // Stored in increasing axis order; the face's u and v may be the other way round
                final boolean inOrder = face.getUAxis() < face.getVAxis();
                onPlane.add(inOrder ? new long[] {first, second} : new long[] {second, first});
            }
            writeRects(entry.getKey(), entry.getValue(), onPlane);
        }
        for (Part part : list) {
            if (part.shape() instanceof Plane plane && !plane.isAxisAligned()) {
                writeDiagonal(part, plane);
            }
        }
        new RoundWriter(list, buffers, partTriangles, this::slotIndex, freeVertices).write();
        return finish();
    }

    /**
     * The slot index of a slot name.
     *
     * @param part The part naming it, for errors.
     * @param name The slot's name.
     * @return Its index.
     */
    private int slotIndex(@NonNull Part part, @NonNull String name) {
        final int index = slotNames.indexOf(name);
        if (index < 0) {
            throw new GridException(
                            "slot " + name + " is not one of the model's slots " + slotNames)
                    .inPart(part.name());
        }
        return index;
    }

    /**
     * Where a part's texture starts.
     *
     * @param part The part.
     * @return The model's origin, or the part's low corner.
     */
    private static Vec uvOrigin(@NonNull Part part) {
        return part.uvFromPart() ? part.shape().bounds().low() : Vec.ZERO;
    }

    /**
     * Put a part's faces on their planes, and mark what it fills if it hides.
     *
     * @param part The part.
     * @param partNumber Its place in the list, from 1.
     */
    private void emit(@NonNull Part part, int partNumber) {
        final Vec origin = uvOrigin(part);
        switch (part.shape()) {
            case Box box -> {
                for (Face face : Face.ALL) {
                    final int key =
                            keyId(slotIndex(part, part.slotOf(face)), origin, face, part.uvScale());
                    final int axis = face.getAxis();
                    final int plane =
                            face.getSign() > 0 ? box.to().get(axis) : box.from().get(axis);
                    emitRect(face, plane, box.from(), box.to(), key, partNumber, part);
                }
                if (part.hides()) {
                    occupy(box.from(), box.to());
                }
            }
            case VoxelGrid grid -> emitVoxels(part, grid, origin, partNumber);
            case Plane plane when plane.isAxisAligned() ->
                    emitAxisPlane(part, plane, origin, partNumber);
            case Plane plane -> {
                // Written after the grid faces, as diagonals
            }
            case Round round -> {
                // Written after the grid faces, by RoundWriter
            }
        }
    }

    /**
     * Put an axis-aligned plane's faces on their planes.
     *
     * @param part The part.
     * @param plane Its plane.
     * @param origin Where its texture starts.
     * @param partNumber Its place in the list.
     */
    private void emitAxisPlane(
            @NonNull Part part, @NonNull Plane plane, @NonNull Vec origin, int partNumber) {
        final Vec normal = plane.normal();
        int axis = 0;
        while (normal.get(axis) == 0) {
            ++axis;
        }
        final Face front = Face.of(axis, normal.get(axis));
        final Face back = front.opposite();
        final Vec low = plane.bounds().low();
        final Vec high = plane.bounds().high();
        final int at = low.get(axis);
        switch (plane.facing()) {
            case FRONT ->
                    emitRect(
                            front,
                            at,
                            low,
                            high,
                            keyId(slotIndex(part, part.slotOf(front)), origin, front, 1),
                            partNumber,
                            part);
            case BACK ->
                    emitRect(
                            back,
                            at,
                            low,
                            high,
                            keyId(slotIndex(part, part.slotOf(back)), origin, back, 1),
                            partNumber,
                            part);
            case BOTH -> {
                emitRect(
                        front,
                        at,
                        low,
                        high,
                        keyId(slotIndex(part, part.slotOf(front)), origin, front, 1),
                        partNumber,
                        part);
                emitRect(
                        back,
                        at,
                        low,
                        high,
                        keyId(slotIndex(part, part.slotOf(back)), origin, front, 1),
                        partNumber,
                        part);
            }
        }
    }

    /**
     * Put a voxel grid's outer faces on their planes: every face of a filled voxel whose neighbor
     * in the grid is empty. A voxel's value is its slot, counted from 1.
     *
     * @param part The part.
     * @param grid The voxels.
     * @param origin Where its texture starts.
     * @param partNumber Its place in the list.
     */
    private void emitVoxels(
            @NonNull Part part, @NonNull VoxelGrid grid, @NonNull Vec origin, int partNumber) {
        final int size = Grid.voxelSize(grid.getResolution());
        final Vec base = grid.getBox().from();
        final int[] counts = {grid.count(0), grid.count(1), grid.count(2)};
        for (int y = 0; y < counts[1]; ++y) {
            for (int z = 0; z < counts[2]; ++z) {
                for (int x = 0; x < counts[0]; ++x) {
                    final int slot = grid.get(x, y, z);
                    if (slot == 0) {
                        continue;
                    }
                    if (slot > slotNames.size()) {
                        throw new GridException(
                                        "a voxel has slot "
                                                + slot
                                                + " but the model has "
                                                + slotNames.size()
                                                + " slots")
                                .inPart(part.name());
                    }
                    final Vec low = base.plus(new Vec(x, y, z).times(size));
                    final Vec high = low.plus(new Vec(size, size, size));
                    final int[] at = {x, y, z};
                    for (Face face : Face.ALL) {
                        at[face.getAxis()] += face.getSign();
                        final boolean inside =
                                at[face.getAxis()] >= 0
                                        && at[face.getAxis()] < counts[face.getAxis()];
                        final boolean covered = inside && grid.get(at[0], at[1], at[2]) != 0;
                        at[face.getAxis()] -= face.getSign();
                        if (covered) {
                            continue;
                        }
                        final int axis = face.getAxis();
                        final int plane = face.getSign() > 0 ? high.get(axis) : low.get(axis);
                        emitRect(
                                face,
                                plane,
                                low,
                                high,
                                keyId(
                                        part.faceSlots().containsKey(face)
                                                ? slotIndex(part, part.faceSlots().get(face))
                                                : slot - 1,
                                        origin,
                                        face,
                                        part.uvScale()),
                                partNumber,
                                part);
                    }
                    if (part.hides()) {
                        occupy(low, high);
                    }
                }
            }
        }
    }

    /**
     * The id of a face key, interning it.
     *
     * @param slot The slot index.
     * @param origin Where the texture starts.
     * @param uvFace The face picking the texture axes.
     * @param uvScale Texture repeats per meter.
     * @return The id, from 1.
     */
    private int keyId(int slot, @NonNull Vec origin, @NonNull Face uvFace, int uvScale) {
        final FaceKey key = new FaceKey(slot, origin, uvFace, uvScale);
        return keyIds.computeIfAbsent(
                key,
                k -> {
                    keys.add(k);
                    return keys.size();
                });
    }

    /**
     * The plane of unit faces at a place, made if needed.
     *
     * @param face The direction.
     * @param plane The position on its axis.
     * @return The plane.
     */
    private FacePlane plane(@NonNull Face face, int plane) {
        return planes.computeIfAbsent(
                new PlaneKey(face, plane),
                key ->
                        new FacePlane(
                                extent.get(face.getUAxis()) / unit,
                                extent.get(face.getVAxis()) / unit));
    }

    /**
     * Put a rectangle of unit faces on a plane: the box's extent on the face's u and v axes.
     *
     * @param face The direction it faces.
     * @param at Its position on the face's axis.
     * @param low The low corner of the box it spans.
     * @param high The high corner.
     * @param key Its face key id.
     * @param partNumber The part putting it.
     * @param part The part, for warnings.
     */
    @SuppressWarnings("java:S107") // A face needs all of these
    private void emitRect(
            @NonNull Face face,
            int at,
            @NonNull Vec low,
            @NonNull Vec high,
            int key,
            int partNumber,
            @NonNull Part part) {
        final FacePlane plane = plane(face, at);
        final int u0 = low.get(face.getUAxis()) / unit;
        final int u1 = high.get(face.getUAxis()) / unit;
        final int v0 = low.get(face.getVAxis()) / unit;
        final int v1 = high.get(face.getVAxis()) / unit;
        for (int v = v0; v < v1; ++v) {
            for (int u = u0; u < u1; ++u) {
                final int cell = v * plane.countU + u;
                final int before = plane.parts[cell];
                if (before != 0 && before != partNumber) {
                    warnings.add(
                            "parts "
                                    + parts.parts().get(before - 1).name()
                                    + " and "
                                    + part.name()
                                    + " overlap on a face; "
                                    + part.name()
                                    + " is kept");
                }
                plane.keys[cell] = key;
                plane.parts[cell] = partNumber;
            }
        }
    }

    /**
     * The index of a voxel in the occupancy grid.
     *
     * @param x Voxel along x, in units of {@link #unit}.
     * @param y Voxel along y.
     * @param z Voxel along z.
     * @return The bit index, or -1 outside the footprint.
     */
    private int voxel(int x, int y, int z) {
        final int nx = extent.x() / unit;
        final int ny = extent.y() / unit;
        final int nz = extent.z() / unit;
        if (x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz) {
            return -1;
        }
        return (y * nz + z) * nx + x;
    }

    /**
     * Mark a box's voxels as filled by a part that hides.
     *
     * @param low Its low corner, in units.
     * @param high Its high corner.
     */
    private void occupy(@NonNull Vec low, @NonNull Vec high) {
        for (int y = low.y() / unit; y < high.y() / unit; ++y) {
            for (int z = low.z() / unit; z < high.z() / unit; ++z) {
                for (int x = low.x() / unit; x < high.x() / unit; ++x) {
                    occupied.set(voxel(x, y, z));
                }
            }
        }
    }

    /** Clear every unit face whose voxel just outside is filled by a part that hides. */
    private void hide() {
        final int[] voxel = new int[3];
        for (Map.Entry<PlaneKey, FacePlane> entry : planes.entrySet()) {
            final Face face = entry.getKey().face();
            final FacePlane plane = entry.getValue();
            final int axis = face.getAxis();
            final int outside = entry.getKey().plane() / unit - (face.getSign() > 0 ? 0 : 1);
            for (int v = 0; v < plane.countV; ++v) {
                for (int u = 0; u < plane.countU; ++u) {
                    final int cell = v * plane.countU + u;
                    if (plane.keys[cell] == 0) {
                        continue;
                    }
                    voxel[axis] = outside;
                    voxel[face.getUAxis()] = u;
                    voxel[face.getVAxis()] = v;
                    final int bit = voxel(voxel[0], voxel[1], voxel[2]);
                    if (bit >= 0 && occupied.get(bit)) {
                        plane.keys[cell] = 0;
                    }
                }
            }
        }
    }

    /**
     * Merge a plane's unit faces into rectangles, never across a cell boundary.
     *
     * @param plane The plane.
     * @return The rectangles, in units.
     */
    private List<Rect> merge(@NonNull FacePlane plane) {
        final List<Rect> rects = new ArrayList<>();
        final boolean[] done = new boolean[plane.keys.length];
        final int perCell = Grid.UNITS_PER_CELL / unit;
        for (int cellV = 0; cellV < plane.countV; cellV += perCell) {
            for (int cellU = 0; cellU < plane.countU; cellU += perCell) {
                final int endV = cellV + perCell;
                final int endU = cellU + perCell;
                for (int v = cellV; v < endV; ++v) {
                    for (int u = cellU; u < endU; ++u) {
                        final int start = v * plane.countU + u;
                        final int key = plane.keys[start];
                        if (key == 0 || done[start]) {
                            continue;
                        }
                        int width = 1;
                        while (u + width < endU
                                && plane.keys[start + width] == key
                                && !done[start + width]) {
                            ++width;
                        }
                        int height = 1;
                        rows:
                        while (v + height < endV) {
                            final int row = (v + height) * plane.countU + u;
                            for (int du = 0; du < width; ++du) {
                                if (plane.keys[row + du] != key || done[row + du]) {
                                    break rows;
                                }
                            }
                            ++height;
                        }
                        for (int dv = 0; dv < height; ++dv) {
                            final int row = (v + dv) * plane.countU + u;
                            for (int du = 0; du < width; ++du) {
                                done[row + du] = true;
                            }
                        }
                        rects.add(
                                new Rect(
                                        u * unit,
                                        v * unit,
                                        (u + width) * unit,
                                        (v + height) * unit,
                                        keys.get(key - 1),
                                        plane.parts[start]));
                    }
                }
            }
        }
        return rects;
    }

    /**
     * Triangulate a plane's rectangles, sealed against every corner on the plane, into their slots'
     * buffers.
     *
     * @param where The plane.
     * @param rects Its rectangles.
     * @param corners Every rectangle corner on the plane, as u and v, when sealing; else empty.
     */
    private void writeRects(
            @NonNull PlaneKey where, @NonNull List<Rect> rects, @NonNull List<long[]> corners) {
        final Face face = where.face();
        // Counter-clockwise in (u, v) faces along u x v; flip for faces that point the other way
        final int[] uDir = new int[3];
        final int[] vDir = new int[3];
        uDir[face.getUAxis()] = 1;
        vDir[face.getVAxis()] = 1;
        final boolean reverse =
                Vec.of(uDir).cross(Vec.of(vDir)).get(face.getAxis()) != face.getSign();
        for (Rect rect : rects) {
            final List<int[]> outline = outline(rect, corners);
            if (reverse) {
                Collections.reverse(outline);
            }
            final FaceKey key = rect.key();
            final MeshBuffer buffer = buffers[key.slot()];
            final double[] normal = new double[3];
            normal[face.getAxis()] = face.getSign();
            final double[][] frame = frame(key.uvFace());
            final int[] indices = new int[outline.size()];
            for (int i = 0; i < outline.size(); ++i) {
                final int[] uv = outline.get(i);
                final double[] position = new double[3];
                position[face.getAxis()] = where.plane() * METERS_PER_UNIT;
                position[face.getUAxis()] = uv[0] * METERS_PER_UNIT;
                position[face.getVAxis()] = uv[1] * METERS_PER_UNIT;
                indices[i] =
                        buffer.vertex(
                                position,
                                normal,
                                frame[0],
                                frame[1],
                                textureCoordinates(
                                        key.uvFace(), position, key.uvOrigin(), key.uvScale()));
            }
            final int before = buffer.triangleCount();
            triangulate(buffer, indices, outline);
            partTriangles[rect.part() - 1] += buffer.triangleCount() - before;
        }
    }

    /**
     * Pack a (u, v) point into a long.
     *
     * @param u U.
     * @param v V.
     * @return The key.
     */
    private static long pack(int u, int v) {
        return ((long) u << 32) | (v & 0xFFFFFFFFL);
    }

    /**
     * A rectangle's outline, counter-clockwise in (u, v), with every corner of another rectangle
     * that lies inside one of its edges added.
     *
     * @param rect The rectangle.
     * @param corners Every rectangle corner on the plane, when sealing.
     * @return The outline points, u and v in units.
     */
    private static List<int[]> outline(@NonNull Rect rect, @NonNull List<long[]> corners) {
        final List<int[]> bottom = new ArrayList<>();
        final List<int[]> right = new ArrayList<>();
        final List<int[]> top = new ArrayList<>();
        final List<int[]> left = new ArrayList<>();
        for (long[] corner : corners) {
            final int u = (int) corner[0];
            final int v = (int) corner[1];
            final boolean insideU = u > rect.u0 && u < rect.u1;
            final boolean insideV = v > rect.v0 && v < rect.v1;
            if (insideU && v == rect.v0) {
                bottom.add(new int[] {u, v});
            } else if (insideU && v == rect.v1) {
                top.add(new int[] {u, v});
            } else if (insideV && u == rect.u1) {
                right.add(new int[] {u, v});
            } else if (insideV && u == rect.u0) {
                left.add(new int[] {u, v});
            }
        }
        bottom.sort(Comparator.comparingInt(p -> p[0]));
        right.sort(Comparator.comparingInt(p -> p[1]));
        top.sort(Comparator.comparingInt((int[] p) -> p[0]).reversed());
        left.sort(Comparator.comparingInt((int[] p) -> p[1]).reversed());
        final List<int[]> outline = new ArrayList<>();
        outline.add(new int[] {rect.u0, rect.v0});
        outline.addAll(bottom);
        outline.add(new int[] {rect.u1, rect.v0});
        outline.addAll(right);
        outline.add(new int[] {rect.u1, rect.v1});
        outline.addAll(top);
        outline.add(new int[] {rect.u0, rect.v1});
        outline.addAll(left);
        return outline;
    }

    /**
     * Triangulate a convex outline whose extra points lie on its edges, with no triangle of zero
     * area: a plain quad splits on its first diagonal; otherwise ears are clipped where they have
     * area and what is left still has some, since points along one edge can't make a triangle.
     *
     * @param buffer Where the triangles go.
     * @param indices The outline's vertex indices, in winding order.
     * @param outline The outline's (u, v) points, for areas.
     */
    private static void triangulate(
            @NonNull MeshBuffer buffer, int @NonNull [] indices, @NonNull List<int[]> outline) {
        if (indices.length == 4) {
            buffer.triangle(indices[0], indices[1], indices[2]);
            buffer.triangle(indices[0], indices[2], indices[3]);
            return;
        }
        final List<Integer> open = new ArrayList<>();
        for (int i = 0; i < indices.length; ++i) {
            open.add(i);
        }
        while (open.size() > 3) {
            boolean clipped = false;
            for (int i = 0; i < open.size() && !clipped; ++i) {
                final int a = open.get((i + open.size() - 1) % open.size());
                final int b = open.get(i);
                final int c = open.get((i + 1) % open.size());
                if (area(outline.get(a), outline.get(b), outline.get(c)) != 0
                        && !collinearWithout(open, i, outline)) {
                    buffer.triangle(indices[a], indices[b], indices[c]);
                    open.remove(i);
                    clipped = true;
                }
            }
            if (!clipped) {
                throw new IllegalStateException(
                        "A face outline has no corner left to clip: "
                                + open.stream().map(i -> Arrays.toString(outline.get(i))).toList());
            }
        }
        buffer.triangle(indices[open.get(0)], indices[open.get(1)], indices[open.get(2)]);
    }

    /**
     * Whether an outline's points, one left out, all lie on one line.
     *
     * @param open The outline's remaining points, as indices into {@code outline}.
     * @param skip The position in {@code open} to leave out.
     * @param outline The points.
     * @return True if what is left has no area.
     */
    private static boolean collinearWithout(
            @NonNull List<Integer> open, int skip, @NonNull List<int[]> outline) {
        final List<int[]> left = new ArrayList<>(open.size() - 1);
        for (int i = 0; i < open.size(); ++i) {
            if (i != skip) {
                left.add(outline.get(open.get(i)));
            }
        }
        for (int i = 2; i < left.size(); ++i) {
            if (area(left.get(0), left.get(1), left.get(i)) != 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Twice the signed area of a triangle in (u, v).
     *
     * @param a The first point.
     * @param b The second point.
     * @param c The third point.
     * @return The doubled area, 0 when the points are in a line.
     */
    private static long area(int @NonNull [] a, int @NonNull [] b, int @NonNull [] c) {
        return (long) (b[0] - a[0]) * (c[1] - a[1]) - (long) (b[1] - a[1]) * (c[0] - a[0]);
    }

    /**
     * The tangent and bitangent of faces that take their texture axes from a direction: the tangent
     * points where u grows, and the bitangent where v shrinks, as the importer's do.
     *
     * @param face The face picking the texture axes.
     * @return The tangent and the bitangent.
     */
    static double[][] frame(@NonNull Face face) {
        final double[] normal = new double[3];
        normal[face.getAxis()] = face.getSign();
        final double[] at = new double[3];
        final double[] base = uvAt(normal, at);
        final double[] tangent = new double[3];
        final double[] bitangent = new double[3];
        for (int axis : new int[] {face.getUAxis(), face.getVAxis()}) {
            at[axis] = 1;
            final double[] moved = uvAt(normal, at);
            at[axis] = 0;
            tangent[axis] = moved[0] - base[0];
            bitangent[axis] = base[1] - moved[1];
        }
        return new double[][] {tangent, bitangent};
    }

    /**
     * Unwrapped texture coordinates at a point.
     *
     * @param normal The direction picking the axes.
     * @param position The point, in meters.
     * @return U and v.
     */
    private static double[] uvAt(double @NonNull [] normal, double @NonNull [] position) {
        final float[] direction = {(float) normal[0], (float) normal[1], (float) normal[2]};
        final double[] out = new double[2];
        LodTexturing.uv(direction, position, out);
        return out;
    }

    /**
     * A vertex's texture coordinates.
     *
     * @param uvFace The face picking the texture axes.
     * @param position The vertex, in meters.
     * @param origin Where the texture starts, in units.
     * @param scale Texture repeats per meter.
     * @return U and v.
     */
    static double[] textureCoordinates(
            @NonNull Face uvFace, double @NonNull [] position, @NonNull Vec origin, int scale) {
        final double[] normal = new double[3];
        normal[uvFace.getAxis()] = uvFace.getSign();
        final double[] local = {
            position[0] - origin.x() * METERS_PER_UNIT,
            position[1] - origin.y() * METERS_PER_UNIT,
            position[2] - origin.z() * METERS_PER_UNIT
        };
        final double[] uv = uvAt(normal, local);
        // No negative zero, so equal meshes give equal bytes
        return new double[] {uv[0] * scale + 0.0, uv[1] * scale + 0.0};
    }

    /**
     * Write a diagonal plane as quads, one per cell it crosses.
     *
     * @param part The part.
     * @param plane Its plane.
     */
    private void writeDiagonal(@NonNull Part part, @NonNull Plane plane) {
        final Vec u = plane.u();
        final Vec v = plane.v();
        final int[] uSplits = splits(plane.corner(), u);
        final int[] vSplits = splits(plane.corner(), v);
        final int uSteps = steps(u);
        final int vSteps = steps(v);
        final Vec origin = uvOrigin(part);
        final double[] front = unit(plane.normal());
        final double[] back = {-front[0], -front[1], -front[2]};
        final double[][] frontFrame = diagonalFrame(front, u, v);
        final double[][] backFrame = diagonalFrame(back, u, v);
        for (int i = 0; i + 1 < uSplits.length; ++i) {
            for (int j = 0; j + 1 < vSplits.length; ++j) {
                final Vec c00 = at(plane.corner(), u, uSteps, uSplits[i], v, vSteps, vSplits[j]);
                final Vec c10 =
                        at(plane.corner(), u, uSteps, uSplits[i + 1], v, vSteps, vSplits[j]);
                final Vec c11 =
                        at(plane.corner(), u, uSteps, uSplits[i + 1], v, vSteps, vSplits[j + 1]);
                final Vec c01 =
                        at(plane.corner(), u, uSteps, uSplits[i], v, vSteps, vSplits[j + 1]);
                final Vec[] quad = {c00, c10, c11, c01};
                switch (plane.facing()) {
                    case FRONT -> quad(part, quad, front, front, frontFrame, origin, false);
                    case BACK -> quad(part, quad, back, back, backFrame, origin, true);
                    case BOTH -> {
                        quad(part, quad, front, front, frontFrame, origin, false);
                        quad(part, quad, back, front, frontFrame, origin, true);
                    }
                }
            }
        }
    }

    /**
     * Write one quad of a diagonal plane.
     *
     * @param part The part, for its slot.
     * @param corners The corners, counter-clockwise seen from the front.
     * @param normal The face's normal.
     * @param uvNormal The direction picking the texture axes.
     * @param frame The tangent and bitangent.
     * @param origin Where the texture starts.
     * @param reverse Whether to wind it the other way, for the back.
     */
    @SuppressWarnings("java:S107") // A face needs all of these
    private void quad(
            @NonNull Part part,
            @NonNull Vec @NonNull [] corners,
            double @NonNull [] normal,
            double @NonNull [] uvNormal,
            double @NonNull [][] frame,
            @NonNull Vec origin,
            boolean reverse) {
        final Face facing = nearestFace(normal);
        final MeshBuffer buffer = buffers[slotIndex(part, part.slotOf(facing))];
        partTriangles[parts.parts().indexOf(part)] += 2;
        final int[] indices = new int[4];
        for (int i = 0; i < 4; ++i) {
            final Vec corner = corners[reverse ? 3 - i : i];
            final double[] position = {
                corner.x() * METERS_PER_UNIT,
                corner.y() * METERS_PER_UNIT,
                corner.z() * METERS_PER_UNIT
            };
            final double[] local = {
                position[0] - origin.x() * METERS_PER_UNIT,
                position[1] - origin.y() * METERS_PER_UNIT,
                position[2] - origin.z() * METERS_PER_UNIT
            };
            final double[] uv = uvAt(uvNormal, local);
            indices[i] =
                    buffer.vertex(
                            position,
                            normal,
                            frame[0],
                            frame[1],
                            new double[] {uv[0] + 0.0, uv[1] + 0.0});
        }
        buffer.triangle(indices[0], indices[1], indices[2]);
        buffer.triangle(indices[0], indices[2], indices[3]);
    }

    /**
     * The face a direction points along most, by {@link LodTexturing#axis}'s rule.
     *
     * @param direction The direction.
     * @return The face.
     */
    private static Face nearestFace(double @NonNull [] direction) {
        final float[] asFloat = {(float) direction[0], (float) direction[1], (float) direction[2]};
        final int axis = LodTexturing.axis(asFloat);
        return Face.of(axis, direction[axis] > 0 ? 1 : -1);
    }

    /**
     * The tangent frame of a diagonal plane's faces.
     *
     * @param uvNormal The direction picking the texture axes.
     * @param u The plane's first edge.
     * @param v Its second edge.
     * @return The unit tangent and bitangent.
     */
    private static double[][] diagonalFrame(
            double @NonNull [] uvNormal, @NonNull Vec u, @NonNull Vec v) {
        final double[] du = unit(u);
        final double[] dv = unit(v);
        final double[] base = uvAt(uvNormal, new double[3]);
        final double[] alongU = uvAt(uvNormal, du);
        final double[] alongV = uvAt(uvNormal, dv);
        final double[] tangent = new double[3];
        final double[] bitangent = new double[3];
        for (int axis = 0; axis < 3; ++axis) {
            tangent[axis] = du[axis] * (alongU[0] - base[0]) + dv[axis] * (alongV[0] - base[0]);
            bitangent[axis] = du[axis] * (base[1] - alongU[1]) + dv[axis] * (base[1] - alongV[1]);
        }
        return new double[][] {normalize(tangent), normalize(bitangent)};
    }

    /**
     * A vector at unit length.
     *
     * @param vector The vector.
     * @return It, scaled to length 1.
     */
    private static double[] unit(@NonNull Vec vector) {
        return normalize(new double[] {vector.x(), vector.y(), vector.z()});
    }

    /**
     * Scale a vector to length 1 in place.
     *
     * @param vector The vector, not zero.
     * @return The same array.
     */
    private static double[] normalize(double @NonNull [] vector) {
        final double length =
                Math.sqrt(vector[0] * vector[0] + vector[1] * vector[1] + vector[2] * vector[2]);
        for (int axis = 0; axis < 3; ++axis) {
            vector[axis] /= length;
        }
        return vector;
    }

    /**
     * How many units an edge moves along each axis it moves on.
     *
     * @param edge The edge, along an axis or a diagonal.
     * @return The count.
     */
    private static int steps(@NonNull Vec edge) {
        return Math.max(Math.abs(edge.x()), Math.max(Math.abs(edge.y()), Math.abs(edge.z())));
    }

    /**
     * Where an edge crosses cell boundaries, as steps along it.
     *
     * @param start Where it starts.
     * @param edge The edge.
     * @return 0, every crossing, and the edge's end, in order.
     */
    private static int[] splits(@NonNull Vec start, @NonNull Vec edge) {
        final int length = steps(edge);
        final List<Integer> splits = new ArrayList<>();
        splits.add(0);
        for (int step = 1; step < length; ++step) {
            for (int axis = 0; axis < 3; ++axis) {
                final int move = Integer.signum(edge.get(axis));
                if (move != 0
                        && Math.floorMod(start.get(axis) + move * step, Grid.UNITS_PER_CELL) == 0) {
                    splits.add(step);
                    break;
                }
            }
        }
        splits.add(length);
        return splits.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * A point on a plane.
     *
     * @param corner The plane's corner.
     * @param u Its first edge.
     * @param uSteps The first edge's step count.
     * @param i Steps along it.
     * @param v Its second edge.
     * @param vSteps The second edge's step count.
     * @param j Steps along it.
     * @return The point, in units.
     */
    @SuppressWarnings("java:S107") // A point on a plane needs all of these
    private static Vec at(
            @NonNull Vec corner,
            @NonNull Vec u,
            int uSteps,
            int i,
            @NonNull Vec v,
            int vSteps,
            int j) {
        return corner.plus(
                new Vec(
                        u.x() / uSteps * i + v.x() / vSteps * j,
                        u.y() / uSteps * i + v.y() / vSteps * j,
                        u.z() / uSteps * i + v.z() / vSteps * j));
    }

    /**
     * The finest grid step any part uses: a step, or a finer voxel part's voxel.
     *
     * @return The step, in units.
     */
    private int finestStep() {
        int finest = Grid.UNITS_PER_STEP;
        for (Part part : parts.parts()) {
            if (part.shape() instanceof VoxelGrid grid) {
                finest = Math.min(finest, Grid.voxelSize(grid.getResolution()));
            }
        }
        return finest;
    }

    /**
     * Put the slots' triangles together into one mesh.
     *
     * @return The mesh.
     */
    private BuiltMesh finish() {
        int vertexCount = 0;
        int triangleCount = 0;
        for (MeshBuffer buffer : buffers) {
            vertexCount += buffer.vertexCount();
            triangleCount += buffer.triangleCount();
        }
        if (triangleCount == 0) {
            throw new GridException("the model has no faces");
        }
        final float[] vertices = new float[vertexCount * MeshBuffer.STRIDE];
        final int[] indices = new int[triangleCount * 3];
        final List<SlotSection.Slot> slots = new ArrayList<>(buffers.length);
        int firstVertex = 0;
        int firstTriangle = 0;
        for (int slot = 0; slot < buffers.length; ++slot) {
            final MeshBuffer buffer = buffers[slot];
            buffer.copyVertices(vertices, firstVertex * MeshBuffer.STRIDE);
            buffer.copyIndices(indices, firstTriangle * 3, firstVertex);
            slots.add(
                    new SlotSection.Slot(
                            slotNames.get(slot), firstTriangle, buffer.triangleCount()));
            firstVertex += buffer.vertexCount();
            firstTriangle += buffer.triangleCount();
        }
        final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        // Checked against the finest grid a part uses: 1/16 m, or a finer voxel part's
        final int stepsPerMeter = Grid.UNITS_PER_METER / finestStep();
        int offGrid = 0;
        final BitSet free = new BitSet();
        int slotStart = 0;
        for (int slot = 0; slot < buffers.length; ++slot) {
            final int start = slotStart;
            freeVertices[slot].stream().forEach(v -> free.set(start + v));
            slotStart += buffers[slot].vertexCount();
        }
        for (int v = 0; v < vertexCount; ++v) {
            final int base = v * MeshBuffer.STRIDE;
            final Vector3f position =
                    new Vector3f(vertices[base], vertices[base + 1], vertices[base + 2]);
            min.min(position);
            max.max(position);
            if (!free.get(v)
                    && (!MeshExport.onGrid(position.x, stepsPerMeter)
                            || !MeshExport.onGrid(position.y, stepsPerMeter)
                            || !MeshExport.onGrid(position.z, stepsPerMeter))) {
                ++offGrid;
            }
        }
        final MeshData mesh =
                new MeshData(min, max, vertexCount, vertices, indices, 0, new byte[0]);
        final Map<String, Integer> costs = new LinkedHashMap<>();
        for (int i = 0; i < partTriangles.length; ++i) {
            costs.put(parts.parts().get(i).name(), partTriangles[i]);
        }
        return new BuiltMesh(mesh, slots, new ArrayList<>(warnings), offGrid, finestStep(), costs);
    }
}
