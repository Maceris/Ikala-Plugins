package com.ikalagaming.converter.modelgraph.mesh;

import com.ikalagaming.converter.modelgraph.field.Aabb;
import com.ikalagaming.converter.modelgraph.field.Sdf;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.lod.LodMesh;
import com.ikalagaming.graphics.lod.Simplifier;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Meshes a signed distance field by surface nets: a vertex in each grid cell the surface passes
 * through, at the mean of where the surface crosses the cell's edges, pulled onto the surface, and
 * a quad across each grid edge the surface crosses. The grid's lines are evenly spaced, with more
 * lines through finer boxes, so the mesh stays one closed surface however the spacing changes.
 * Boxes of cells the surface can't reach, judged by the field's distance at their middle, are
 * skipped, so the work goes as the surface's area rather than the volume.
 *
 * <p>The quads are then reduced by Ikala-Graphics' quadric simplifier, up to an error in meters;
 * vertices in finer boxes are kept as they are, and borders between slots only slide along
 * themselves. Each triangle takes the slot the field gives at its middle.
 */
public final class FieldMesher {
    /** The most lines along an axis. */
    public static final int MAX_LINES = 8192;

    /** The most cells the surface may pass through. */
    public static final int MAX_SURFACE_CELLS = 4_000_000;

    /** Cells along each axis of a box small enough to sample whole. */
    private static final int LEAF = 8;

    /** Floats per vertex. */
    private static final int STRIDE = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Lines closer than this part of the finer spacing are the same line. */
    private static final double SAME_LINE = 0.25;

    /**
     * A box meshed at a finer spacing.
     *
     * @param box The box, in meters.
     * @param spacing Its spacing, in meters.
     */
    public record Finer(@NonNull Aabb box, double spacing) {}

    /**
     * How to mesh.
     *
     * @param spacing The grid's spacing, in meters.
     * @param finer Boxes meshed finer.
     * @param error How far, in meters, reducing may move the surface; 0 not to reduce.
     */
    public record Settings(double spacing, @NonNull List<Finer> finer, double error) {
        /**
         * Check the settings.
         *
         * @param spacing The spacing.
         * @param finer The finer boxes.
         * @param error The error.
         */
        public Settings {
            if (spacing <= 0 || !Double.isFinite(spacing)) {
                throw new IllegalArgumentException("A mesh's spacing is above 0");
            }
            for (Finer box : finer) {
                if (box.spacing() <= 0 || box.spacing() >= spacing) {
                    throw new IllegalArgumentException(
                            "A finer box's spacing is above 0 and below the mesh's " + spacing);
                }
                if (box.box().isEmpty()) {
                    throw new IllegalArgumentException("A finer box has no room");
                }
            }
            if (error < 0 || !Double.isFinite(error)) {
                throw new IllegalArgumentException("A mesh's error is 0 or more");
            }
            finer = List.copyOf(finer);
        }
    }

    /**
     * A meshed field.
     *
     * @param data The vertices and triangles, in meters, sorted by slot.
     * @param slots Each slot's run of triangles, in the model's slot order.
     * @param surfaceCells How many cells the surface passed through, before reducing.
     */
    public record Result(
            @NonNull MeshData data, @NonNull List<SlotSection.Slot> slots, int surfaceCells) {}

    /** The field. */
    private final Sdf field;

    /** The model's slots. */
    private final List<String> slots;

    /** The settings. */
    private final Settings settings;

    /** Where the grid's lines are along each axis, in meters, ascending. */
    private final double[][] lines = new double[3][];

    /** Vertex positions, x, y, z in meters. */
    private double[] positions = new double[3 * 1024];

    /** How many vertices there are. */
    private int vertexCount;

    /** The vertex in each cell the surface passes through, by the cell's key. */
    private final LongIntMap cellVertex = new LongIntMap(1024);

    /** Quads, four cell keys each, wound outward. */
    private long[] quads = new long[4 * 1024];

    /** How many quads there are. */
    private int quadCount;

    /**
     * Set up a mesher.
     *
     * @param field The field.
     * @param slots The model's slots.
     * @param settings How to mesh.
     */
    private FieldMesher(Sdf field, List<String> slots, Settings settings) {
        this.field = field;
        this.slots = slots;
        this.settings = settings;
    }

    /**
     * Mesh a field.
     *
     * @param field The field.
     * @param slots The model's slots, which the field's slots must be among; an empty slot is the
     *     first.
     * @param settings How to mesh.
     * @return The mesh.
     * @throws IllegalArgumentException If the field is empty, there would be too many lines or
     *     cells, or a slot isn't the model's.
     */
    public static Result mesh(
            @NonNull Sdf field, @NonNull List<String> slots, @NonNull Settings settings) {
        if (slots.isEmpty()) {
            throw new IllegalArgumentException("A mesh needs at least one slot");
        }
        final FieldMesher mesher = new FieldMesher(field, slots, settings);
        mesher.placeLines();
        mesher.visit(
                new int[3],
                new int[] {
                    mesher.lines[0].length - 1,
                    mesher.lines[1].length - 1,
                    mesher.lines[2].length - 1
                });
        if (mesher.quadCount == 0) {
            throw new IllegalArgumentException("The field has no surface to mesh");
        }
        return mesher.finish();
    }

    /** Place the grid's lines: evenly through the field's box, grown, and finer through boxes. */
    private void placeLines() {
        final Aabb bounds = field.bounds();
        if (bounds.isEmpty()) {
            throw new IllegalArgumentException("The field has no surface to mesh");
        }
        final double h = settings.spacing();
        // Two spacings of room keep the box's own faces outside the surface
        final Aabb box = bounds.grow(2 * h);
        for (int axis = 0; axis < 3; ++axis) {
            final double low = box.min(axis);
            final long count = (long) Math.ceil((box.max(axis) - low) / h);
            if (count + 1 > MAX_LINES) {
                throw new IllegalArgumentException(
                        "The field is "
                                + (count * h)
                                + " m across, too many spacings of "
                                + h
                                + " m");
            }
            final List<double[]> runs = new ArrayList<>();
            runs.add(new double[] {low, h, count});
            for (Finer finer : settings.finer()) {
                final double from = Math.max(finer.box().min(axis), low);
                final double to = Math.min(finer.box().max(axis), low + count * h);
                if (to > from) {
                    final long steps = (long) Math.ceil((to - from) / finer.spacing());
                    if (steps + 1 > MAX_LINES) {
                        throw new IllegalArgumentException(
                                "A finer box is too large for its spacing of "
                                        + finer.spacing()
                                        + " m");
                    }
                    runs.add(new double[] {from, finer.spacing(), steps});
                }
            }
            lines[axis] = merge(runs);
            if (lines[axis].length > MAX_LINES) {
                throw new IllegalArgumentException("The finer boxes make too many grid lines");
            }
        }
    }

    /**
     * Merge runs of evenly spaced lines, dropping lines too near one already kept.
     *
     * @param runs Each run's start, spacing and steps.
     * @return The lines, ascending.
     */
    private static double[] merge(List<double[]> runs) {
        int total = 0;
        for (double[] run : runs) {
            total += (int) run[2] + 1;
        }
        final double[] all = new double[total];
        final double[] near = new double[total];
        int at = 0;
        for (double[] run : runs) {
            for (int i = 0; i <= (int) run[2]; ++i) {
                all[at] = run[0] + i * run[1];
                near[at++] = run[1] * SAME_LINE;
            }
        }
        final Integer[] order = new Integer[total];
        for (int i = 0; i < total; ++i) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> Double.compare(all[a], all[b]));
        final double[] kept = new double[total];
        int count = 0;
        // The box's first and last lines stay, and so does every line not too near the last kept
        final double last = all[(int) runs.getFirst()[2]];
        for (int i : order) {
            if (all[i] > last) {
                continue;
            }
            if (count == 0 || all[i] - kept[count - 1] > near[i]) {
                kept[count++] = all[i];
            }
        }
        if (kept[count - 1] < last) {
            kept[count - 1] = last;
        }
        return Arrays.copyOf(kept, count);
    }

    /**
     * The key of a cell or grid point.
     *
     * @param x Its x index.
     * @param y Its y index.
     * @param z Its z index.
     * @return The key.
     */
    private static long key(int x, int y, int z) {
        return ((long) x << 42) | ((long) y << 21) | z;
    }

    /**
     * Visit a box of cells, skipping it if the surface can't reach it, sampling it if it is small
     * and splitting it otherwise.
     *
     * @param lo The first cell along each axis.
     * @param hi One past the last cell.
     */
    private void visit(int[] lo, int[] hi) {
        final double[] middle = new double[3];
        double half = 0;
        for (int axis = 0; axis < 3; ++axis) {
            final double a = lines[axis][lo[axis]];
            final double b = lines[axis][hi[axis]];
            middle[axis] = (a + b) / 2;
            half += (b - a) * (b - a) / 4;
        }
        half = Math.sqrt(half);
        if (Math.abs(field.distance(middle[0], middle[1], middle[2])) > half) {
            return;
        }
        if (hi[0] - lo[0] <= LEAF && hi[1] - lo[1] <= LEAF && hi[2] - lo[2] <= LEAF) {
            sample(lo, hi);
            return;
        }
        final int[] split = new int[3];
        for (int axis = 0; axis < 3; ++axis) {
            split[axis] = hi[axis] - lo[axis] > LEAF ? (lo[axis] + hi[axis]) / 2 : hi[axis];
        }
        for (int corner = 0; corner < 8; ++corner) {
            final int[] a = new int[3];
            final int[] b = new int[3];
            boolean empty = false;
            for (int axis = 0; axis < 3; ++axis) {
                final boolean high = (corner >> axis & 1) == 1;
                a[axis] = high ? split[axis] : lo[axis];
                b[axis] = high ? hi[axis] : split[axis];
                empty |= a[axis] >= b[axis];
            }
            if (!empty) {
                visit(a, b);
            }
        }
    }

    /**
     * Sample a small box of cells: a vertex for each cell the surface passes through, and a quad
     * for each crossed edge starting at one of the box's own grid points.
     *
     * @param lo The first cell along each axis.
     * @param hi One past the last cell.
     */
    private void sample(int[] lo, int[] hi) {
        final int nx = hi[0] - lo[0] + 1;
        final int ny = hi[1] - lo[1] + 1;
        final int nz = hi[2] - lo[2] + 1;
        final double[] values = new double[nx * ny * nz];
        for (int z = 0; z < nz; ++z) {
            for (int y = 0; y < ny; ++y) {
                for (int x = 0; x < nx; ++x) {
                    values[(z * ny + y) * nx + x] =
                            field.distance(
                                    lines[0][lo[0] + x], lines[1][lo[1] + y], lines[2][lo[2] + z]);
                }
            }
        }
        for (int z = 0; z < nz - 1; ++z) {
            for (int y = 0; y < ny - 1; ++y) {
                for (int x = 0; x < nx - 1; ++x) {
                    cell(values, nx, ny, lo, x, y, z);
                }
            }
        }
        // Edges from this box's grid points, which no other box has
        final int[] at = new int[3];
        for (int z = 0; z < nz - 1; ++z) {
            for (int y = 0; y < ny - 1; ++y) {
                for (int x = 0; x < nx - 1; ++x) {
                    final boolean inside = values[(z * ny + y) * nx + x] < 0;
                    at[0] = lo[0] + x;
                    at[1] = lo[1] + y;
                    at[2] = lo[2] + z;
                    if (inside != (values[(z * ny + y) * nx + x + 1] < 0)) {
                        quad(at, 0, inside);
                    }
                    if (inside != (values[(z * ny + y + 1) * nx + x] < 0)) {
                        quad(at, 1, inside);
                    }
                    if (inside != (values[((z + 1) * ny + y) * nx + x] < 0)) {
                        quad(at, 2, inside);
                    }
                }
            }
        }
    }

    /**
     * Place a cell's vertex if the surface passes through it.
     *
     * @param values The box's samples.
     * @param nx The box's grid points along x.
     * @param ny Along y.
     * @param lo The box's first cell.
     * @param x The cell's x in the box.
     * @param y Its y.
     * @param z Its z.
     */
    private void cell(double[] values, int nx, int ny, int[] lo, int x, int y, int z) {
        final double[] corner = new double[8];
        int inside = 0;
        for (int c = 0; c < 8; ++c) {
            corner[c] = values[((z + (c >> 2 & 1)) * ny + y + (c >> 1 & 1)) * nx + x + (c & 1)];
            if (corner[c] < 0) {
                ++inside;
            }
        }
        if (inside == 0 || inside == 8) {
            return;
        }
        final int gx = lo[0] + x;
        final int gy = lo[1] + y;
        final int gz = lo[2] + z;
        final double[] low = {lines[0][gx], lines[1][gy], lines[2][gz]};
        final double[] size = {
            lines[0][gx + 1] - low[0], lines[1][gy + 1] - low[1], lines[2][gz + 1] - low[2]
        };
        // The mean of the crossings on the cell's twelve edges, in the cell's 0..1 space
        final double[] sum = new double[3];
        int crossings = 0;
        for (int c = 0; c < 8; ++c) {
            for (int axis = 0; axis < 3; ++axis) {
                if ((c >> axis & 1) == 1) {
                    continue;
                }
                final int d = c | 1 << axis;
                if (corner[c] < 0 == corner[d] < 0) {
                    continue;
                }
                final double t = corner[c] / (corner[c] - corner[d]);
                for (int b = 0; b < 3; ++b) {
                    sum[b] += b == axis ? t : c >> b & 1;
                }
                ++crossings;
            }
        }
        final double[] p = new double[3];
        for (int b = 0; b < 3; ++b) {
            p[b] = low[b] + size[b] * sum[b] / crossings;
        }
        pull(p, low, size);
        if ((vertexCount + 1) * 3 > positions.length) {
            positions = Arrays.copyOf(positions, positions.length * 2);
        }
        System.arraycopy(p, 0, positions, vertexCount * 3, 3);
        cellVertex.put(key(gx, gy, gz), vertexCount++);
        if (vertexCount > MAX_SURFACE_CELLS) {
            throw new IllegalArgumentException(
                    "The surface passes through over "
                            + MAX_SURFACE_CELLS
                            + " cells; use a larger spacing");
        }
    }

    /**
     * Pull a point onto the surface along the field's gradient, staying in its cell.
     *
     * @param p The point, changed in place.
     * @param low The cell's low corner.
     * @param size The cell's size.
     */
    private void pull(double[] p, double[] low, double[] size) {
        final double[] gradient = gradient(p, Math.min(size[0], Math.min(size[1], size[2])) / 4);
        final double squared =
                gradient[0] * gradient[0] + gradient[1] * gradient[1] + gradient[2] * gradient[2];
        if (squared <= 1e-12) {
            return;
        }
        final double d = field.distance(p[0], p[1], p[2]) / squared;
        for (int b = 0; b < 3; ++b) {
            p[b] = Math.clamp(p[b] - d * gradient[b], low[b], low[b] + size[b]);
        }
    }

    /**
     * The field's gradient by central differences.
     *
     * @param p Where.
     * @param step The difference step.
     * @return The gradient.
     */
    private double[] gradient(double[] p, double step) {
        final double[] g = new double[3];
        final double[] q = p.clone();
        for (int b = 0; b < 3; ++b) {
            q[b] = p[b] + step;
            final double high = field.distance(q[0], q[1], q[2]);
            q[b] = p[b] - step;
            final double lowValue = field.distance(q[0], q[1], q[2]);
            q[b] = p[b];
            g[b] = (high - lowValue) / (2 * step);
        }
        return g;
    }

    /**
     * Record the quad across a crossed edge: the four cells around it, wound so the quad faces from
     * inside to outside.
     *
     * @param at The edge's lower grid point.
     * @param axis The edge's axis.
     * @param inside Whether the lower point is inside.
     */
    private void quad(int[] at, int axis, boolean inside) {
        final int u = (axis + 1) % 3;
        final int v = (axis + 2) % 3;
        // Counter-clockwise seen from +axis, as u then v turn
        final int[][] around = {{-1, -1}, {0, -1}, {0, 0}, {-1, 0}};
        if ((quadCount + 1) * 4 > quads.length) {
            quads = Arrays.copyOf(quads, quads.length * 2);
        }
        for (int i = 0; i < 4; ++i) {
            final int[] around1 = around[inside ? i : 3 - i];
            final int[] c = at.clone();
            c[u] += around1[0];
            c[v] += around1[1];
            quads[quadCount * 4 + i] = key(c[0], c[1], c[2]);
        }
        ++quadCount;
    }

    /**
     * Make triangles from the quads, reduce them, and lay them out by slot.
     *
     * @return The mesh.
     */
    private Result finish() {
        final Aabb box = field.bounds().grow(2 * settings.spacing());
        final double[] origin = {box.min(0), box.min(1), box.min(2)};
        final LodMesh.Builder builder = LodMesh.builder(origin);
        final int[] welded = new int[vertexCount];
        for (int v = 0; v < vertexCount; ++v) {
            welded[v] =
                    builder.vertex(
                            (float) (positions[v * 3] - origin[0]),
                            (float) (positions[v * 3 + 1] - origin[1]),
                            (float) (positions[v * 3 + 2] - origin[2]));
            if (inFiner(positions, v * 3)) {
                builder.lock(welded[v]);
            }
        }
        final int[] corners = new int[4];
        for (int q = 0; q < quadCount; ++q) {
            for (int i = 0; i < 4; ++i) {
                final int vertex = cellVertex.get(quads[q * 4 + i]);
                if (vertex == LongIntMap.MISSING) {
                    throw new IllegalStateException("A crossed edge has a cell with no vertex");
                }
                corners[i] = vertex;
            }
            // Split along the shorter diagonal
            if (squaredDistance(corners[0], corners[2])
                    <= squaredDistance(corners[1], corners[3])) {
                triangle(builder, welded, corners[0], corners[1], corners[2]);
                triangle(builder, welded, corners[0], corners[2], corners[3]);
            } else {
                triangle(builder, welded, corners[0], corners[1], corners[3]);
                triangle(builder, welded, corners[1], corners[2], corners[3]);
            }
        }
        LodMesh mesh = builder.build();
        if (settings.error() > 0) {
            Simplifier.Options options =
                    new Simplifier.Options(
                            0,
                            0,
                            settings.error(),
                            false,
                            new long[0],
                            new long[0],
                            new int[0],
                            new double[0],
                            new long[0],
                            new int[0][],
                            (a, b) -> false);
            final long[] seams = seams(mesh);
            if (seams.length > 0) {
                options = options.followingSeams(seams);
            }
            mesh = Simplifier.simplify(mesh, options).mesh();
        }
        return layOut(mesh, origin);
    }

    /**
     * Add a triangle with the slot the field gives at its middle.
     *
     * @param builder The mesh being built.
     * @param welded Each vertex's index in it.
     * @param a The first corner.
     * @param b The second.
     * @param c The third.
     */
    private void triangle(LodMesh.Builder builder, int[] welded, int a, int b, int c) {
        final double x = (positions[a * 3] + positions[b * 3] + positions[c * 3]) / 3;
        final double y = (positions[a * 3 + 1] + positions[b * 3 + 1] + positions[c * 3 + 1]) / 3;
        final double z = (positions[a * 3 + 2] + positions[b * 3 + 2] + positions[c * 3 + 2]) / 3;
        builder.triangle(welded[a], welded[b], welded[c], slotNumber(field.slot(x, y, z)));
    }

    /**
     * A slot's place among the model's.
     *
     * @param slot The slot, or empty for the first.
     * @return Its index.
     */
    private int slotNumber(String slot) {
        if (slot == null || slot.isEmpty()) {
            return 0;
        }
        final int index = slots.indexOf(slot);
        if (index < 0) {
            throw new IllegalArgumentException(
                    "The field's slot " + slot + " is not one of the model's slots " + slots);
        }
        return index;
    }

    /**
     * Whether a point lies in a finer box.
     *
     * @param p Points, x, y, z.
     * @param at Where the point starts.
     * @return Whether it does.
     */
    private boolean inFiner(double[] p, int at) {
        for (Finer finer : settings.finer()) {
            if (finer.box().distance(p[at], p[at + 1], p[at + 2]) <= 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * The squared distance between two vertices.
     *
     * @param a One.
     * @param b The other.
     * @return The squared distance.
     */
    private double squaredDistance(int a, int b) {
        double sum = 0;
        for (int i = 0; i < 3; ++i) {
            final double d = positions[a * 3 + i] - positions[b * 3 + i];
            sum += d * d;
        }
        return sum;
    }

    /**
     * The edges between triangles of different slots.
     *
     * @param mesh The mesh.
     * @return The edges, packed lower vertex first, sorted.
     */
    private static long[] seams(LodMesh mesh) {
        final Map<Long, Integer> first = new HashMap<>();
        final List<Long> seams = new ArrayList<>();
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            for (int c = 0; c < 3; ++c) {
                final int a = mesh.corner(t, c);
                final int b = mesh.corner(t, (c + 1) % 3);
                final long edge = LongIntMap.pair(Math.min(a, b), Math.max(a, b));
                final Integer other = first.putIfAbsent(edge, mesh.material(t));
                if (other != null && other != mesh.material(t)) {
                    seams.add(edge);
                }
            }
        }
        return seams.stream().mapToLong(Long::longValue).sorted().distinct().toArray();
    }

    /**
     * Write the mesh out, triangles sorted by slot, each vertex with the field's normal.
     *
     * @param mesh The mesh.
     * @param origin Where its positions are measured from.
     * @return The result.
     */
    private Result layOut(LodMesh mesh, double[] origin) {
        final int n = mesh.getVertexCount();
        final float[] data = new float[n * STRIDE];
        final Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
        final double step = settings.spacing() / 8;
        for (int v = 0; v < n; ++v) {
            final double[] p = {
                mesh.position(v, 0) + origin[0],
                mesh.position(v, 1) + origin[1],
                mesh.position(v, 2) + origin[2]
            };
            final double[] normal = normalized(gradient(p, step));
            final double[] tangent = tangent(normal);
            final double[] bitangent = cross(normal, tangent);
            int at = v * STRIDE;
            for (double[] values : new double[][] {p, normal, tangent, bitangent}) {
                for (double value : values) {
                    data[at++] = (float) value;
                }
            }
            // Texture coordinates come from unwrapping later
            min.min(new Vector3f((float) p[0], (float) p[1], (float) p[2]));
            max.max(new Vector3f((float) p[0], (float) p[1], (float) p[2]));
        }
        final int[] counts = new int[slots.size()];
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            ++counts[mesh.material(t)];
        }
        final int[] start = new int[slots.size()];
        for (int s = 1; s < slots.size(); ++s) {
            start[s] = start[s - 1] + counts[s - 1];
        }
        final int[] indices = new int[mesh.getTriangleCount() * 3];
        final int[] next = start.clone();
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            final int at = next[mesh.material(t)]++ * 3;
            for (int c = 0; c < 3; ++c) {
                indices[at + c] = mesh.corner(t, c);
            }
        }
        final List<SlotSection.Slot> ranges = new ArrayList<>();
        for (int s = 0; s < slots.size(); ++s) {
            ranges.add(new SlotSection.Slot(slots.get(s), start[s], counts[s]));
        }
        final MeshData meshData = new MeshData(min, max, n, data, indices, 0, new byte[0]);
        return new Result(meshData, ranges, vertexCount);
    }

    /**
     * A unit vector, or +y if it is zero.
     *
     * @param v The vector.
     * @return It, unit length.
     */
    private static double[] normalized(double[] v) {
        final double length = Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (length <= 1e-12) {
            return new double[] {0, 1, 0};
        }
        return new double[] {v[0] / length, v[1] / length, v[2] / length};
    }

    /**
     * A unit vector square to a normal.
     *
     * @param normal The normal.
     * @return The tangent.
     */
    private static double[] tangent(double[] normal) {
        final double[] other =
                Math.abs(normal[0]) < 0.9 ? new double[] {1, 0, 0} : new double[] {0, 1, 0};
        return normalized(cross(other, normal));
    }

    /**
     * A cross product.
     *
     * @param a The first vector.
     * @param b The second.
     * @return a x b.
     */
    private static double[] cross(double[] a, double[] b) {
        return new double[] {
            a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
        };
    }
}
