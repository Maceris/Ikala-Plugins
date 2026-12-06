package com.ikalagaming.graphics.lod;

import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.util.IntArrayList;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Simplifies a skinned mesh for a lower level of detail, with the same {@link Simplifier} rigid
 * meshes use. Positions are welded and simplified; open borders, where a mesh meets the next part,
 * stay put so neighboring parts' levels still meet, and texture seams' vertices only slide along
 * them, as in rigid levels (see {@link Seams}). Afterwards each corner takes its normal, tangent
 * and texture coordinates again from the input triangles on its side of any seam ({@link
 * AttributeTransfer}), and each simplified vertex its bones and weights from the input triangle it
 * maps back to ({@link Correspondence}): the three corners' weights blended at that point, the four
 * heaviest bones kept and scaled to add up to 1. Weights are found per vertex rather than per
 * corner, so the corners of one vertex are always skinned alike and the mesh doesn't open up as it
 * bends. A triangle keeps the mask region of the input triangle its middle maps to.
 *
 * <p>Graphics knows nothing of what is skinned; the caller picks how far to simplify.
 */
public final class SkinnedSimplifier {

    /** Floats per vertex: the scene vertex format. */
    public static final int FLOATS = MeshData.VERTEX_SIZE_IN_FLOATS;

    /** Bones per vertex. */
    public static final int BONES = 4;

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Corners in a triangle. */
    private static final int CORNERS = 3;

    /** Floats in a triangle's corners. */
    private static final int TRIANGLE_VALUES = CORNERS * AXES;

    /** Where a vertex's normal starts. */
    private static final int NORMAL = 3;

    /** Where its tangent starts. */
    private static final int TANGENT = 6;

    /** Where its bitangent starts. */
    private static final int BITANGENT = 9;

    /** Where its texture coordinates start. */
    private static final int UV = 12;

    /** How many uses an edge inside a manifold mesh has. */
    private static final int MANIFOLD_USES = 2;

    /**
     * A skinned mesh, in the arrays {@code Skins.registerMesh} takes.
     *
     * @param vertices {@value #FLOATS} floats a vertex: position, normal, tangent, bitangent and
     *     texture coordinates.
     * @param joints {@value #BONES} bone indices a vertex.
     * @param weights {@value #BONES} weights a vertex.
     * @param regions One mask region a vertex, or null for none.
     * @param indices Three vertex indices a triangle.
     */
    public record Mesh(
            float @NonNull [] vertices,
            int @NonNull [] joints,
            float @NonNull [] weights,
            int[] regions,
            int @NonNull [] indices) {
        /**
         * How many triangles it has.
         *
         * @return The count.
         */
        public int triangleCount() {
            return indices.length / CORNERS;
        }

        /**
         * How many vertices it has.
         *
         * @return The count.
         */
        public int vertexCount() {
            return vertices.length / FLOATS;
        }
    }

    /** A vertex of the output: a simplified vertex as one corner sees it. */
    private record Key(int vertex, int normal, int tangent, int uv, int region) {}

    private SkinnedSimplifier() {}

    /**
     * Simplify a skinned mesh.
     *
     * @param input The mesh, which isn't changed.
     * @param targetTriangles How many triangles to stop at or under; it may stop above them when
     *     what is left can't collapse.
     * @return The simplified mesh, or the input if it already has no more than that.
     */
    public static Mesh simplify(@NonNull Mesh input, int targetTriangles) {
        if (input.triangleCount() <= targetTriangles) {
            return input;
        }
        // Welded positions, each triangle carrying its corners' attributes and the input
        // vertices they came from
        final LodMesh.Builder builder = LodMesh.builder(new double[AXES]);
        final int[] welded = new int[input.vertexCount()];
        for (int v = 0; v < welded.length; ++v) {
            final int at = v * FLOATS;
            welded[v] =
                    builder.vertex(
                            input.vertices[at], input.vertices[at + 1], input.vertices[at + 2]);
        }
        final IntArrayList sources = new IntArrayList();
        final LongIntMap edgeUses = new LongIntMap(input.indices.length);
        final IntArrayList edges = new IntArrayList();
        final int[] packed = new int[Attributes.PER_TRIANGLE];
        for (int t = 0; t < input.triangleCount(); ++t) {
            final int a = input.indices[t * CORNERS];
            final int b = input.indices[t * CORNERS + 1];
            final int c = input.indices[t * CORNERS + 2];
            pack(input, a, packed, 0);
            pack(input, b, packed, Attributes.VALUES);
            pack(input, c, packed, 2 * Attributes.VALUES);
            final int region = input.regions == null ? 0 : input.regions[a];
            if (builder.triangle(welded[a], welded[b], welded[c], region, 1, packed)) {
                sources.addInt(a);
                sources.addInt(b);
                sources.addInt(c);
                countEdge(edgeUses, edges, welded[a], welded[b]);
                countEdge(edgeUses, edges, welded[b], welded[c]);
                countEdge(edgeUses, edges, welded[c], welded[a]);
            }
        }
        // Open borders and edges more than two triangles share stay put
        for (int e = 0; e < edges.size(); e += 2) {
            final int a = edges.getInt(e);
            final int b = edges.getInt(e + 1);
            if (edgeUses.get(LongIntMap.pair(Math.min(a, b), Math.max(a, b))) != MANIFOLD_USES) {
                builder.lock(a);
                builder.lock(b);
            }
        }
        final LodMesh mesh = builder.build();
        final int triangles = mesh.getTriangleCount();
        if (triangles <= targetTriangles) {
            return input;
        }
        final int[] attributes = new int[triangles * Attributes.PER_TRIANGLE];
        final float[] corners = new float[triangles * TRIANGLE_VALUES];
        for (int t = 0; t < triangles; ++t) {
            mesh.attributes(t, attributes, t * Attributes.PER_TRIANGLE);
            cornersOf(mesh, t, corners, t * TRIANGLE_VALUES);
        }
        final int[] kinds = new int[triangles];
        Arrays.fill(kinds, Seams.KIND_TEXTURED);
        final Seams seams = Seams.find(mesh, kinds, attributes);
        for (int v = 0; v < mesh.getVertexCount(); ++v) {
            if (seams.isCorner(v)) {
                mesh.setLocked(v, true);
            }
        }
        final Simplifier.Result result =
                Simplifier.simplify(
                        mesh,
                        Simplifier.Options.toCount(targetTriangles, 0).followingSeams(seams.edges));
        return output(input, mesh, corners, attributes, seams, result, sources);
    }

    /**
     * Count an edge's use.
     *
     * @param uses Uses by edge.
     * @param edges Each edge once, as vertex pairs.
     * @param a One end.
     * @param b The other.
     */
    private static void countEdge(LongIntMap uses, IntArrayList edges, int a, int b) {
        final long key = LongIntMap.pair(Math.min(a, b), Math.max(a, b));
        final int count = uses.get(key);
        if (count == LongIntMap.MISSING) {
            uses.put(key, 1);
            edges.addInt(a);
            edges.addInt(b);
        } else {
            uses.put(key, count + 1);
        }
    }

    /**
     * Pack an input vertex's attributes as a corner's.
     *
     * @param input The input.
     * @param vertex The vertex.
     * @param out Where the corner goes.
     * @param at Where in it.
     */
    private static void pack(Mesh input, int vertex, int[] out, int at) {
        final float[] v = input.vertices;
        final int base = vertex * FLOATS;
        final float[] normal = {v[base + NORMAL], v[base + NORMAL + 1], v[base + NORMAL + 2]};
        final float[] tangent = {v[base + TANGENT], v[base + TANGENT + 1], v[base + TANGENT + 2]};
        // Flipped when the bitangent points against normal x tangent
        final float cx = normal[1] * tangent[2] - normal[2] * tangent[1];
        final float cy = normal[2] * tangent[0] - normal[0] * tangent[2];
        final float cz = normal[0] * tangent[1] - normal[1] * tangent[0];
        final boolean flipped =
                cx * v[base + BITANGENT]
                                + cy * v[base + BITANGENT + 1]
                                + cz * v[base + BITANGENT + 2]
                        < 0;
        Attributes.textured(normal, tangent, flipped, v[base + UV], v[base + UV + 1], out, at);
    }

    /**
     * Copy a triangle's corners' positions.
     *
     * @param mesh The mesh.
     * @param t The triangle.
     * @param out Where the 9 floats go.
     * @param at Where in it.
     */
    private static void cornersOf(LodMesh mesh, int t, float[] out, int at) {
        for (int c = 0; c < CORNERS; ++c) {
            for (int axis = 0; axis < AXES; ++axis) {
                out[at + c * AXES + axis] = mesh.position(mesh.corner(t, c), axis);
            }
        }
    }

    /**
     * Build the output from a simplification.
     *
     * @param input The input.
     * @param mesh The welded input.
     * @param corners The welded input's triangles' corners.
     * @param attributes The welded input's triangles' attributes.
     * @param seams The welded input's seams.
     * @param result The simplification.
     * @param sources Each welded input triangle's three input vertices.
     * @return The output.
     */
    private static Mesh output(
            Mesh input,
            LodMesh mesh,
            float[] corners,
            int[] attributes,
            Seams seams,
            Simplifier.Result result,
            IntArrayList sources) {
        final LodMesh simplified = result.mesh();
        final int[] faceIds = result.faceIds();
        final int triangles = simplified.getTriangleCount();
        final Correspondence map = new Correspondence(mesh, result.history());
        final double[] point = new double[AXES];
        // Each triangle's region: the input triangle its middle maps to
        final int[] regions = new int[triangles];
        for (int t = 0; t < triangles; ++t) {
            Arrays.fill(point, 0);
            for (int c = 0; c < CORNERS; ++c) {
                for (int axis = 0; axis < AXES; ++axis) {
                    point[axis] += simplified.position(simplified.corner(t, c), axis) / CORNERS;
                }
            }
            regions[t] = mesh.material(map.inputFace(point, faceIds[t]));
        }
        // Each corner's attributes, from its side of any seam
        final AttributeTransfer transfer = new AttributeTransfer();
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            transfer.add(
                    corners,
                    t * TRIANGLE_VALUES,
                    attributes,
                    t * Attributes.PER_TRIANGLE,
                    mesh.material(t),
                    seams.charts[t]);
        }
        final float[] outCorners = new float[triangles * TRIANGLE_VALUES];
        final int[] charts = new int[triangles];
        final float[] originCorners = new float[triangles * TRIANGLE_VALUES];
        final int[] originAttributes = new int[triangles * Attributes.PER_TRIANGLE];
        final int[] originMaterials = new int[triangles];
        for (int t = 0; t < triangles; ++t) {
            cornersOf(simplified, t, outCorners, t * TRIANGLE_VALUES);
            final int from = faceIds[t];
            charts[t] = seams.charts[from];
            System.arraycopy(
                    corners,
                    from * TRIANGLE_VALUES,
                    originCorners,
                    t * TRIANGLE_VALUES,
                    TRIANGLE_VALUES);
            System.arraycopy(
                    attributes,
                    from * Attributes.PER_TRIANGLE,
                    originAttributes,
                    t * Attributes.PER_TRIANGLE,
                    Attributes.PER_TRIANGLE);
            originMaterials[t] = mesh.material(from);
        }
        final int[] transferred =
                transfer.transfer(
                        outCorners,
                        regions,
                        charts,
                        new AttributeTransfer.Origins(
                                originCorners, originAttributes, originMaterials));
        // Each simplified vertex's bones, from where it maps back to
        final int vertices = simplified.getVertexCount();
        final int[] vertexJoints = new int[vertices * BONES];
        final float[] vertexWeights = new float[vertices * BONES];
        final boolean[] weighed = new boolean[vertices];
        final double[] barycentric = new double[CORNERS];
        final Bones bones = new Bones();
        for (int t = 0; t < triangles; ++t) {
            for (int c = 0; c < CORNERS; ++c) {
                final int v = simplified.corner(t, c);
                if (weighed[v]) {
                    continue;
                }
                weighed[v] = true;
                for (int axis = 0; axis < AXES; ++axis) {
                    point[axis] = simplified.position(v, axis);
                }
                final int face = map.inputFace(point, faceIds[t]);
                AttributeTransfer.weights(corners, face * TRIANGLE_VALUES, point, barycentric);
                bones.clear();
                for (int k = 0; k < CORNERS; ++k) {
                    final double share = Math.max(barycentric[k], 0);
                    final int source = sources.getInt(face * CORNERS + k);
                    for (int b = 0; b < BONES; ++b) {
                        bones.add(
                                input.joints[source * BONES + b],
                                share * input.weights[source * BONES + b]);
                    }
                }
                bones.heaviest(vertexJoints, vertexWeights, v * BONES);
            }
        }
        return assemble(simplified, regions, transferred, vertexJoints, vertexWeights, input);
    }

    /**
     * Make the output's vertices, one per simplified vertex and corner attributes, and its
     * triangles.
     *
     * @param simplified The simplified mesh.
     * @param regions Each triangle's region.
     * @param attributes Each triangle's corners' attributes.
     * @param joints Each simplified vertex's bones.
     * @param weights Their weights.
     * @param input The input, for whether it has regions.
     * @return The output.
     */
    private static Mesh assemble(
            LodMesh simplified,
            int[] regions,
            int[] attributes,
            int[] joints,
            float[] weights,
            Mesh input) {
        final int triangles = simplified.getTriangleCount();
        final Map<Key, Integer> made = new HashMap<>();
        final int[] indices = new int[triangles * CORNERS];
        // At most a vertex per corner; trimmed at the end
        final float[] vertices = new float[indices.length * FLOATS];
        final int[] outJoints = new int[indices.length * BONES];
        final float[] outWeights = new float[indices.length * BONES];
        final int[] outRegions = new int[indices.length];
        final float[] vertex = new float[FLOATS];
        final float[] normal = new float[AXES];
        final float[] tangent = new float[AXES];
        for (int t = 0; t < triangles; ++t) {
            for (int c = 0; c < CORNERS; ++c) {
                final int v = simplified.corner(t, c);
                final int at = t * Attributes.PER_TRIANGLE + c * Attributes.VALUES;
                final Key key =
                        new Key(
                                v,
                                attributes[at],
                                attributes[at + 1],
                                attributes[at + 2],
                                regions[t]);
                Integer index = made.get(key);
                if (index == null) {
                    index = made.size();
                    made.put(key, index);
                    for (int axis = 0; axis < AXES; ++axis) {
                        vertex[axis] = simplified.position(v, axis);
                    }
                    Attributes.decodeDirection(attributes[at], normal);
                    Attributes.decodeDirection(Attributes.tangentBits(attributes[at + 1]), tangent);
                    final float sign = Attributes.flipped(attributes[at + 1]) ? -1 : 1;
                    System.arraycopy(normal, 0, vertex, NORMAL, AXES);
                    System.arraycopy(tangent, 0, vertex, TANGENT, AXES);
                    vertex[BITANGENT] = sign * (normal[1] * tangent[2] - normal[2] * tangent[1]);
                    vertex[BITANGENT + 1] =
                            sign * (normal[2] * tangent[0] - normal[0] * tangent[2]);
                    vertex[BITANGENT + 2] =
                            sign * (normal[0] * tangent[1] - normal[1] * tangent[0]);
                    final float[] uv = Attributes.textureCoordinates(attributes, at);
                    vertex[UV] = uv[0];
                    vertex[UV + 1] = uv[1];
                    System.arraycopy(vertex, 0, vertices, index * FLOATS, FLOATS);
                    System.arraycopy(joints, v * BONES, outJoints, index * BONES, BONES);
                    System.arraycopy(weights, v * BONES, outWeights, index * BONES, BONES);
                    outRegions[index] = regions[t];
                }
                indices[t * CORNERS + c] = index;
            }
        }
        final int count = made.size();
        return new Mesh(
                Arrays.copyOf(vertices, count * FLOATS),
                Arrays.copyOf(outJoints, count * BONES),
                Arrays.copyOf(outWeights, count * BONES),
                input.regions == null ? null : Arrays.copyOf(outRegions, count),
                indices);
    }

    /** Bones and their summed weights, for blending a few vertices' together. */
    private static final class Bones {
        /** The most bones three vertices name. */
        private static final int MOST = CORNERS * BONES;

        /** The bones. */
        private final int[] joints = new int[MOST];

        /** Their weights. */
        private final double[] weights = new double[MOST];

        /** How many there are. */
        private int count;

        /** Start over. */
        void clear() {
            count = 0;
        }

        /**
         * Add weight to a bone.
         *
         * @param joint The bone.
         * @param weight The weight.
         */
        void add(int joint, double weight) {
            if (weight <= 0) {
                return;
            }
            for (int i = 0; i < count; ++i) {
                if (joints[i] == joint) {
                    weights[i] += weight;
                    return;
                }
            }
            joints[count] = joint;
            weights[count] = weight;
            ++count;
        }

        /**
         * Write the heaviest {@value #BONES} bones, their weights scaled to add up to 1, padded
         * with bone 0 at no weight.
         *
         * @param outJoints Where the bones go.
         * @param outWeights Where the weights go.
         * @param at Where in them.
         */
        void heaviest(int[] outJoints, float[] outWeights, int at) {
            // Selection sort the few there are, heaviest first
            for (int i = 0; i < Math.min(count, BONES); ++i) {
                int best = i;
                for (int j = i + 1; j < count; ++j) {
                    if (weights[j] > weights[best]) {
                        best = j;
                    }
                }
                final int joint = joints[i];
                final double weight = weights[i];
                joints[i] = joints[best];
                weights[i] = weights[best];
                joints[best] = joint;
                weights[best] = weight;
            }
            final int kept = Math.min(count, BONES);
            double total = 0;
            for (int i = 0; i < kept; ++i) {
                total += weights[i];
            }
            for (int b = 0; b < BONES; ++b) {
                final boolean has = b < kept && total > 0;
                outJoints[at + b] = has ? joints[b] : 0;
                outWeights[at + b] = has ? (float) (weights[b] / total) : 0;
            }
            if (total <= 0) {
                // Nothing to blend: all on the first bone
                outWeights[at] = 1;
            }
        }
    }
}
