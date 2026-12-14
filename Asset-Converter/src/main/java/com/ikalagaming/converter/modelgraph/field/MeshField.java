package com.ikalagaming.converter.modelgraph.field;

import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The exact signed distance to a closed triangle mesh, like the mannequin's slots for the Body
 * node. The nearest triangle is found through a tree of boxes, and the sign comes from the
 * angle-weighted pseudonormal of the nearest feature (face, edge or corner), as Bærentzen and Aanæs
 * show in <i>Signed Distance Computation Using the Angle Weighted Pseudonormal</i> (2005): exact
 * for a closed mesh that doesn't cross itself.
 *
 * <p>Open edges can be capped first ({@link #capped}): each loop of edges only one triangle uses
 * gets a fan of triangles from its middle, as a slot's skin is open at its seams.
 */
public final class MeshField implements Sdf {
    /** Triangles in a leaf of the tree. */
    private static final int LEAF = 4;

    /** Positions nearer than this, in meters, are welded. */
    public static final double WELD = 1e-5;

    /** The closed mesh. */
    private final Surface surface;

    /** The slot it gives. */
    private final String slot;

    /**
     * A closed mesh ready for distance queries, which fields of several slots can share.
     *
     * @param positions Welded positions, x, y, z.
     * @param triangles Triangles, three corners each, wound counter-clockwise from outside.
     * @param normals Each triangle's unit normal.
     * @param edgeNormals Each triangle's three edges' pseudonormals, a to b, b to c, c to a.
     * @param vertexNormals Each vertex's pseudonormal.
     * @param tree The tree's boxes, min x, y, z then max x, y, z each.
     * @param children Each tree node's first child, or for a leaf -(its first place in the order +
     *     1).
     * @param counts Each inner node's second child, or each leaf's triangle count.
     * @param order The triangles in tree order.
     * @param bounds The mesh's box.
     */
    public record Surface(
            double[] positions,
            int[] triangles,
            double[] normals,
            double[] edgeNormals,
            double[] vertexNormals,
            double[] tree,
            int[] children,
            int[] counts,
            int[] order,
            Aabb bounds) {}

    /**
     * A field of a closed mesh.
     *
     * @param surface The mesh.
     * @param slot The slot it gives.
     */
    public MeshField(@NonNull Surface surface, @NonNull String slot) {
        this.surface = surface;
        this.slot = slot;
    }

    /**
     * Make a closed mesh ready for queries.
     *
     * @param positions Positions, x, y, z, welded or not.
     * @param triangles Triangles, three corners each, wound counter-clockwise from outside.
     * @return The surface.
     * @throws IllegalArgumentException If it isn't closed: some edge isn't used once each way.
     */
    public static Surface surface(double @NonNull [] positions, int @NonNull [] triangles) {
        final int[] weld = new int[positions.length / 3];
        final double[] welded = weld(positions, weld);
        final List<int[]> kept = new ArrayList<>();
        for (int t = 0; t < triangles.length; t += 3) {
            final int a = weld[triangles[t]];
            final int b = weld[triangles[t + 1]];
            final int c = weld[triangles[t + 2]];
            if (a != b && b != c && c != a) {
                kept.add(new int[] {a, b, c});
            }
        }
        final int[] tris = new int[kept.size() * 3];
        for (int t = 0; t < kept.size(); ++t) {
            System.arraycopy(kept.get(t), 0, tris, t * 3, 3);
        }
        return build(welded, tris);
    }

    /**
     * A mesh.
     *
     * @param positions Positions, x, y, z.
     * @param triangles Triangles, three corners each.
     */
    public record Triangles(double @NonNull [] positions, int @NonNull [] triangles) {}

    /**
     * Cap a mesh's open edge loops with fans from their middles, so it closes.
     *
     * @param positions Positions, x, y, z.
     * @param triangles Triangles.
     * @return The mesh welded and capped.
     */
    public static Triangles capped(double @NonNull [] positions, int @NonNull [] triangles) {
        final int[] weld = new int[positions.length / 3];
        double[] welded = weld(positions, weld);
        final int[] tris = new int[triangles.length];
        for (int i = 0; i < triangles.length; ++i) {
            tris[i] = weld[triangles[i]];
        }
        // Directed edges used once with no partner the other way are the open edges
        final Map<Long, Integer> directed = new HashMap<>();
        for (int t = 0; t < tris.length; t += 3) {
            for (int c = 0; c < 3; ++c) {
                directed.merge(
                        LongIntMap.pair(tris[t + c], tris[t + (c + 1) % 3]), 1, Integer::sum);
            }
        }
        final Map<Integer, Integer> next = new HashMap<>();
        for (Long edge : directed.keySet()) {
            final int a = (int) (edge >>> 32);
            final int b = (int) (long) edge;
            if (!directed.containsKey(LongIntMap.pair(b, a))) {
                next.put(a, b);
            }
        }
        final List<Integer> extra = new ArrayList<>();
        final List<double[]> middles = new ArrayList<>();
        final int vertices = welded.length / 3;
        while (!next.isEmpty()) {
            final int start = next.keySet().iterator().next();
            final List<Integer> loop = new ArrayList<>();
            int at = start;
            while (next.containsKey(at)) {
                loop.add(at);
                at = next.remove(at);
            }
            final double[] middle = new double[3];
            for (int v : loop) {
                for (int b = 0; b < 3; ++b) {
                    middle[b] += welded[v * 3 + b] / loop.size();
                }
            }
            final int center = vertices + middles.size();
            middles.add(middle);
            for (int i = 0; i < loop.size(); ++i) {
                // The cap runs each open edge the other way
                extra.add(loop.get((i + 1) % loop.size()));
                extra.add(loop.get(i));
                extra.add(center);
            }
        }
        welded = Arrays.copyOf(welded, welded.length + middles.size() * 3);
        for (int i = 0; i < middles.size(); ++i) {
            System.arraycopy(middles.get(i), 0, welded, (vertices + i) * 3, 3);
        }
        final int[] all = Arrays.copyOf(tris, tris.length + extra.size());
        for (int i = 0; i < extra.size(); ++i) {
            all[tris.length + i] = extra.get(i);
        }
        return new Triangles(welded, all);
    }

    /**
     * Weld positions closer than {@link #WELD}.
     *
     * @param positions The positions.
     * @param weld Filled with each position's welded index.
     * @return The welded positions.
     */
    private static double[] weld(double[] positions, int[] weld) {
        final Map<List<Long>, Integer> seen = new HashMap<>();
        final double[] out = new double[positions.length];
        int count = 0;
        for (int v = 0; v < weld.length; ++v) {
            final List<Long> key =
                    List.of(
                            Math.round(positions[v * 3] / WELD),
                            Math.round(positions[v * 3 + 1] / WELD),
                            Math.round(positions[v * 3 + 2] / WELD));
            final Integer known = seen.get(key);
            if (known != null) {
                weld[v] = known;
            } else {
                System.arraycopy(positions, v * 3, out, count * 3, 3);
                seen.put(key, count);
                weld[v] = count++;
            }
        }
        return Arrays.copyOf(out, count * 3);
    }

    /**
     * Work out normals and the tree.
     *
     * @param positions Welded positions.
     * @param triangles Triangles.
     * @return The surface.
     */
    private static Surface build(double[] positions, int[] triangles) {
        final int count = triangles.length / 3;
        if (count == 0) {
            throw new IllegalArgumentException("A mesh field needs triangles");
        }
        // Each directed edge once, with its partner the other way
        final Map<Long, Integer> edges = new HashMap<>();
        for (int t = 0; t < count; ++t) {
            for (int c = 0; c < 3; ++c) {
                final long edge =
                        LongIntMap.pair(triangles[t * 3 + c], triangles[t * 3 + (c + 1) % 3]);
                if (edges.put(edge, t) != null) {
                    throw new IllegalArgumentException(
                            "A mesh field's mesh has an edge used twice the same way");
                }
            }
        }
        final double[] normals = new double[count * 3];
        final double[] vertexNormals = new double[positions.length];
        for (int t = 0; t < count; ++t) {
            final double[] n = faceNormal(positions, triangles, t);
            System.arraycopy(n, 0, normals, t * 3, 3);
            for (int c = 0; c < 3; ++c) {
                final int v = triangles[t * 3 + c];
                final double angle =
                        angle(
                                positions,
                                v,
                                triangles[t * 3 + (c + 1) % 3],
                                triangles[t * 3 + (c + 2) % 3]);
                for (int b = 0; b < 3; ++b) {
                    vertexNormals[v * 3 + b] += angle * n[b];
                }
            }
        }
        final double[] edgeNormals = new double[count * 9];
        for (int t = 0; t < count; ++t) {
            for (int c = 0; c < 3; ++c) {
                final int a = triangles[t * 3 + c];
                final int b = triangles[t * 3 + (c + 1) % 3];
                final Integer other = edges.get(LongIntMap.pair(b, a));
                if (other == null) {
                    throw new IllegalArgumentException(
                            "A mesh field's mesh isn't closed: an edge has one side only");
                }
                for (int k = 0; k < 3; ++k) {
                    edgeNormals[t * 9 + c * 3 + k] = normals[t * 3 + k] + normals[other * 3 + k];
                }
            }
        }
        // The tree: split the longest side at the middle triangle
        final int[] order = new int[count];
        Arrays.setAll(order, i -> i);
        final double[] centers = new double[count * 3];
        for (int t = 0; t < count; ++t) {
            for (int c = 0; c < 3; ++c) {
                for (int b = 0; b < 3; ++b) {
                    centers[t * 3 + b] += positions[triangles[t * 3 + c] * 3 + b] / 3;
                }
            }
        }
        final List<double[]> boxes = new ArrayList<>();
        final List<int[]> links = new ArrayList<>();
        split(positions, triangles, centers, order, 0, count, boxes, links);
        final double[] tree = new double[boxes.size() * 6];
        final int[] children = new int[boxes.size()];
        final int[] counts = new int[boxes.size()];
        for (int i = 0; i < boxes.size(); ++i) {
            System.arraycopy(boxes.get(i), 0, tree, i * 6, 6);
            children[i] = links.get(i)[0];
            counts[i] = links.get(i)[1];
        }
        final Aabb bounds =
                new Aabb(
                        new double[] {tree[0], tree[1], tree[2]},
                        new double[] {tree[3], tree[4], tree[5]});
        return new Surface(
                positions,
                triangles,
                normals,
                edgeNormals,
                vertexNormals,
                tree,
                children,
                counts,
                order,
                bounds);
    }

    /**
     * Build a node of the tree over some triangles.
     *
     * @param positions Positions.
     * @param triangles Triangles.
     * @param centers Triangles' middles.
     * @param order The triangles, reordered in place.
     * @param from The node's first place in the order.
     * @param to One past its last.
     * @param boxes Boxes, added to.
     * @param links Each node's first child or -(first place + 1), and its second child or its
     *     triangle count.
     * @return The node's index.
     */
    private static int split(
            double[] positions,
            int[] triangles,
            double[] centers,
            int[] order,
            int from,
            int to,
            List<double[]> boxes,
            List<int[]> links) {
        final double[] box = {
            Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE,
            -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE
        };
        for (int i = from; i < to; ++i) {
            for (int c = 0; c < 3; ++c) {
                final int v = triangles[order[i] * 3 + c];
                for (int b = 0; b < 3; ++b) {
                    box[b] = Math.min(box[b], positions[v * 3 + b]);
                    box[3 + b] = Math.max(box[3 + b], positions[v * 3 + b]);
                }
            }
        }
        final int index = boxes.size();
        boxes.add(box);
        if (to - from <= LEAF) {
            links.add(new int[] {-(from + 1), to - from});
            return index;
        }
        links.add(new int[] {0, 0});
        int axis = 0;
        for (int b = 1; b < 3; ++b) {
            if (box[3 + b] - box[b] > box[3 + axis] - box[axis]) {
                axis = b;
            }
        }
        final int along = axis;
        final Integer[] part = new Integer[to - from];
        for (int i = from; i < to; ++i) {
            part[i - from] = order[i];
        }
        Arrays.sort(part, (p, q) -> Double.compare(centers[p * 3 + along], centers[q * 3 + along]));
        for (int i = from; i < to; ++i) {
            order[i] = part[i - from];
        }
        final int middle = (from + to) / 2;
        final int first = split(positions, triangles, centers, order, from, middle, boxes, links);
        final int second = split(positions, triangles, centers, order, middle, to, boxes, links);
        links.set(index, new int[] {first, second});
        return index;
    }

    /**
     * A triangle's unit normal.
     *
     * @param positions Positions.
     * @param triangles Triangles.
     * @param t The triangle.
     * @return Its normal.
     */
    private static double[] faceNormal(double[] positions, int[] triangles, int t) {
        final int a = triangles[t * 3] * 3;
        final int b = triangles[t * 3 + 1] * 3;
        final int c = triangles[t * 3 + 2] * 3;
        final double[] u = {
            positions[b] - positions[a],
            positions[b + 1] - positions[a + 1],
            positions[b + 2] - positions[a + 2]
        };
        final double[] v = {
            positions[c] - positions[a],
            positions[c + 1] - positions[a + 1],
            positions[c + 2] - positions[a + 2]
        };
        final double[] n = {
            u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0]
        };
        final double length = Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
        if (length > 0) {
            n[0] /= length;
            n[1] /= length;
            n[2] /= length;
        }
        return n;
    }

    /**
     * The angle at a corner of a triangle.
     *
     * @param positions Positions.
     * @param at The corner.
     * @param b The next corner.
     * @param c The one after.
     * @return The angle, in radians.
     */
    private static double angle(double[] positions, int at, int b, int c) {
        double dot = 0;
        double lu = 0;
        double lv = 0;
        for (int k = 0; k < 3; ++k) {
            final double u = positions[b * 3 + k] - positions[at * 3 + k];
            final double v = positions[c * 3 + k] - positions[at * 3 + k];
            dot += u * v;
            lu += u * u;
            lv += v * v;
        }
        if (lu == 0 || lv == 0) {
            return 0;
        }
        return Math.acos(Math.clamp(dot / Math.sqrt(lu * lv), -1, 1));
    }

    @Override
    public double distance(double x, double y, double z) {
        final Surface s = surface;
        final double[] p = {x, y, z};
        final double[] nearest = new double[3];
        final double[] candidate = new double[3];
        double best = Double.MAX_VALUE;
        int bestTriangle = -1;
        int bestFeature = 0;
        final int[] stack = new int[64];
        int top = 0;
        stack[top++] = 0;
        while (top > 0) {
            final int node = stack[--top];
            if (boxDistance(s.tree(), node, p) >= best) {
                continue;
            }
            if (s.children()[node] < 0) {
                final int first = -s.children()[node] - 1;
                for (int i = first; i < first + s.counts()[node]; ++i) {
                    final int t = s.order()[i];
                    final int feature = closest(s.positions(), s.triangles(), t, p, candidate);
                    final double d = squared(p, candidate);
                    if (d < best) {
                        best = d;
                        bestTriangle = t;
                        bestFeature = feature;
                        System.arraycopy(candidate, 0, nearest, 0, 3);
                    }
                }
                continue;
            }
            final int left = s.children()[node];
            final int right = s.counts()[node];
            // Nearer child last, so it is searched first
            if (boxDistance(s.tree(), left, p) < boxDistance(s.tree(), right, p)) {
                stack[top++] = right;
                stack[top++] = left;
            } else {
                stack[top++] = left;
                stack[top++] = right;
            }
        }
        final double[] normal = pseudonormal(s, bestTriangle, bestFeature);
        final double side =
                (x - nearest[0]) * normal[0]
                        + (y - nearest[1]) * normal[1]
                        + (z - nearest[2]) * normal[2];
        final double d = Math.sqrt(best);
        return side < 0 ? -d : d;
    }

    /**
     * The pseudonormal of a triangle's feature.
     *
     * @param s The surface.
     * @param t The triangle.
     * @param feature 0 for the face, 1 to 3 for corners a to c, 4 to 6 for edges ab, bc, ca.
     * @return The normal, not unit length.
     */
    private static double[] pseudonormal(Surface s, int t, int feature) {
        if (feature == 0) {
            return new double[] {
                s.normals()[t * 3], s.normals()[t * 3 + 1], s.normals()[t * 3 + 2]
            };
        }
        if (feature <= 3) {
            final int v = s.triangles()[t * 3 + feature - 1];
            return new double[] {
                s.vertexNormals()[v * 3], s.vertexNormals()[v * 3 + 1], s.vertexNormals()[v * 3 + 2]
            };
        }
        final int at = t * 9 + (feature - 4) * 3;
        return new double[] {s.edgeNormals()[at], s.edgeNormals()[at + 1], s.edgeNormals()[at + 2]};
    }

    /**
     * The squared distance from a point to a tree node's box.
     *
     * @param tree The boxes.
     * @param node The node.
     * @param p The point.
     * @return The squared distance, 0 inside.
     */
    private static double boxDistance(double[] tree, int node, double[] p) {
        double sum = 0;
        for (int b = 0; b < 3; ++b) {
            final double d =
                    Math.max(Math.max(tree[node * 6 + b] - p[b], p[b] - tree[node * 6 + 3 + b]), 0);
            sum += d * d;
        }
        return sum;
    }

    /**
     * The squared distance between points.
     *
     * @param a One.
     * @param b The other.
     * @return The squared distance.
     */
    private static double squared(double[] a, double[] b) {
        final double x = a[0] - b[0];
        final double y = a[1] - b[1];
        final double z = a[2] - b[2];
        return x * x + y * y + z * z;
    }

    /**
     * The point of a triangle nearest a point, as Ericson's <i>Real-Time Collision Detection</i>
     * finds it, and which feature it lies on.
     *
     * @param positions Positions.
     * @param triangles Triangles.
     * @param t The triangle.
     * @param p The point.
     * @param out Filled with the nearest point.
     * @return 0 for the face, 1 to 3 for corners a to c, 4 to 6 for edges ab, bc, ca.
     */
    private static int closest(
            double[] positions, int[] triangles, int t, double[] p, double[] out) {
        final int ia = triangles[t * 3] * 3;
        final int ib = triangles[t * 3 + 1] * 3;
        final int ic = triangles[t * 3 + 2] * 3;
        final double abx = positions[ib] - positions[ia];
        final double aby = positions[ib + 1] - positions[ia + 1];
        final double abz = positions[ib + 2] - positions[ia + 2];
        final double acx = positions[ic] - positions[ia];
        final double acy = positions[ic + 1] - positions[ia + 1];
        final double acz = positions[ic + 2] - positions[ia + 2];
        final double apx = p[0] - positions[ia];
        final double apy = p[1] - positions[ia + 1];
        final double apz = p[2] - positions[ia + 2];
        final double d1 = abx * apx + aby * apy + abz * apz;
        final double d2 = acx * apx + acy * apy + acz * apz;
        if (d1 <= 0 && d2 <= 0) {
            set(out, positions, ia);
            return 1;
        }
        final double bpx = p[0] - positions[ib];
        final double bpy = p[1] - positions[ib + 1];
        final double bpz = p[2] - positions[ib + 2];
        final double d3 = abx * bpx + aby * bpy + abz * bpz;
        final double d4 = acx * bpx + acy * bpy + acz * bpz;
        if (d3 >= 0 && d4 <= d3) {
            set(out, positions, ib);
            return 2;
        }
        final double vc = d1 * d4 - d3 * d2;
        if (vc <= 0 && d1 >= 0 && d3 <= 0) {
            final double v = d1 / (d1 - d3);
            out[0] = positions[ia] + v * abx;
            out[1] = positions[ia + 1] + v * aby;
            out[2] = positions[ia + 2] + v * abz;
            return 4;
        }
        final double cpx = p[0] - positions[ic];
        final double cpy = p[1] - positions[ic + 1];
        final double cpz = p[2] - positions[ic + 2];
        final double d5 = abx * cpx + aby * cpy + abz * cpz;
        final double d6 = acx * cpx + acy * cpy + acz * cpz;
        if (d6 >= 0 && d5 <= d6) {
            set(out, positions, ic);
            return 3;
        }
        final double vb = d5 * d2 - d1 * d6;
        if (vb <= 0 && d2 >= 0 && d6 <= 0) {
            final double w = d2 / (d2 - d6);
            out[0] = positions[ia] + w * acx;
            out[1] = positions[ia + 1] + w * acy;
            out[2] = positions[ia + 2] + w * acz;
            return 6;
        }
        final double va = d3 * d6 - d5 * d4;
        if (va <= 0 && d4 - d3 >= 0 && d5 - d6 >= 0) {
            final double w = (d4 - d3) / ((d4 - d3) + (d5 - d6));
            out[0] = positions[ib] + w * (positions[ic] - positions[ib]);
            out[1] = positions[ib + 1] + w * (positions[ic + 1] - positions[ib + 1]);
            out[2] = positions[ib + 2] + w * (positions[ic + 2] - positions[ib + 2]);
            return 5;
        }
        final double denominator = 1 / (va + vb + vc);
        final double v = vb * denominator;
        final double w = vc * denominator;
        out[0] = positions[ia] + abx * v + acx * w;
        out[1] = positions[ia + 1] + aby * v + acy * w;
        out[2] = positions[ia + 2] + abz * v + acz * w;
        return 0;
    }

    /**
     * Copy a position.
     *
     * @param out Where to.
     * @param positions Positions.
     * @param at Where the position starts.
     */
    private static void set(double[] out, double[] positions, int at) {
        out[0] = positions[at];
        out[1] = positions[at + 1];
        out[2] = positions[at + 2];
    }

    @Override
    public String slot(double x, double y, double z) {
        return slot;
    }

    @Override
    public Aabb bounds() {
        return surface.bounds();
    }

    @Override
    public String toString() {
        return "MeshField[" + surface.triangles().length / 3 + " triangles]";
    }
}
