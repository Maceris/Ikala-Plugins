package com.ikalagaming.graphics.lod;

import com.ikalagaming.util.IntArrayList;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.*;

/**
 * Builds one group of {@link DagBuilder}'s clusters: merges them, simplifies the result with what
 * it shares with others locked, splits it into clusters again, and measures how far they are from
 * the triangles they stand for. Also makes what stands in for texture coordinates and materials far
 * out: blended colors, baked tiles and coverage volumes. One serves a whole build, from any worker.
 */
final class GroupBuilder {
    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Values in a triangle's corners. */
    private static final int TRIANGLE_VALUES = Clusters.TRIANGLE_VALUES;

    /** How far apart a projected triangle's texture repeats: once a unit, as a block's does. */
    private static final double PROJECTED_REPEAT = 1;

    /** The look of a material with no average known: mid grey, half rough, not metal. */
    private static final float[] UNKNOWN_LOOK = {0.18f, 0.18f, 0.18f, 0.5f, 0, 0.5f};

    /**
     * How much longer a simplified group's edges are than its input's: half the triangles over the
     * same area, so each twice the area.
     */
    private static final double EDGE_GROWTH = Math.sqrt(2);

    /**
     * How far apart samples are when measuring a group's error, in edges of its simplified mesh, so
     * each group takes about as many samples whatever its level.
     */
    private static final double MEASURE_SPACING = 0.5;

    /** The low 16 bits of an int. */
    private static final int LOW_16 = 0xFFFF;

    /**
     * The resolution a group is taken to reach, as a multiple of its children's error, for telling
     * what in it is finer than that: each level about doubles the error.
     */
    private static final double VOLUME_RESOLUTION_STEP = 2;

    /**
     * How wide a group's volume's voxels are, as a multiple of its middle child's error. Its error
     * is a voxel, and the group's outputs share their error, so wider voxels would keep its
     * surfaces finer for longer.
     */
    private static final double VOXEL_STEP = 1;

    /**
     * About how many voxels a surface takes per its area over a voxel's face: those it passes
     * through, and as many again that the blurred rays reach it from.
     */
    private static final double VOXELS_PER_FACE_AREA = 2;

    /**
     * What one group's build made, before ids are assigned.
     *
     * @param children The clusters it was made from.
     * @param level The highest level of its children.
     * @param corners Each output cluster's corners.
     * @param materials Each output cluster's materials.
     * @param visibility Each output cluster's visibility.
     * @param tight Each output cluster's tight sphere.
     * @param error The group's saturated error.
     * @param bound The group's saturated sphere.
     * @param simplifyError How far its output is from its base geometry, measured.
     * @param quadricError The simplifier's estimate of it.
     * @param trianglesIn Triangles in.
     * @param trianglesOut Triangles out.
     * @param borderEdges Edges between two locked vertices.
     * @param edges All edges.
     * @param virtualEdges Virtual edges added.
     * @param rejectedFlips Collapses rejected for flipping.
     * @param rejectedLinks Collapses rejected for breaking a border another group keeps.
     * @param nanos How long it took.
     * @param lineage Where its merged triangles came from, or null if not kept.
     * @param faces Each output cluster's triangles as faces of the merged mesh, or null if not
     *     kept.
     * @param bases Each output cluster's base triangles, packed by {@link #base}.
     * @param bakeTiles Each output cluster's tile, packed by {@link LodDag#packTile}, if it bakes.
     * @param bakes Each output cluster's tile mapping, if it bakes.
     * @param volumeKinds Whether each child's triangles would go to a volume, by child id.
     * @param volume The volume of its last output, or null if it made none.
     */
    record Built(
            int[] children,
            int level,
            List<float[]> corners,
            List<int[]> materials,
            List<float[]> visibility,
            List<int[]> attributes,
            List<double[]> tight,
            double error,
            double[] bound,
            double simplifyError,
            double quadricError,
            int trianglesIn,
            int trianglesOut,
            int borderEdges,
            int edges,
            int virtualEdges,
            int rejectedFlips,
            int rejectedLinks,
            long nanos,
            Lineage.Group lineage,
            List<int[]> faces,
            List<long[]> bases,
            int[] bakeTiles,
            List<BakeTexels> bakes,
            Map<Integer, byte[]> volumeKinds,
            CoverageVolume volume) {}

    /** How to build. */
    private final DagBuilder.Options options;

    /** The DAG being built. */
    private final LodDag dag;

    /**
     * The base triangles each cluster stands for, by cluster id, each packed by {@link #base}.
     * Written between levels only.
     */
    private final List<long[]> basis;

    /** Corners on the input's open border, never moved. */
    private final Set<Grouping.Corner> openBorder;

    /** Where groups meet. */
    private final GroupBorders borders;

    /** The leaves' average edge length. */
    private final double leafEdge;

    /**
     * Set up for a build.
     *
     * @param options How to build.
     * @param dag The DAG being built, which only grows between levels.
     * @param basis The base triangles each cluster stands for, by cluster id.
     * @param openBorder Corners on the input's open border, never moved.
     * @param borders Where groups meet.
     * @param leafEdge The leaves' average edge length.
     */
    GroupBuilder(
            DagBuilder.@NonNull Options options,
            @NonNull LodDag dag,
            @NonNull List<long[]> basis,
            @NonNull Set<Grouping.Corner> openBorder,
            @NonNull GroupBorders borders,
            double leafEdge) {
        this.options = options;
        this.dag = dag;
        this.basis = basis;
        this.openBorder = openBorder;
        this.borders = borders;
        this.leafEdge = leafEdge;
    }

    /**
     * Pack a base triangle: its cluster's id and its index there.
     *
     * @param cluster The cluster's id.
     * @param triangle The triangle's index in it.
     * @return The packed triangle.
     */
    static long base(int cluster, int triangle) {
        return ((long) cluster << Integer.SIZE) | (triangle & 0xFFFFFFFFL);
    }

    /**
     * A packed base triangle's cluster.
     *
     * @param packed The packed triangle.
     * @return The cluster's id.
     */
    private static int baseCluster(long packed) {
        return (int) (packed >>> Integer.SIZE);
    }

    /**
     * A packed base triangle's index in its cluster.
     *
     * @param packed The packed triangle.
     * @return The index.
     */
    private static int baseTriangle(long packed) {
        return (int) packed;
    }

    /**
     * The base triangles some clusters stand for, together.
     *
     * @param clusters The clusters.
     * @return The packed base triangles.
     */
    private long[] basisOf(int @NonNull [] clusters) {
        int total = 0;
        for (int id : clusters) {
            total += basis.get(id).length;
        }
        final long[] out = new long[total];
        int at = 0;
        for (int id : clusters) {
            final long[] own = basis.get(id);
            System.arraycopy(own, 0, out, at, own.length);
            at += own.length;
        }
        return out;
    }

    /**
     * Share a group's base triangles out among its output clusters: each goes to the cluster with
     * the triangle nearest its middle.
     *
     * @param bases The group's packed base triangles.
     * @param outCorners Each output cluster's corners.
     * @return Each output cluster's packed base triangles.
     */
    private List<long[]> shareOut(long @NonNull [] bases, @NonNull List<float[]> outCorners) {
        final List<long[]> out = new ArrayList<>(outCorners.size());
        if (outCorners.size() == 1) {
            out.add(bases);
            return out;
        }
        int total = 0;
        for (float[] corners : outCorners) {
            total += corners.length;
        }
        final float[] all = new float[total];
        final int[] owner = new int[total / TRIANGLE_VALUES];
        int at = 0;
        for (int i = 0; i < outCorners.size(); ++i) {
            final float[] corners = outCorners.get(i);
            System.arraycopy(corners, 0, all, at, corners.length);
            java.util.Arrays.fill(
                    owner, at / TRIANGLE_VALUES, (at + corners.length) / TRIANGLE_VALUES, i);
            at += corners.length;
        }
        final TriangleBvh tree = new TriangleBvh(all);
        final TriangleBvh.Scratch scratch = new TriangleBvh.Scratch();
        final double[] middle = new double[AXES];
        final List<IntArrayList> chosen = new ArrayList<>(outCorners.size());
        for (int i = 0; i < outCorners.size(); ++i) {
            chosen.add(new IntArrayList());
        }
        for (int b = 0; b < bases.length; ++b) {
            final float[] corners = dag.clusters().get(baseCluster(bases[b])).corners();
            final int t = baseTriangle(bases[b]) * TRIANGLE_VALUES;
            for (int axis = 0; axis < AXES; ++axis) {
                middle[axis] =
                        (corners[t + axis]
                                        + corners[t + AXES + axis]
                                        + corners[t + 2 * AXES + axis])
                                / AXES;
            }
            tree.nearest(middle, Double.POSITIVE_INFINITY, scratch);
            chosen.get(owner[scratch.triangle]).addInt(b);
        }
        for (IntArrayList picks : chosen) {
            final long[] own = new long[picks.size()];
            for (int i = 0; i < own.length; ++i) {
                own[i] = bases[picks.getInt(i)];
            }
            out.add(own);
        }
        return out;
    }

    /**
     * Merge, simplify and split one group. On a worker.
     *
     * @param children The group's clusters.
     * @param index The group's index in its level.
     * @param owners Which group uses each corner.
     * @param shared The corners other groups or cells share.
     * @param rim This level's open edges.
     * @param meetings Where the level's groups meet, see {@link GroupBorders#lockTJunctions}.
     * @param sharers The groups using each corner more than one uses.
     * @param hold Spheres the group's own must hold besides its children's and outputs', see {@link
     *     GroupBorders#lockHeldContacts}.
     * @return What it made.
     */
    Built build(
            int @NonNull [] children,
            int index,
            @NonNull Map<Grouping.Corner, Integer> owners,
            @NonNull Set<Grouping.Corner> shared,
            @NonNull List<Grouping.Edge> rim,
            GroupBorders.@NonNull Meetings meetings,
            @NonNull Map<Grouping.Corner, int[]> sharers,
            @NonNull List<double[]> hold) {
        final long start = System.nanoTime();
        // Children can be of different levels in a parent cell; the group is above the highest
        int level = 0;
        for (int id : children) {
            level = Math.max(level, dag.clusters().get(id).level());
        }
        // Merge
        final LodMesh.Builder builder = LodMesh.builder(dag.getOrigin());
        int trianglesIn = 0;
        double childError = 0;
        List<double[]> spheres = new ArrayList<>();
        final IntArrayList sourceCluster = new IntArrayList();
        final IntArrayList sourceTriangle = new IntArrayList();
        // Textured triangles' attributes, to give the output's again
        final AttributeTransfer transfer = new AttributeTransfer();
        boolean anyTextured = false;
        for (int id : children) {
            anyTextured |= dag.clusters().get(id).attributes().length > 0;
        }
        // Far enough out that textures can't be told apart, the input's look is blended per
        // vertex instead, and no seam of texture coordinates or materials holds simplifying back
        final boolean averaging = averages(children);
        // Far enough out that a tile per cluster holds the input's look finely enough, the output
        // is baked instead, so nothing about appearance holds simplifying back
        final boolean baking = !averaging && bakes(children);
        final AverageTransfer average =
                averaging
                        ? AVERAGES.get().reset(options.named() ? options.averages() : null)
                        : null;
        final float[] look = new float[MaterialAverages.VALUES];
        final int[] made = new int[AXES];
        for (int id : children) {
            final LodDag.Cluster cluster = dag.clusters().get(id);
            final float[] corners = cluster.corners();
            final int[] attributes = cluster.attributes();
            for (int t = 0; t < cluster.triangleCount(); ++t) {
                final int material = cluster.materials()[t];
                for (int corner = 0; corner < AXES; ++corner) {
                    final int at = t * TRIANGLE_VALUES + corner * AXES;
                    made[corner] = builder.vertex(corners[at], corners[at + 1], corners[at + 2]);
                    final Grouping.Corner key = Grouping.Corner.of(corners, at);
                    if (owners.getOrDefault(key, -1) < 0 || openBorder.contains(key)) {
                        builder.lock(made[corner]);
                    }
                }
                if (averaging) {
                    average.add(
                            corners,
                            t * TRIANGLE_VALUES,
                            cluster.visibility()[t],
                            lookOf(attributes, t, material, look),
                            look);
                }
                if (builder.triangle(
                        made[0],
                        made[1],
                        made[2],
                        cluster.materials()[t],
                        cluster.visibility()[t])) {
                    sourceCluster.addInt(id);
                    sourceTriangle.addInt(t);
                }
            }
            trianglesIn += cluster.triangleCount();
            childError = Math.max(childError, cluster.error());
            spheres.add(cluster.bound());
        }
        LodMesh merged = builder.build();
        // Join the group's parts where they meet at T-junctions, so it simplifies one surface
        final IntArrayList from = new IntArrayList();
        final LodMesh welded = TJunctions.weld(merged, from);
        if (welded != merged) {
            final int[] clusters = sourceCluster.toIntArray();
            final int[] triangles = sourceTriangle.toIntArray();
            sourceCluster.clear();
            sourceTriangle.clear();
            for (int i = 0; i < from.size(); ++i) {
                sourceCluster.addInt(clusters[from.getInt(i)]);
                sourceTriangle.addInt(triangles[from.getInt(i)]);
            }
            merged = welded;
        }
        GroupBorders.lockEars(merged);
        // Cut out leaves turn into a volume as soon as one is cheaper than they are, never
        // simplified as triangles first, which would shrink their cards and lose their coverage
        final boolean cutOutVolume = options.volumes() && anyCutOut(children);
        // What would go to a volume rather than stay triangles, see MacroSurfaces
        final Map<Integer, byte[]> volumeKinds =
                childError > 0 || cutOutVolume
                        ? volumeKinds(children, merged, childError, sourceCluster, sourceTriangle)
                        : Map.of();
        // Far enough out, what is finer than the group's resolution leaves its triangles for a
        // coverage volume, where the voxels cost less than the triangles they stand for
        VolumePart volumePart =
                options.volumes() && (childError > 0 || cutOutVolume)
                        ? volumePart(children, merged, volumeKinds, sourceCluster, sourceTriangle)
                        : null;
        // The volume is made before its triangles leave: where nothing in it stops light, they
        // stay triangles, since dropping them would open a hole wherever they met a border
        final long[] allBases = basisOf(children);
        long[] bases = allBases;
        long[] volumeBases = new long[0];
        CoverageVolume volume = null;
        if (volumePart != null) {
            final long[][] split = splitBases(children, allBases, volumePart);
            volume = voxelize(split[1], volumePart.voxelSize(), children);
            if (volume.size() > 0) {
                bases = split[0];
                volumeBases = split[1];
            } else {
                volume = null;
                volumePart = null;
            }
        }
        if (volumePart != null) {
            merged = dropFaces(merged, volumePart.faces(), sourceCluster, sourceTriangle);
        } else if (cutOutVolume) {
            // Not a volume yet: kept as they are
            for (int v = 0; v < merged.getVertexCount(); ++v) {
                merged.setLocked(v, true);
            }
        }
        // Far enough out, small parts standing free of the group's borders go: their look stays in
        // the blend around them, and the measured error counts what is missing
        if (averaging && childError > 0) {
            merged = foldSmallParts(merged, childError, shared, sourceCluster, sourceTriangle);
        }
        // Where textured triangles' appearance breaks, seams' vertices only slide along them, and
        // where seams meet or end they stay put; each side's triangles give the output its
        // attributes again
        final Seams seams =
                anyTextured && !averaging && !baking
                        ? seams(merged, sourceCluster, sourceTriangle)
                        : null;
        if (seams != null) {
            for (int v = 0; v < merged.getVertexCount(); ++v) {
                if (seams.isCorner(v)) {
                    merged.setLocked(v, true);
                }
            }
        }
        if (anyTextured && !averaging) {
            addSources(transfer, seams, sourceCluster, sourceTriangle);
        }
        // Simplify to half, then map materials back
        // Scaled by the group's own edges rather than its level: levels climb faster in region
        // cells, whose parents count up from their highest child, but triangle sizes don't
        final double edge = averageEdge(merged);
        final double radius = options.virtualEdgeFactor() * edge;
        final Simplifier.Options simplify =
                borders.withinCell(
                        merged,
                        Simplifier.Options.toCount(merged.getTriangleCount() / 2, radius)
                                .keepingOpen(GroupBorders.keepOpen(builder, merged, rim))
                                .meetingAt(GroupBorders.meetingsIn(merged, meetings.edges()))
                                .sharedWith(GroupBorders.sharersOf(merged, index, sharers))
                                .withOthersAlong(
                                        (a, b) -> meetings.lines().coveredByOthers(a, b, index))
                                .followingSeams(seams == null ? new long[0] : seams.edges));
        final Simplifier.Result result = Simplifier.simplify(merged, simplify);
        Correspondence.assignMaterials(merged, result);
        // Blended over about what the group's error spans, and at least an edge
        final int[] averaged =
                averaging && !average.isEmpty()
                        ? average.transfer(result.mesh(), Math.max(childError, edge))
                        : null;
        // Split
        List<float[]> outCorners = new ArrayList<>();
        List<int[]> outMaterials = new ArrayList<>();
        List<float[]> outVisibility = new ArrayList<>();
        List<int[]> outAttributes = new ArrayList<>();
        List<double[]> outTight = new ArrayList<>();
        List<int[]> outFaces = options.keepLineage() || baking ? new ArrayList<>() : null;
        final float[] noOffset = new float[AXES];
        for (int[] triangles : Clusters.split(result.mesh(), Clusters.MAX_TRIANGLES)) {
            if (triangles.length == 0) {
                continue;
            }
            final float[] corners = Clusters.corners(result.mesh(), triangles, noOffset);
            final int[] materials = new int[triangles.length];
            final float[] visibility = new float[triangles.length];
            for (int i = 0; i < triangles.length; ++i) {
                materials[i] = result.mesh().material(triangles[i]);
                visibility[i] = result.mesh().visibility(triangles[i]);
            }
            final double[] tight = Clusters.tightSphere(corners);
            outCorners.add(corners);
            outMaterials.add(materials);
            outVisibility.add(visibility);
            if (averaged != null) {
                outAttributes.add(attributesOf(averaged, triangles));
            } else {
                // Each output triangle stays in the chart it started in, so it takes its
                // attributes from that side of any seam
                final int[] charts = new int[triangles.length];
                for (int i = 0; i < triangles.length; ++i) {
                    charts[i] =
                            seams == null
                                    ? AttributeTransfer.ANY_CHART
                                    : seams.charts[result.faceIds()[triangles[i]]];
                }
                final int[] transferred =
                        transfer.isEmpty()
                                ? Attributes.NONE
                                : transfer.transfer(
                                        corners,
                                        materials,
                                        charts,
                                        origins(
                                                result.faceIds(),
                                                triangles,
                                                sourceCluster,
                                                sourceTriangle));
                // A baked cluster's are laid out once the group's error is known, see below
                outAttributes.add(transferred);
            }
            outTight.add(tight);
            spheres.add(tight);
            if (outFaces != null) {
                final int[] faces = new int[triangles.length];
                for (int i = 0; i < triangles.length; ++i) {
                    faces[i] = result.faceIds()[triangles[i]];
                }
                outFaces.add(faces);
            }
        }
        // Measure how far the output is from the base triangles it stands for, and add the bases'
        // own error, which is 0 for leaves: by the triangle inequality that bounds how far the
        // output is from the leaves, without adding up every level's step on the way. Never under
        // a child's, so a cluster's error doesn't fall going up.
        // With a volume, the base triangles under it are its own, and the rest's are measured (the
        // split is made above, with the volume)
        double baseError = 0;
        for (long packed : bases) {
            baseError = Math.max(baseError, dag.clusters().get(baseCluster(packed)).error());
        }
        final LodMesh baseMesh = meshOf(bases);
        final double simplifyError =
                result.mesh().getTriangleCount() == 0 || baseMesh.getTriangleCount() == 0
                        ? 0
                        : Hausdorff.between(
                                result.mesh(), baseMesh, MEASURE_SPACING * edge * EDGE_GROWTH);
        // A volume stands for what is in it no closer than a voxel
        final double error =
                Math.max(
                        Math.max(childError, baseError + simplifyError),
                        volume == null ? 0 : volume.voxelSize());
        int[] bakeTiles = baking ? new int[outCorners.size()] : new int[0];
        final List<BakeTexels> bakes = new ArrayList<>();
        final Correspondence map = baking ? new Correspondence(merged, result.history()) : null;
        final List<BakeLayout> layouts = new ArrayList<>();
        final BakeTexels.Source source =
                face -> new int[] {sourceCluster.getInt(face), sourceTriangle.getInt(face)};
        for (int i = 0; i < bakeTiles.length; ++i) {
            final BakeLayout layout = layoutFor(outCorners.get(i), error);
            layouts.add(layout);
            bakeTiles[i] = LodDag.packTile(layout.width(), layout.height());
            outAttributes.set(i, bakedAttributes(outCorners.get(i), outAttributes.get(i), layout));
            bakes.add(
                    BakeTexels.of(
                            outCorners.get(i),
                            layout.uvs(),
                            layout.width(),
                            layout.height(),
                            outFaces.get(i),
                            map,
                            source,
                            dag));
        }
        // What no texel samples, laid onto the texels it stands over
        BakeTexels.splat(bakes, outCorners, layouts, merged, source, dag);
        final List<long[]> outBases =
                outCorners.isEmpty() ? new ArrayList<>() : shareOut(bases, outCorners);
        if (volume != null) {
            // The volume, as a cluster of no triangles after the rest
            outCorners.add(new float[0]);
            outMaterials.add(new int[0]);
            outVisibility.add(new float[0]);
            outAttributes.add(Attributes.NONE);
            final double[] tight = sphereOf(volume);
            outTight.add(tight);
            spheres.add(tight);
            if (outFaces != null) {
                outFaces.add(new int[0]);
            }
            outBases.add(volumeBases);
            if (baking) {
                // Nothing of it bakes
                bakeTiles = Arrays.copyOf(bakeTiles, bakeTiles.length + 1);
            }
        }
        spheres.addAll(hold);
        final double[] bound = Clusters.enclose(spheres);
        final int[] edgeCounts = countEdges(merged);
        return new Built(
                children,
                level,
                outCorners,
                outMaterials,
                outVisibility,
                outAttributes,
                outTight,
                error,
                bound,
                simplifyError,
                result.error(),
                trianglesIn,
                result.mesh().getTriangleCount(),
                edgeCounts[0],
                edgeCounts[1],
                result.virtualEdges(),
                result.rejectedFlips(),
                result.rejectedLinks(),
                System.nanoTime() - start,
                options.keepLineage()
                        ? new Lineage.Group(
                                new Correspondence(merged, result.history()),
                                sourceCluster.toIntArray(),
                                sourceTriangle.toIntArray())
                        : null,
                options.keepLineage() ? outFaces : null,
                outBases,
                bakeTiles,
                bakes,
                volumeKinds,
                volume);
    }

    /**
     * Some triangles' attributes, picked out of a mesh's.
     *
     * @param all The mesh's attributes.
     * @param triangles The triangles.
     * @return Theirs, in order.
     */
    private static int[] attributesOf(int @NonNull [] all, int @NonNull [] triangles) {
        final int[] out = new int[triangles.length * Attributes.PER_TRIANGLE];
        for (int i = 0; i < triangles.length; ++i) {
            System.arraycopy(
                    all,
                    triangles[i] * Attributes.PER_TRIANGLE,
                    out,
                    i * Attributes.PER_TRIANGLE,
                    Attributes.PER_TRIANGLE);
        }
        return out;
    }

    /**
     * Base triangles as a mesh.
     *
     * @param bases The triangles, packed by {@link #base}.
     * @return The mesh.
     */
    private LodMesh meshOf(long @NonNull [] bases) {
        final LodMesh.Builder builder = LodMesh.builder(dag.getOrigin());
        final int[] made = new int[AXES];
        for (long packed : bases) {
            final LodDag.Cluster base = dag.clusters().get(baseCluster(packed));
            final int t = baseTriangle(packed);
            final float[] corners = base.corners();
            for (int corner = 0; corner < AXES; ++corner) {
                final int at = t * TRIANGLE_VALUES + corner * AXES;
                made[corner] = builder.vertex(corners[at], corners[at + 1], corners[at + 2]);
            }
            builder.triangle(made[0], made[1], made[2], base.materials()[t], base.visibility()[t]);
        }
        return builder.build();
    }

    /**
     * The attributes of a baked cluster: each corner keeps the normal it was given, or its
     * triangle's own where it had none, and takes its place in the cluster's bake tile as its
     * texture coordinates, with a tangent along the tile's u.
     *
     * @param corners The cluster's corners.
     * @param transferred The attributes it was given, or {@link Attributes#NONE}.
     * @param layout Its layout in its tile.
     * @return Its attributes.
     */
    private static int[] bakedAttributes(
            float @NonNull [] corners, int @NonNull [] transferred, @NonNull BakeLayout layout) {
        final float[] uv = layout.uvs();
        final int triangles = corners.length / TRIANGLE_VALUES;
        final int[] out = new int[triangles * Attributes.PER_TRIANGLE];
        final double[] a = new double[AXES];
        final double[] b = new double[AXES];
        final double[] c = new double[AXES];
        final double[] face = new double[AXES];
        final double[] tangent = new double[AXES];
        final double[] bitangent = new double[AXES];
        final float[] normal = new float[AXES];
        final float[] along = new float[AXES];
        for (int t = 0; t < triangles; ++t) {
            final int base = t * TRIANGLE_VALUES;
            Geometry.corners(corners, base, a, b, c);
            Geometry.normal(a, b, c, face);
            Geometry.normalize(face);
            tangentFrame(a, b, c, uv, t * AXES * 2, face, tangent, bitangent);
            final boolean keepsNormal =
                    Attributes.textured(transferred, t)
                            && !Attributes.isAveraged(transferred, t * Attributes.PER_TRIANGLE);
            for (int corner = 0; corner < AXES; ++corner) {
                final int at = t * Attributes.PER_TRIANGLE + corner * Attributes.VALUES;
                if (keepsNormal) {
                    Attributes.decodeDirection(transferred[at], normal);
                } else {
                    normal[0] = (float) face[0];
                    normal[1] = (float) face[1];
                    normal[2] = (float) face[2];
                }
                // The tangent at right angles to this corner's normal
                final double along0 =
                        tangent[0] * normal[0] + tangent[1] * normal[1] + tangent[2] * normal[2];
                along[0] = (float) (tangent[0] - normal[0] * along0);
                along[1] = (float) (tangent[1] - normal[1] * along0);
                along[2] = (float) (tangent[2] - normal[2] * along0);
                final double cx = normal[1] * along[2] - normal[2] * along[1];
                final double cy = normal[2] * along[0] - normal[0] * along[2];
                final double cz = normal[0] * along[1] - normal[1] * along[0];
                final boolean flipped =
                        cx * bitangent[0] + cy * bitangent[1] + cz * bitangent[2] < 0;
                out[at] = Attributes.encodeDirection(normal);
                out[at + 1] = (Attributes.encodeDirection(along) & ~1) | (flipped ? 1 : 0);
                final int place = (t * AXES + corner) * 2;
                out[at + 2] =
                        (Float.floatToFloat16(uv[place]) & LOW_16)
                                | (Float.floatToFloat16(uv[place + 1]) << Short.SIZE);
            }
        }
        return out;
    }

    /**
     * The directions a triangle's texture coordinates increase along, in the world.
     *
     * @param a Its first corner.
     * @param b Its second.
     * @param c Its third.
     * @param uv Texture coordinates, u and v of each corner.
     * @param at Where the triangle's start in them.
     * @param face Its unnormalized normal, for a fallback.
     * @param tangent Receives the direction of increasing u, normalized.
     * @param bitangent Receives the direction of increasing v, normalized.
     */
    private static void tangentFrame(
            double @NonNull [] a,
            double @NonNull [] b,
            double @NonNull [] c,
            float @NonNull [] uv,
            int at,
            double @NonNull [] face,
            double @NonNull [] tangent,
            double @NonNull [] bitangent) {
        final double du1 = uv[at + 2] - uv[at];
        final double dv1 = uv[at + 3] - uv[at + 1];
        final double du2 = uv[at + 4] - uv[at];
        final double dv2 = uv[at + 5] - uv[at + 1];
        final double det = du1 * dv2 - du2 * dv1;
        for (int axis = 0; axis < AXES; ++axis) {
            final double e1 = b[axis] - a[axis];
            final double e2 = c[axis] - a[axis];
            tangent[axis] = det == 0 ? 0 : (e1 * dv2 - e2 * dv1) / det;
            bitangent[axis] = det == 0 ? 0 : (e2 * du1 - e1 * du2) / det;
        }
        if (Geometry.dot(tangent, tangent) == 0) {
            // No texture area: any direction across the face will do
            for (int axis = 0; axis < AXES; ++axis) {
                tangent[axis] = b[axis] - a[axis];
            }
            bitangent[0] = face[1] * tangent[2] - face[2] * tangent[1];
            bitangent[1] = face[2] * tangent[0] - face[0] * tangent[2];
            bitangent[2] = face[0] * tangent[1] - face[1] * tangent[0];
        }
        Geometry.normalize(tangent);
        Geometry.normalize(bitangent);
    }

    /**
     * Lay a baked cluster out in the smallest tile with the options' density of texels across the
     * cluster's error, so that it looks no blurrier than the cut allows, with sides up to twice the
     * options' tile, for clusters whose many small charts' gaps take up much of it.
     *
     * @param corners The cluster's corners.
     * @param error The cluster's error.
     * @return The layout.
     */
    private BakeLayout layoutFor(float @NonNull [] corners, double error) {
        return BakeLayout.at(corners, error / bakeDensity(), 2 * options.bakeTile());
    }

    /**
     * Texels across a baked cluster's error, at least 1.
     *
     * @return The density.
     */
    private double bakeDensity() {
        return Math.max(1, options.bakeDensity());
    }

    /** The share of a tile charts are packed into, the rest gaps and corners left over. */
    static final double BAKE_PACKING = 0.6;

    /**
     * Whether a group bakes its output: when baking is on and a child was baked, or some of its
     * input is textured and a tile per output cluster gives the options' density of texels across
     * its children's error, which the group's own is never under. Drawn only where its error is
     * under the threshold, a texel then covers no more than that many pixels, so the bake looks no
     * blurrier than the cut allows. Each output cluster stands for about twice the surface of a
     * child, simplified to half.
     *
     * @param children The group's children.
     * @return True if it bakes.
     */
    private boolean bakes(int @NonNull [] children) {
        if (options.bakeTile() <= 0 || anyCutOut(children)) {
            return false;
        }
        double childError = 0;
        double area = 0;
        boolean textured = false;
        for (int id : children) {
            final LodDag.Cluster cluster = dag.clusters().get(id);
            if (cluster.producer() >= 0
                    && dag.groups().get(cluster.producer()).bakedClusters() > 0) {
                // Baked children have only their tiles' charts left to keep; carry on baking
                return true;
            }
            childError = Math.max(childError, cluster.error());
            textured |= cluster.attributes().length > 0;
            area += Clusters.area(cluster.corners());
        }
        if (!textured || childError <= 0) {
            return false;
        }
        final double clusterArea = 2 * area / children.length;
        final double texels = BAKE_PACKING * options.bakeTile() * options.bakeTile();
        return Math.sqrt(clusterArea / texels) * bakeDensity() <= childError;
    }

    /**
     * Take out a merged group's small parts: connected parts no wider than the children's error, by
     * {@link Geometry#partWidths}, which is also what the measured error charges for them, so
     * folding never raises it; and that go on nowhere past the group: no corner shared with another
     * group or the cell's neighbors, and none on the open border. A part locked only where it rests
     * against another group's faces, as a chest on someone else's floor, folds: taking it out whole
     * leaves no crack. The largest part, by area, always stays, so a group never comes out empty.
     * The parts' triangles stay sources for the blended look, so their color lands on the surfaces
     * around them, as far as those face the same way.
     *
     * @param merged The merged group.
     * @param childError The children's largest error.
     * @param shared The corners other groups or cells share.
     * @param sourceCluster Each merged triangle's source cluster, filtered in place.
     * @param sourceTriangle Each merged triangle's index in its cluster, filtered in place.
     * @return The mesh without its small parts, with the same vertices; or the mesh itself if none
     *     went.
     */
    private LodMesh foldSmallParts(
            @NonNull LodMesh merged,
            double childError,
            @NonNull Set<Grouping.Corner> shared,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        final int[] part = VirtualEdges.components(merged);
        final int vertices = merged.getVertexCount();
        final double[] widths = Geometry.partWidths(merged, part);
        final boolean[] locked = new boolean[vertices];
        for (int v = 0; v < vertices; ++v) {
            final int root = part[v];
            final Grouping.Corner corner =
                    new Grouping.Corner(
                            Float.floatToIntBits(merged.position(v, 0) + 0f),
                            Float.floatToIntBits(merged.position(v, 1) + 0f),
                            Float.floatToIntBits(merged.position(v, 2) + 0f));
            locked[root] |= shared.contains(corner) || openBorder.contains(corner);
        }
        final double[] area = new double[vertices];
        int largest = -1;
        for (int t = 0; t < merged.getTriangleCount(); ++t) {
            final int root = part[merged.corner(t, 0)];
            area[root] += Geometry.triangleArea(merged, t);
            if (largest < 0 || area[root] > area[largest]) {
                largest = root;
            }
        }
        final boolean[] fold = new boolean[vertices];
        boolean any = false;
        for (int root = 0; root < vertices; ++root) {
            if (part[root] != root || locked[root] || root == largest || area[root] <= 0) {
                continue;
            }
            if (widths[root] <= childError) {
                fold[root] = true;
                any = true;
            }
        }
        if (!any) {
            return merged;
        }
        final boolean[] drop = new boolean[merged.getTriangleCount()];
        for (int t = 0; t < drop.length; ++t) {
            drop[t] = fold[part[merged.corner(t, 0)]];
        }
        return dropFaces(merged, drop, sourceCluster, sourceTriangle);
    }

    /**
     * A merged group without some of its triangles, with the same vertices and locks.
     *
     * @param merged The merged group.
     * @param drop Which triangles to leave out.
     * @param sourceCluster Each merged triangle's source cluster, filtered in place.
     * @param sourceTriangle Each merged triangle's index in its cluster, filtered in place.
     * @return The mesh without them.
     */
    private static LodMesh dropFaces(
            @NonNull LodMesh merged,
            boolean @NonNull [] drop,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        final int vertices = merged.getVertexCount();
        final LodMesh.Builder kept =
                LodMesh.builder(merged.getOrigin()).leafError(merged.getLeafError());
        for (int v = 0; v < vertices; ++v) {
            final int at =
                    kept.vertex(
                            merged.position(v, 0), merged.position(v, 1), merged.position(v, 2));
            if (at != v) {
                throw new IllegalStateException("Merged vertices weren't distinct");
            }
            if (merged.isLocked(v)) {
                kept.lock(v);
            }
        }
        final int[] clusters = sourceCluster.toIntArray();
        final int[] triangles = sourceTriangle.toIntArray();
        sourceCluster.clear();
        sourceTriangle.clear();
        for (int t = 0; t < merged.getTriangleCount(); ++t) {
            if (drop[t]) {
                continue;
            }
            if (kept.triangle(
                    merged.corner(t, 0),
                    merged.corner(t, 1),
                    merged.corner(t, 2),
                    merged.material(t),
                    merged.visibility(t))) {
                sourceCluster.addInt(clusters[t]);
                sourceTriangle.addInt(triangles[t]);
            }
        }
        return kept.build();
    }

    /**
     * Whether a group blends its input's look per vertex: when averages are given and its
     * children's error is at least as big as the largest texture repeat among their triangles, so a
     * repeat covers no more than the error threshold's pixels where the group is drawn and its
     * texture can't be told apart. A projected triangle's texture repeats every unit; a textured
     * one's every unit of texture coordinates, measured on it; an averaged one has no texture left.
     *
     * @param children The group's children.
     * @return True if it averages.
     */
    private boolean averages(int @NonNull [] children) {
        if (options.averages() == null || anyCutOut(children)) {
            return false;
        }
        double childError = 0;
        double repeat = 0;
        for (int id : children) {
            final LodDag.Cluster cluster = dag.clusters().get(id);
            childError = Math.max(childError, cluster.error());
            for (int t = 0; t < cluster.triangleCount(); ++t) {
                repeat = Math.max(repeat, repeatOf(cluster, t));
            }
        }
        return childError > 0 && childError >= repeat;
    }

    /**
     * Whether each of a group's merged triangles would go to a volume rather than stay a triangle:
     * a cut out one once the children's error is past its texture's repeat, so its holes can't be
     * told apart, and any one that isn't on a macro-surface at the resolution the group is about to
     * reach, taken as {@link #VOLUME_RESOLUTION_STEP} times its middle triangle's error. The
     * middle, not the largest: one child carrying a large error up from far below would otherwise
     * make the whole group finer than its resolution, though the rest of it is drawn up close.
     *
     * @param children The group's children.
     * @param merged The merged triangles.
     * @param childError The children's largest error.
     * @param sourceCluster Each merged triangle's source cluster.
     * @param sourceTriangle Each merged triangle's index in its cluster.
     * @return Each child's triangles' kinds, by child id; a triangle split in welding takes the
     *     kind of its most volume-like piece.
     */
    private Map<Integer, byte[]> volumeKinds(
            int @NonNull [] children,
            @NonNull LodMesh merged,
            double childError,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        final boolean[] macro =
                MacroSurfaces.classify(merged, medianError(children) * VOLUME_RESOLUTION_STEP);
        final Map<Integer, byte[]> out = new HashMap<>();
        for (int id : children) {
            out.put(id, new byte[dag.clusters().get(id).triangleCount()]);
        }
        for (int f = 0; f < merged.getTriangleCount(); ++f) {
            final int id = sourceCluster.getInt(f);
            final int t = sourceTriangle.getInt(f);
            final LodDag.Cluster cluster = dag.clusters().get(id);
            byte kind = LodDag.VOLUME_NONE;
            if (options.isCutOut(cluster.materials()[t])
                    && (options.volumes() || childError >= repeatOf(cluster, t))) {
                kind = LodDag.VOLUME_CUT_OUT;
            } else if (!macro[f]) {
                kind = LodDag.VOLUME_GEOMETRY;
            }
            final byte[] kinds = out.get(id);
            kinds[t] = (byte) Math.max(kinds[t], kind);
        }
        return out;
    }

    /**
     * Whether a triangle has an edge between two locked corners: a border another group or cell
     * keeps.
     *
     * @param mesh The mesh.
     * @param f The triangle.
     * @return True if it does.
     */
    private static boolean onBorderEdge(@NonNull LodMesh mesh, int f) {
        for (int corner = 0; corner < AXES; ++corner) {
            if (mesh.isLocked(mesh.corner(f, corner))
                    && mesh.isLocked(mesh.corner(f, (corner + 1) % AXES))) {
                return true;
            }
        }
        return false;
    }

    /**
     * What of a group goes to a volume.
     *
     * @param faces Which merged triangles do.
     * @param corners Every merged triangle's corners, before any left, 9 floats each.
     * @param voxelSize How wide the volume's voxels are.
     */
    private record VolumePart(boolean[] faces, float[] corners, double voxelSize) {}

    /**
     * What of a group goes to a volume, if anything is worth it: its triangles finer than its
     * resolution or cut out past their texture's detail ({@link #volumeKinds}), where the voxels
     * they would take are fewer than they are, or all of it its children's volumes stand for. A
     * volume's voxels are {@link #VOXEL_STEP} times its middle child's error wide, and no finer
     * than its children's volumes', or it would take more voxels than they did. Its error is a
     * voxel, which then raises the group's little past what its children already reach. Cut out
     * leaves go at once, their voxels widened until they cost no more than the leaves do.
     *
     * @param children The group's children.
     * @param merged The merged triangles.
     * @param kinds Each child's triangles' kinds.
     * @param sourceCluster Each merged triangle's source cluster.
     * @param sourceTriangle Each merged triangle's index in its cluster.
     * @return What goes, or null for nothing.
     */
    private VolumePart volumePart(
            int @NonNull [] children,
            @NonNull LodMesh merged,
            @NonNull Map<Integer, byte[]> kinds,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        double voxel = medianError(children) * VOXEL_STEP;
        boolean fromChildren = false;
        for (int id : children) {
            final CoverageVolume own = dag.volumeOf(id);
            if (own != null) {
                fromChildren = true;
                voxel = Math.max(voxel, own.voxelSize());
            }
        }
        final int n = merged.getTriangleCount();
        final boolean[] faces = new boolean[n];
        int count = 0;
        int cutOut = 0;
        double area = 0;
        double cutOutArea = 0;
        for (int f = 0; f < n; ++f) {
            final byte[] own = kinds.get(sourceCluster.getInt(f));
            final byte kind = own == null ? LodDag.VOLUME_NONE : own[sourceTriangle.getInt(f)];
            // A triangle on a border edge, between two locked corners, stays: another group or
            // cell keeps that edge, and leaving it would open the border where the volume doesn't
            // reach
            if (kind != LodDag.VOLUME_NONE && !onBorderEdge(merged, f)) {
                faces[f] = true;
                ++count;
                final double faceArea = Geometry.triangleArea(merged, f);
                area += faceArea;
                if (kind == LodDag.VOLUME_CUT_OUT) {
                    ++cutOut;
                    cutOutArea += faceArea;
                }
            }
        }
        if (cutOut > 0) {
            // Cut out leaves go as soon as voxels cost no more than they do: voxels at least that
            // wide
            voxel = Math.max(voxel, Math.sqrt(VOXELS_PER_FACE_AREA * cutOutArea / cutOut));
        }
        if (voxel <= 0) {
            return null;
        }
        if (count == 0 && !fromChildren) {
            return null;
        }
        // A surface passes through about its area over a voxel's face of voxels, and the blur
        // reaches as many again; cut out leaves' voxels are already sized to pass
        if (!fromChildren && cutOut == 0 && VOXELS_PER_FACE_AREA * area / (voxel * voxel) > count) {
            return null;
        }
        final float[] corners = new float[n * TRIANGLE_VALUES];
        final double[] a = new double[AXES];
        final double[] b = new double[AXES];
        final double[] c = new double[AXES];
        for (int f = 0; f < n; ++f) {
            Geometry.corners(merged, f, a, b, c);
            for (int axis = 0; axis < AXES; ++axis) {
                corners[f * TRIANGLE_VALUES + axis] = (float) a[axis];
                corners[f * TRIANGLE_VALUES + AXES + axis] = (float) b[axis];
                corners[f * TRIANGLE_VALUES + 2 * AXES + axis] = (float) c[axis];
            }
        }
        return new VolumePart(faces, corners, voxel);
    }

    /**
     * Split a group's base triangles between its volume and the rest: all of its volume children's
     * go to the volume, and each other one to whichever its nearest merged triangle went to.
     *
     * @param children The group's children.
     * @param bases The group's packed base triangles, its children's in order.
     * @param part What goes to the volume.
     * @return The rest's base triangles, then the volume's.
     */
    private long[][] splitBases(
            int @NonNull [] children, long @NonNull [] bases, @NonNull VolumePart part) {
        final IntArrayList rest = new IntArrayList();
        final IntArrayList inVolume = new IntArrayList();
        final TriangleBvh tree = part.faces().length == 0 ? null : new TriangleBvh(part.corners());
        final TriangleBvh.Scratch scratch = new TriangleBvh.Scratch();
        final double[] middle = new double[AXES];
        int at = 0;
        for (int id : children) {
            final int own = basis.get(id).length;
            final boolean volumeChild = dag.volumeOf(id) != null;
            for (int b = at; b < at + own; ++b) {
                boolean toVolume = volumeChild;
                if (!toVolume && tree != null) {
                    final float[] corners = dag.clusters().get(baseCluster(bases[b])).corners();
                    final int t = baseTriangle(bases[b]) * TRIANGLE_VALUES;
                    for (int axis = 0; axis < AXES; ++axis) {
                        middle[axis] =
                                (corners[t + axis]
                                                + corners[t + AXES + axis]
                                                + corners[t + 2 * AXES + axis])
                                        / AXES;
                    }
                    tree.nearest(middle, Double.POSITIVE_INFINITY, scratch);
                    toVolume = scratch.triangle >= 0 && part.faces()[scratch.triangle];
                }
                (toVolume ? inVolume : rest).addInt(b);
            }
            at += own;
        }
        final long[] restBases = new long[rest.size()];
        for (int i = 0; i < restBases.length; ++i) {
            restBases[i] = bases[rest.getInt(i)];
        }
        final long[] volumeBases = new long[inVolume.size()];
        for (int i = 0; i < volumeBases.length; ++i) {
            volumeBases[i] = bases[inVolume.getInt(i)];
        }
        return new long[][] {restBases, volumeBases};
    }

    /**
     * Voxelize base triangles into a group's volume.
     *
     * @param bases The packed base triangles.
     * @param voxelSize How wide the voxels are.
     * @param children The group's children, whose ids seed the rays, so a build is repeatable.
     * @return The volume.
     */
    private CoverageVolume voxelize(
            long @NonNull [] bases, double voxelSize, int @NonNull [] children) {
        final float[] corners = new float[bases.length * TRIANGLE_VALUES];
        final int[] materials = new int[bases.length];
        for (int b = 0; b < bases.length; ++b) {
            final LodDag.Cluster base = dag.clusters().get(baseCluster(bases[b]));
            final int t = baseTriangle(bases[b]);
            System.arraycopy(
                    base.corners(),
                    t * TRIANGLE_VALUES,
                    corners,
                    b * TRIANGLE_VALUES,
                    TRIANGLE_VALUES);
            materials[b] = base.materials()[t];
        }
        // Children's volumes with no base triangles, as a parent cell's inputs are, stand for
        // leaves
        // only they had: they go in as finer volumes
        final List<CoverageVolume> sources = new ArrayList<>();
        for (int id : children) {
            final CoverageVolume own = dag.volumeOf(id);
            if (own != null && basis.get(id).length == 0) {
                sources.add(own);
            }
        }
        return CoverageVoxelizer.voxelize(
                corners,
                materials,
                options.averages(),
                sources,
                voxelSize,
                Arrays.hashCode(children));
    }

    /**
     * A sphere around a volume's voxels.
     *
     * @param volume The volume.
     * @return x, y, z, radius.
     */
    private static double[] sphereOf(@NonNull CoverageVolume volume) {
        final double[] low = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        final double[] high = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        final double[] origin = volume.origin();
        for (int v = 0; v < volume.size(); ++v) {
            for (int axis = 0; axis < AXES; ++axis) {
                final double at =
                        origin[axis]
                                + CoverageVolume.coordinate(volume.keyOf(v), axis)
                                        * volume.voxelSize();
                low[axis] = Math.min(low[axis], at);
                high[axis] = Math.max(high[axis], at + volume.voxelSize());
            }
        }
        double radius = 0;
        final double[] center = new double[AXES + 1];
        for (int axis = 0; axis < AXES; ++axis) {
            center[axis] = (low[axis] + high[axis]) / 2;
            radius += (high[axis] - low[axis]) * (high[axis] - low[axis]);
        }
        center[AXES] = Math.sqrt(radius) / 2;
        return center;
    }

    /**
     * The error of a group's middle triangle: its children's errors, each standing for its
     * triangles.
     *
     * @param children The children.
     * @return The error.
     */
    private double medianError(int @NonNull [] children) {
        final double[][] errors = new double[children.length][];
        int total = 0;
        for (int i = 0; i < children.length; ++i) {
            final LodDag.Cluster cluster = dag.clusters().get(children[i]);
            errors[i] = new double[] {cluster.error(), cluster.triangleCount()};
            total += cluster.triangleCount();
        }
        Arrays.sort(errors, (a, b) -> Double.compare(a[0], b[0]));
        double seen = 0;
        for (double[] error : errors) {
            seen += error[1];
            if (seen * 2 >= total) {
                return error[0];
            }
        }
        return 0;
    }

    /**
     * Whether any of a group's children has a triangle of a cut out material.
     *
     * @param children The children.
     * @return True if one does.
     */
    boolean anyCutOut(int @NonNull [] children) {
        if (options.cutOut() == null) {
            return false;
        }
        for (int id : children) {
            for (int material : dag.clusters().get(id).materials()) {
                if (options.isCutOut(material)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * How far apart, in world units, a triangle's texture repeats.
     *
     * @param cluster Its cluster.
     * @param t The triangle.
     * @return The distance; 0 for an averaged triangle, infinite for texture coordinates that don't
     *     change across it, whose texture never repeats.
     */
    private static double repeatOf(LodDag.@NonNull Cluster cluster, int t) {
        final int[] attributes = cluster.attributes();
        if (!Attributes.textured(attributes, t)) {
            return PROJECTED_REPEAT;
        }
        final int first = t * Attributes.PER_TRIANGLE;
        if (Attributes.isAveraged(attributes, first)) {
            return 0;
        }
        final float[] corners = cluster.corners();
        final int at = t * TRIANGLE_VALUES;
        final double[] u = new double[AXES];
        final double[] v = new double[AXES];
        for (int axis = 0; axis < AXES; ++axis) {
            u[axis] = corners[at + AXES + axis] - corners[at + axis];
            v[axis] = corners[at + 2 * AXES + axis] - corners[at + axis];
        }
        final double cx = u[1] * v[2] - u[2] * v[1];
        final double cy = u[2] * v[0] - u[0] * v[2];
        final double cz = u[0] * v[1] - u[1] * v[0];
        final double worldArea = Math.sqrt(cx * cx + cy * cy + cz * cz) / 2;
        final float[][] uv = new float[LodMesh.CORNERS][];
        for (int c = 0; c < LodMesh.CORNERS; ++c) {
            uv[c] = Attributes.textureCoordinates(attributes, first + c * Attributes.VALUES);
        }
        final double uvArea =
                Math.abs(
                                (uv[1][0] - uv[0][0]) * (uv[2][1] - uv[0][1])
                                        - (uv[2][0] - uv[0][0]) * (uv[1][1] - uv[0][1]))
                        / 2;
        if (uvArea <= 0) {
            return worldArea <= 0 ? 0 : Double.POSITIVE_INFINITY;
        }
        return Math.sqrt(worldArea / uvArea);
    }

    /**
     * What an input triangle looks like averaged: an averaged triangle's corners' looks, evened
     * out, or else its material's average. A named averaged corner's look is its material's average
     * times its shade.
     *
     * @param attributes Its cluster's attributes.
     * @param t The triangle.
     * @param material Its material.
     * @param out Receives the {@link MaterialAverages#VALUES} values.
     * @return The material the look is mostly of: a named triangle's first corner's, else its own.
     */
    private int lookOf(int @NonNull [] attributes, int t, int material, float @NonNull [] out) {
        final int first = t * Attributes.PER_TRIANGLE;
        if (Attributes.textured(attributes, t) && Attributes.isAveraged(attributes, first)) {
            Arrays.fill(out, 0);
            final float[] corner = new float[MaterialAverages.VALUES];
            for (int c = 0; c < LodMesh.CORNERS; ++c) {
                final int at = first + c * Attributes.VALUES;
                if (Attributes.isNamedAverage(attributes, at)) {
                    lookOfNamed(attributes, at, corner);
                } else {
                    Attributes.averageOf(attributes, at, corner);
                }
                for (int k = 0; k < out.length; ++k) {
                    out[k] += corner[k] / LodMesh.CORNERS;
                }
            }
            return Attributes.isNamedAverage(attributes, first)
                    ? Attributes.namedMaterial(attributes, first)
                    : material;
        }
        final float[] average = options.averages().average(material);
        System.arraycopy(average == null ? UNKNOWN_LOOK : average, 0, out, 0, out.length);
        return material;
    }

    /**
     * A named averaged corner's look: its material's average, its color times its shade.
     *
     * @param attributes Corners' ints.
     * @param at Where the corner starts.
     * @param out Receives the {@link MaterialAverages#VALUES} values.
     */
    private void lookOfNamed(int @NonNull [] attributes, int at, float @NonNull [] out) {
        final float[] average =
                options.averages().average(Attributes.namedMaterial(attributes, at));
        System.arraycopy(average == null ? UNKNOWN_LOOK : average, 0, out, 0, out.length);
        final float shade = Attributes.namedShade(attributes, at);
        for (int c = 0; c < AXES; ++c) {
            out[MaterialAverages.RED + c] *= shade;
        }
    }

    /**
     * Find a merged group's seams, from its triangles' sources: each corner takes its source
     * triangle's attributes where it lies, which are the source corner's own except where welding
     * T-junctions split a triangle.
     *
     * @param merged The merged group.
     * @param sourceCluster Each merged triangle's source cluster.
     * @param sourceTriangle Each merged triangle's triangle in it.
     * @return The seams.
     */
    private Seams seams(
            @NonNull LodMesh merged,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        final int triangles = merged.getTriangleCount();
        final int[] kinds = new int[triangles];
        final int[] attributes = new int[triangles * Attributes.PER_TRIANGLE];
        final double[] position = new double[AXES];
        final double[] weights = new double[AXES];
        for (int t = 0; t < triangles; ++t) {
            final LodDag.Cluster cluster = dag.clusters().get(sourceCluster.getInt(t));
            final int s = sourceTriangle.getInt(t);
            final int[] source = cluster.attributes();
            if (!Attributes.textured(source, s)) {
                kinds[t] = Seams.KIND_PROJECTED;
                continue;
            }
            if (Attributes.noTextureCoordinates(source[s * Attributes.PER_TRIANGLE + 2])) {
                kinds[t] = Seams.KIND_AVERAGED;
                continue;
            }
            kinds[t] = Seams.KIND_TEXTURED;
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = merged.corner(t, corner);
                for (int axis = 0; axis < AXES; ++axis) {
                    position[axis] = merged.position(v, axis);
                }
                AttributeTransfer.weights(
                        cluster.corners(), s * TRIANGLE_VALUES, position, weights);
                Attributes.blend(
                        source,
                        s * Attributes.PER_TRIANGLE,
                        weights,
                        attributes,
                        t * Attributes.PER_TRIANGLE + corner * Attributes.VALUES);
            }
        }
        return Seams.find(merged, kinds, attributes);
    }

    /**
     * The source triangles output triangles started as: each output triangle keeps the identity of
     * a merged triangle through simplifying, and each merged triangle came from a child's triangle.
     *
     * @param faceIds Which merged triangle each simplified triangle started as.
     * @param triangles The simplified triangles in this cluster.
     * @param sourceCluster Each merged triangle's source cluster.
     * @param sourceTriangle Each merged triangle's triangle in it.
     * @return Their origins.
     */
    private AttributeTransfer.Origins origins(
            int @NonNull [] faceIds,
            int @NonNull [] triangles,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        final float[] corners = new float[triangles.length * TRIANGLE_VALUES];
        final int[] attributes = new int[triangles.length * Attributes.PER_TRIANGLE];
        final int[] materials = new int[triangles.length];
        for (int i = 0; i < triangles.length; ++i) {
            final int f = faceIds[triangles[i]];
            final LodDag.Cluster cluster = dag.clusters().get(sourceCluster.getInt(f));
            final int s = sourceTriangle.getInt(f);
            System.arraycopy(
                    cluster.corners(),
                    s * TRIANGLE_VALUES,
                    corners,
                    i * TRIANGLE_VALUES,
                    TRIANGLE_VALUES);
            if (cluster.attributes().length > 0) {
                System.arraycopy(
                        cluster.attributes(),
                        s * Attributes.PER_TRIANGLE,
                        attributes,
                        i * Attributes.PER_TRIANGLE,
                        Attributes.PER_TRIANGLE);
            }
            materials[i] = cluster.materials()[s];
        }
        return new AttributeTransfer.Origins(corners, attributes, materials);
    }

    /**
     * Give the attribute transfer each textured source triangle once, in the chart its merged
     * triangle is in.
     *
     * @param transfer The transfer.
     * @param seams The group's seams, or null to give every source in no chart.
     * @param sourceCluster Each merged triangle's source cluster.
     * @param sourceTriangle Each merged triangle's triangle in it.
     */
    private void addSources(
            @NonNull AttributeTransfer transfer,
            Seams seams,
            @NonNull IntArrayList sourceCluster,
            @NonNull IntArrayList sourceTriangle) {
        final LongIntMap added = new LongIntMap(sourceCluster.size());
        for (int t = 0; t < sourceCluster.size(); ++t) {
            final int id = sourceCluster.getInt(t);
            final int s = sourceTriangle.getInt(t);
            final LodDag.Cluster cluster = dag.clusters().get(id);
            if (!Attributes.textured(cluster.attributes(), s)
                    || added.putIfAbsent(LongIntMap.pair(id, s), 0) != LongIntMap.MISSING) {
                continue;
            }
            transfer.add(
                    cluster.corners(),
                    s * TRIANGLE_VALUES,
                    cluster.attributes(),
                    s * Attributes.PER_TRIANGLE,
                    cluster.materials()[s],
                    seams == null ? AttributeTransfer.ANY_CHART : seams.charts[t]);
        }
    }

    /**
     * A mesh's average edge length, each edge counted once.
     *
     * @param mesh The mesh.
     * @return The length, or the leaves' if the mesh has no edges.
     */
    private double averageEdge(@NonNull LodMesh mesh) {
        final LongIntMap seen = KeptMaps.take(AVERAGED_EDGES, mesh.getTriangleCount() * AXES);
        double total = 0;
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = mesh.corner(t, corner);
                final int w = mesh.corner(t, (corner + 1) % AXES);
                if (seen.putIfAbsent(LodMesh.edgeKey(v, w), 0) == LongIntMap.MISSING) {
                    double d = 0;
                    for (int axis = 0; axis < AXES; ++axis) {
                        final double delta = mesh.position(v, axis) - mesh.position(w, axis);
                        d += delta * delta;
                    }
                    total += Math.sqrt(d);
                }
            }
        }
        return seen.size() == 0 ? leafEdge : total / seen.size();
    }

    /**
     * Count a mesh's edges, and those between two locked vertices.
     *
     * @param mesh The mesh.
     * @return The locked edges, then all edges.
     */
    private static int[] countEdges(@NonNull LodMesh mesh) {
        final LongIntMap edges = KeptMaps.take(COUNTED_EDGES, mesh.getTriangleCount() * AXES);
        int locked = 0;
        for (int t = 0; t < mesh.getTriangleCount(); ++t) {
            for (int corner = 0; corner < AXES; ++corner) {
                final int v = mesh.corner(t, corner);
                final int w = mesh.corner(t, (corner + 1) % AXES);
                if (edges.putIfAbsent(LodMesh.edgeKey(v, w), 0) == LongIntMap.MISSING
                        && mesh.isLocked(v)
                        && mesh.isLocked(w)) {
                    ++locked;
                }
            }
        }
        return new int[] {locked, edges.size()};
    }

    /** Each thread's map for countEdges. */
    private static final ThreadLocal<LongIntMap> COUNTED_EDGES = KeptMaps.perThread();

    /** Each thread's map for averageEdge. */
    private static final ThreadLocal<LongIntMap> AVERAGED_EDGES = KeptMaps.perThread();

    /**
     * Each builder thread's transfer of the input's look, reset for each group that averages, so
     * its grid lists keep their room.
     */
    private static final ThreadLocal<AverageTransfer> AVERAGES =
            ThreadLocal.withInitial(() -> new AverageTransfer(null));
}
