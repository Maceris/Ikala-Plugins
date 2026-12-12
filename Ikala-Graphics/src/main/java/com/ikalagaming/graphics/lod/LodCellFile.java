package com.ikalagaming.graphics.lod;

import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.AssetMetadata;
import com.ikalagaming.graphics.asset.AssetWriter;
import com.ikalagaming.graphics.asset.KnownSections;
import com.ikalagaming.graphics.asset.Section;
import com.ikalagaming.graphics.asset.SectionTag;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One region cell of a {@link LodStore} in an {@code .ika} file, so a cell whose inputs haven't
 * changed is read instead of built (see {@link LodCache}). The file holds the cell's DAG whole:
 * every cluster with its corners, materials and visibility, and every group; meshes are made again
 * from the corners when the cell is drawn.
 *
 * <p>Sections, little endian, each record starting with its own size in bytes:
 *
 * <ul>
 *   <li>{@code LCEL}: the cell: its key's level and place, the DAG's origin, its leaf edge lengths,
 *       why building stopped, the sections its leaves' section indices stand for, and, for a
 *       parent, which child cluster each of its first clusters is.
 *   <li>{@code LCLU}: a count, then a record per cluster in id order.
 *   <li>{@code LGRP}: a count, then a record per group in id order.
 * </ul>
 *
 * <p>And only where the DAG has them:
 *
 * <ul>
 *   <li>{@code LVOL}: its clusters' coverage volumes.
 *   <li>{@code LBAK}: what its baked clusters' tile texels stand for, until they are baked, as a
 *       whole DAG the asset workbench builds keeps them (see {@link LodDagCache}).
 *   <li>{@code LKND}: which of its consumed clusters' triangles would go to volumes.
 * </ul>
 *
 * <p>The META section names the exporter and the builder version, and holds the cache key, which a
 * reader checks against the one it looked for.
 */
public final class LodCellFile {

    /** The cell section. */
    public static final int LCEL = SectionTag.of("LCEL");

    /** The cluster section. */
    public static final int LCLU = SectionTag.of("LCLU");

    /** The group section. */
    public static final int LGRP = SectionTag.of("LGRP");

    /** The coverage volume section, only in cells with volumes. */
    public static final int LVOL = SectionTag.of("LVOL");

    /** The bake section, only in DAGs with tiles still to bake. */
    public static final int LBAK = SectionTag.of("LBAK");

    /** The volume kinds section, only in DAGs that worked them out. */
    public static final int LKND = SectionTag.of("LKND");

    /** The version of the coverage volume section: 2 added each voxel's material and shade. */
    public static final int VOLUMES_VERSION = 2;

    /** The version of the group section: 2 added each group's outputs' bake tiles. */
    public static final int GROUPS_VERSION = 2;

    /** The version of every section but the clusters, groups and volumes. */
    public static final int VERSION = 1;

    /**
     * The version of the clusters section: 2 added each cluster's attributes; 3 stores each
     * cluster's distinct vertices once, with a 16-bit index per corner, about half the size.
     */
    public static final int CLUSTERS_VERSION = 3;

    /** The most vertices a cluster's table can hold, as its corners index it with 16 bits. */
    private static final int MAX_VERTICES = 1 << Short.SIZE;

    /** The exporter named in the metadata. */
    public static final String EXPORTER = "Ikala-Graphics LodStore";

    /** The metadata key of the cache key. */
    public static final String KEY = "lod.key";

    /** How a problem with a cluster's record starts, before the cluster's id. */
    public static final String CLUSTER_PROBLEM = "Cluster ";

    /** How a problem with a group's record starts, before the group's id. */
    public static final String GROUP_PROBLEM = "Group ";

    /** Coordinates in a position. */
    private static final int AXES = 3;

    /** Values in a sphere. */
    private static final int SPHERE_VALUES = 4;

    /** Values in a triangle's corners. */
    private static final int TRIANGLE_VALUES = Clusters.TRIANGLE_VALUES;

    /** Ints in a stored input: the child cell's level, x, y, z and the cluster id. */
    private static final int INPUT_INTS = 5;

    /** Bytes in a cluster record before its vertices and triangles. */
    private static final int CLUSTER_HEADER_BYTES =
            Integer.BYTES * 8 + Double.BYTES * (1 + 2 * SPHERE_VALUES);

    /** Bytes each triangle takes in a cluster record: its corner indices, material, visibility. */
    private static final int TRIANGLE_BYTES =
            LodMesh.CORNERS * Short.BYTES + Integer.BYTES + Float.BYTES;

    /** Bytes in a group record besides its children, outputs and bake tiles. */
    private static final int GROUP_HEADER_BYTES =
            Integer.BYTES * 5
                    + Double.BYTES * (3 + SPHERE_VALUES)
                    + Integer.BYTES * 7
                    + Long.BYTES
                    + Integer.BYTES;

    /**
     * Where the section count is in the cell record: after its size, key, origin and two leaf
     * edges. The input count and the stop reason's length follow it.
     */
    static final int CELL_SECTIONS_AT = Integer.BYTES * 5 + Double.BYTES * (AXES + 2);

    /** Where the input count is in the cell record. */
    static final int CELL_INPUTS_AT = CELL_SECTIONS_AT + Integer.BYTES;

    /** Where the stop reason's length is in the cell record. */
    static final int CELL_REASON_AT = CELL_INPUTS_AT + Integer.BYTES;

    /** Where the level is in a cluster record, which starts with its size and id. */
    static final int CLUSTER_LEVEL_AT = Integer.BYTES * 2;

    /** Where the triangle count is in a cluster record. */
    static final int CLUSTER_TRIANGLES_AT = CLUSTER_LEVEL_AT + Integer.BYTES;

    /**
     * Where the vertex count is in a cluster record: after its triangle count, producer, section,
     * error and two spheres.
     */
    static final int CLUSTER_VERTICES_AT =
            CLUSTER_TRIANGLES_AT + Integer.BYTES * 3 + Double.BYTES * (1 + 2 * SPHERE_VALUES);

    /** Where the child count is in a group record, which starts with its size, id and level. */
    static final int GROUP_CHILDREN_AT = Integer.BYTES * 3;

    /** Where the output count is in a group record. */
    static final int GROUP_OUTPUTS_AT = GROUP_CHILDREN_AT + Integer.BYTES;

    /**
     * Where the children start in a group record. The outputs follow them, then the bake tile
     * count.
     */
    static final int GROUP_CHILDREN_START = GROUP_HEADER_BYTES - Integer.BYTES;

    /** Bytes in a coverage volume record before its voxels: its cluster, origin, size and count. */
    private static final int VOLUME_HEADER_BYTES = Integer.BYTES * 2 + Double.BYTES * (AXES + 1);

    /** Bytes each voxel takes in a coverage volume record. */
    private static final int VOXEL_BYTES =
            Long.BYTES
                    + Float.BYTES
                            * (1 + CoverageVolume.SGGX_VALUES + CoverageVolume.COLOR_VALUES + 3)
                    + Integer.BYTES;

    /**
     * The most triangles a cluster read from a file may have. Clusters are split at {@link
     * Clusters#MAX_TRIANGLES} and only rarely end up larger, so this is far past any real one; it
     * is there because a triangle takes 14 bytes in the file but up to 80 once read, so the bytes
     * left alone would let a forged count ask for several times the file's size.
     */
    private static final int MAX_CLUSTER_TRIANGLES = 1 << 20;

    /**
     * The most sections a cell read from a file may stand for. A cell holds a cube of a few
     * sections a side; each takes 12 bytes in the file but an object of its own once read.
     */
    private static final int MAX_CELL_SECTIONS = 1 << 20;

    /**
     * The most levels a DAG read from a file may have. Each level about halves the triangles, so
     * real DAGs have a few dozen at most; the DAG sizes tables by its level count.
     */
    private static final int MAX_LEVELS = 256;

    /** What clusters are called in messages about counts. */
    private static final String CLUSTERS_NAME = "clusters";

    /**
     * A cell as stored.
     *
     * @param key Its key in the store.
     * @param cell The cell.
     */
    record Stored(LodStore.@NonNull CellKey key, LodStore.@NonNull Cell cell) {}

    /**
     * The sections a reader of these files knows.
     *
     * @return The known sections.
     */
    public static KnownSections known() {
        return KnownSections.graphics()
                .with(LCEL, VERSION)
                .with(LCLU, CLUSTERS_VERSION)
                .with(LGRP, GROUPS_VERSION)
                .with(LVOL, VOLUMES_VERSION)
                .with(LBAK, VERSION)
                .with(LKND, VERSION);
    }

    /**
     * Encode a cell as a file.
     *
     * @param cacheKey The cache key, written into the metadata.
     * @param builderVersion The builder version, written into the metadata.
     * @param key The cell's key in the store.
     * @param cell The cell.
     * @return The writer, ready to write.
     */
    static AssetWriter encode(
            @NonNull String cacheKey,
            int builderVersion,
            LodStore.@NonNull CellKey key,
            LodStore.@NonNull Cell cell) {
        final AssetWriter writer =
                new AssetWriter()
                        .metadata(
                                AssetMetadata.of(EXPORTER, String.valueOf(builderVersion))
                                        .with(KEY, cacheKey))
                        .section(LCEL, VERSION, true, encodeCell(key, cell))
                        .section(LCLU, CLUSTERS_VERSION, true, encodeClusters(cell.dag()))
                        .section(LGRP, GROUPS_VERSION, true, encodeGroups(cell.dag()));
        final ByteBuffer volumes = encodeVolumes(cell.dag());
        if (volumes != null) {
            writer.section(LVOL, VOLUMES_VERSION, true, volumes);
        }
        if (!cell.dag().bakes().isEmpty()) {
            writer.section(LBAK, VERSION, true, encodeBakes(cell.dag()));
        }
        if (!cell.dag().volumeKinds().isEmpty()) {
            writer.section(LKND, VERSION, true, encodeKinds(cell.dag()));
        }
        return writer;
    }

    /**
     * Encode every bake mapping: a count, then each one's cluster id and mapping.
     *
     * @param dag The DAG.
     * @return The data.
     */
    private static ByteBuffer encodeBakes(@NonNull LodDag dag) {
        final List<Integer> ids = new ArrayList<>(dag.bakes().keySet());
        ids.sort(null);
        int size = Integer.BYTES;
        for (int id : ids) {
            size += Integer.BYTES + dag.bakes().get(id).bytes();
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(ids.size());
        for (int id : ids) {
            out.putInt(id);
            dag.bakes().get(id).write(out);
        }
        return out.flip();
    }

    /**
     * Decode the bake mappings into a DAG.
     *
     * @param in The data.
     * @param dag The DAG.
     * @param clusters How many clusters it has.
     */
    private static void decodeBakes(@NonNull ByteBuffer in, @NonNull LodDag dag, int clusters) {
        // Each is at least its cluster id and a bake's width and height
        final int count = count(in.getInt(), Integer.BYTES * 3, in, clusters, "bakes");
        for (int i = 0; i < count; ++i) {
            dag.setBake(clusterId(in.getInt(), clusters), BakeTexels.read(in));
        }
    }

    /**
     * Encode every cluster's volume kinds: a count, then each one's cluster id, length and kinds.
     *
     * @param dag The DAG.
     * @return The data.
     */
    private static ByteBuffer encodeKinds(@NonNull LodDag dag) {
        final List<Integer> ids = new ArrayList<>(dag.volumeKinds().keySet());
        ids.sort(null);
        int size = Integer.BYTES;
        for (int id : ids) {
            size += Integer.BYTES * 2 + dag.volumeKinds().get(id).length;
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(ids.size());
        for (int id : ids) {
            final byte[] kinds = dag.volumeKinds().get(id);
            out.putInt(id).putInt(kinds.length).put(kinds);
        }
        return out.flip();
    }

    /**
     * Decode the volume kinds into a DAG.
     *
     * @param in The data.
     * @param dag The DAG.
     * @param clusters How many clusters it has.
     */
    private static void decodeKinds(@NonNull ByteBuffer in, @NonNull LodDag dag, int clusters) {
        final int count = count(in.getInt(), Integer.BYTES * 2, in, clusters, "volume kind lists");
        for (int i = 0; i < count; ++i) {
            final int id = clusterId(in.getInt(), clusters);
            final int length =
                    count(in.getInt(), Byte.BYTES, in, Integer.MAX_VALUE, "volume kinds");
            final byte[] kinds = new byte[length];
            in.get(kinds);
            dag.setVolumeKinds(id, kinds);
        }
    }

    /**
     * Decode a cell from a file.
     *
     * @param file The file.
     * @param cacheKey The cache key it must hold.
     * @param builderVersion The builder version it must have been written by.
     * @return The cell.
     * @throws IllegalArgumentException If it isn't the cell looked for, or doesn't make sense.
     */
    static Stored decode(@NonNull AssetFile file, @NonNull String cacheKey, int builderVersion) {
        final AssetMetadata metadata = file.metadata();
        if (!cacheKey.equals(metadata.properties().get(KEY))) {
            throw new IllegalArgumentException("The file holds another cell");
        }
        if (!String.valueOf(builderVersion)
                .equals(metadata.properties().get(AssetMetadata.EXPORTER_VERSION))) {
            throw new IllegalArgumentException("The file was built by another builder version");
        }
        final ByteBuffer cellData = require(file, LCEL);
        final ByteBuffer clusterData = require(file, LCLU);
        final ByteBuffer groupData = require(file, LGRP);
        // Read first, as it bounds the cell's inputs
        final int clusters =
                count(
                        clusterData.getInt(),
                        CLUSTER_HEADER_BYTES,
                        clusterData,
                        Integer.MAX_VALUE,
                        CLUSTERS_NAME);

        // The cell
        final int cellStart = cellData.position();
        final int cellSize = cellData.getInt();
        final LodStore.CellKey key =
                new LodStore.CellKey(
                        cellData.getInt(), cellData.getInt(), cellData.getInt(), cellData.getInt());
        final double[] origin = new double[AXES];
        for (int axis = 0; axis < AXES; ++axis) {
            origin[axis] = cellData.getDouble();
        }
        final double cellLeafEdge = cellData.getDouble();
        final double dagLeafEdge = cellData.getDouble();
        final int sectionCount =
                count(
                        cellData.getInt(),
                        AXES * Integer.BYTES,
                        cellData,
                        MAX_CELL_SECTIONS,
                        "sections");
        final int inputCount = count(cellData.getInt(), 0, cellData, clusters, "inputs");
        final int reasonLength = count(cellData.getInt(), 0, cellData, Integer.MAX_VALUE, "reason");
        // All three lists follow the counts, so the data left must hold them together
        fits(
                Math.addExact(
                        Math.addExact(
                                Math.multiplyExact((long) sectionCount, AXES * Integer.BYTES),
                                Math.multiplyExact((long) inputCount, INPUT_INTS * Integer.BYTES)),
                        reasonLength),
                cellData,
                "The cell's sections, inputs and reason");
        final List<LodStore.SectionPos> sections = new ArrayList<>(sectionCount);
        for (int i = 0; i < sectionCount; ++i) {
            sections.add(
                    new LodStore.SectionPos(
                            cellData.getInt(), cellData.getInt(), cellData.getInt()));
        }
        final List<LodStore.Input> inputs = new ArrayList<>(inputCount);
        for (int i = 0; i < inputCount; ++i) {
            final LodStore.CellKey child =
                    new LodStore.CellKey(
                            cellData.getInt(),
                            cellData.getInt(),
                            cellData.getInt(),
                            cellData.getInt());
            inputs.add(new LodStore.Input(child, cellData.getInt()));
        }
        final byte[] reason = new byte[reasonLength];
        cellData.get(reason);
        if (cellData.position() - cellStart != cellSize) {
            throw new IllegalArgumentException("The cell record's size doesn't match");
        }

        final LodDag dag = new LodDag(origin);
        for (int i = 0; i < clusters; ++i) {
            dag.add(decodeCluster(clusterData));
        }
        final int groups =
                count(
                        groupData.getInt(),
                        GROUP_HEADER_BYTES,
                        groupData,
                        Integer.MAX_VALUE,
                        "groups");
        for (int i = 0; i < groups; ++i) {
            dag.add(decodeGroup(groupData, clusters));
        }
        final ByteBuffer volumeData = file.section(LVOL).map(Section::data).orElse(null);
        if (volumeData != null) {
            decodeVolumes(volumeData, dag, clusters);
        }
        final ByteBuffer bakeData = file.section(LBAK).map(Section::data).orElse(null);
        if (bakeData != null) {
            decodeBakes(bakeData, dag, clusters);
        }
        final ByteBuffer kindData = file.section(LKND).map(Section::data).orElse(null);
        if (kindData != null) {
            decodeKinds(kindData, dag, clusters);
        }
        dag.setLeafEdge(dagLeafEdge);
        dag.setStopReason(new String(reason, StandardCharsets.UTF_8));
        for (LodStore.Input input : inputs) {
            if (input.cluster() < 0) {
                throw new IllegalArgumentException("An input names no cluster");
            }
        }
        if (inputs.size() > clusters) {
            throw new IllegalArgumentException("More inputs than clusters");
        }
        return new Stored(
                key,
                new LodStore.Cell(dag, List.copyOf(inputs), cellLeafEdge, List.copyOf(sections)));
    }

    /**
     * Where each cluster's record lies in a cell file, to read clusters one at a time later.
     *
     * @param file The file, written by {@link #encode}.
     * @return Each cluster's start in bytes from the start of the file, in id order, then where the
     *     last one ends.
     * @throws IllegalArgumentException If the file has no cluster section or its records don't add
     *     up.
     */
    static long[] clusterPlaces(@NonNull Path file) {
        AssetFile.Place place = null;
        for (AssetFile.Place p : AssetFile.locate(file)) {
            if (p.tag() == LCLU) {
                place = p;
            }
        }
        if (place == null) {
            throw new IllegalArgumentException(file + " has no clusters");
        }
        final AssetFile.Place clusters = place;
        // Only the records' lengths are kept, so the section can be read into a reused buffer
        return AssetFile.withBytes(
                file,
                clusters.offset(),
                Math.toIntExact(clusters.length()),
                in -> {
                    final int count =
                            count(
                                    in.getInt(),
                                    CLUSTER_HEADER_BYTES,
                                    in,
                                    Integer.MAX_VALUE - 1,
                                    CLUSTERS_NAME);
                    final long[] starts = new long[count + 1];
                    for (int i = 0; i < count; ++i) {
                        final int at = in.position();
                        starts[i] = clusters.offset() + at;
                        final int size = in.getInt(at);
                        if (size < CLUSTER_HEADER_BYTES || size > in.remaining()) {
                            throw new IllegalArgumentException(
                                    file
                                            + "'s cluster "
                                            + i
                                            + " has a record of "
                                            + size
                                            + " bytes");
                        }
                        in.position(at + size);
                    }
                    starts[count] = clusters.offset() + in.position();
                    if (in.position() > clusters.length()) {
                        throw new IllegalArgumentException(
                                file + "'s cluster records run past their section");
                    }
                    return starts;
                });
    }

    /**
     * Read one cluster from a cell file.
     *
     * @param file The file.
     * @param start Where its record starts, see {@link #clusterPlaces}.
     * @param end Where it ends.
     * @return The cluster.
     */
    static LodDag.Cluster readCluster(@NonNull Path file, long start, long end) {
        return decodeCluster(AssetFile.read(file, start, Math.toIntExact(end - start)));
    }

    /**
     * A required section's data.
     *
     * @param file The file.
     * @param tag The section's tag.
     * @return Its data, little endian.
     * @throws IllegalArgumentException If it's missing.
     */
    private static ByteBuffer require(@NonNull AssetFile file, int tag) {
        return file.section(tag)
                .map(Section::data)
                .orElseThrow(
                        () ->
                                new IllegalArgumentException(
                                        "No " + SectionTag.toString(tag) + " section"));
    }

    /**
     * Check a count read from a file before anything that size is made: it must be in range, and
     * the data left must hold that many items, so a corrupt or forged count fails here instead of
     * asking for more memory than the file could ever fill.
     *
     * @param count The count.
     * @param itemBytes The fewest bytes each item takes in the data after the count, or 0 if they
     *     are checked later.
     * @param in The data, just past the count.
     * @param max The most there may be.
     * @param what What is counted, for the message.
     * @return The count.
     * @throws IllegalArgumentException If it is negative, over the most, or past the data's end.
     */
    private static int count(
            int count, int itemBytes, @NonNull ByteBuffer in, int max, @NonNull String what) {
        if (count < 0 || count > max) {
            throw new IllegalArgumentException(
                    "A count of " + count + " " + what + ", not 0 to " + max);
        }
        fits(Math.multiplyExact((long) count, itemBytes), in, what);
        return count;
    }

    /**
     * Check that the data left holds what a file says comes next.
     *
     * @param bytes The fewest bytes it takes.
     * @param in The data, at its start.
     * @param what What it is, for the message.
     * @throws IllegalArgumentException If the data ends first.
     */
    private static void fits(long bytes, @NonNull ByteBuffer in, @NonNull String what) {
        if (bytes > in.remaining()) {
            throw new IllegalArgumentException(
                    what + " take " + bytes + " bytes, but only " + in.remaining() + " are left");
        }
    }

    /**
     * Encode the cell record.
     *
     * @param key The cell's key.
     * @param cell The cell.
     * @return The data.
     */
    private static ByteBuffer encodeCell(
            LodStore.@NonNull CellKey key, LodStore.@NonNull Cell cell) {
        final byte[] reason = cell.dag().getStopReason().getBytes(StandardCharsets.UTF_8);
        final int size =
                Integer.BYTES * 4
                        + Double.BYTES * (AXES + 2)
                        + Integer.BYTES * 3
                        + cell.sections().size() * AXES * Integer.BYTES
                        + cell.inputs().size() * INPUT_INTS * Integer.BYTES
                        + reason.length
                        + Integer.BYTES;
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(size);
        out.putInt(key.level()).putInt(key.x()).putInt(key.y()).putInt(key.z());
        for (int axis = 0; axis < AXES; ++axis) {
            out.putDouble(cell.dag().getOrigin()[axis]);
        }
        out.putDouble(cell.leafEdge());
        out.putDouble(cell.dag().getLeafEdge());
        assert out.position() == CELL_SECTIONS_AT : "The cell record's layout changed";
        out.putInt(cell.sections().size());
        out.putInt(cell.inputs().size());
        out.putInt(reason.length);
        for (LodStore.SectionPos section : cell.sections()) {
            out.putInt(section.x()).putInt(section.y()).putInt(section.z());
        }
        for (LodStore.Input input : cell.inputs()) {
            final LodStore.CellKey child = input.child();
            out.putInt(child.level()).putInt(child.x()).putInt(child.y()).putInt(child.z());
            out.putInt(input.cluster());
        }
        out.put(reason);
        return out.flip();
    }

    /**
     * Encode every cluster.
     *
     * @param dag The DAG.
     * @return The data.
     */
    private static ByteBuffer encodeClusters(@NonNull LodDag dag) {
        final List<Packed> packed = new ArrayList<>(dag.clusters().size());
        int size = Integer.BYTES;
        for (LodDag.Cluster cluster : dag.clusters()) {
            final Packed one = pack(cluster);
            packed.add(one);
            size += clusterSize(cluster, one);
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(dag.clusters().size());
        for (int c = 0; c < packed.size(); ++c) {
            final LodDag.Cluster cluster = dag.clusters().get(c);
            final Packed one = packed.get(c);
            final int start = out.position();
            out.putInt(clusterSize(cluster, one));
            out.putInt(cluster.id());
            assert out.position() - start == CLUSTER_LEVEL_AT : "The cluster layout changed";
            out.putInt(cluster.level());
            out.putInt(cluster.triangleCount());
            out.putInt(cluster.producer());
            out.putInt(cluster.section());
            out.putDouble(cluster.error());
            putSphere(out, cluster.bound());
            putSphere(out, cluster.tight());
            assert out.position() - start == CLUSTER_VERTICES_AT : "The cluster layout changed";
            out.putInt(one.vertexCount());
            out.putInt(one.attributes() == null ? 0 : 1);
            for (float value : one.positions()) {
                out.putFloat(value);
            }
            if (one.attributes() != null) {
                for (int value : one.attributes()) {
                    out.putInt(value);
                }
            }
            for (short index : one.indices()) {
                out.putShort(index);
            }
            for (int material : cluster.materials()) {
                out.putInt(material);
            }
            for (float seen : cluster.visibility()) {
                out.putFloat(seen);
            }
        }
        return out.flip();
    }

    /**
     * A cluster's corners as a table of distinct vertices and an index per corner.
     *
     * @param vertexCount How many distinct vertices there are.
     * @param positions Their positions, three floats each.
     * @param attributes Their attributes, {@link Attributes#VALUES} ints each, or null if the
     *     cluster has none.
     * @param indices Each corner's vertex, unsigned.
     */
    private record Packed(int vertexCount, float[] positions, int[] attributes, short[] indices) {}

    /**
     * Room for finding a cluster's distinct vertices, kept on each thread: a vertex is its
     * position's bits and its first three attributes, the normal, tangent and texture coordinates.
     */
    private static final class PackScratch {
        /** The distinct vertices' positions so far. */
        float[] positions = new float[0];

        /** Their attributes. */
        int[] kept = new int[0];

        /** Each slot's vertex plus one, 0 where empty, by {@link #vertexHash}. */
        int[] table = new int[0];

        /** The table size in use less one. */
        int mask;

        /**
         * Make room for a cluster's corners and empty the table.
         *
         * @param corners How many corners the cluster has.
         * @return This scratch.
         */
        PackScratch reserve(int corners) {
            if (positions.length < corners * AXES) {
                positions = new float[corners * AXES];
                kept = new int[corners * Attributes.VALUES];
            }
            final int size = Integer.highestOneBit(Math.max(MIN_TABLE, corners * 2) - 1) << 1;
            if (table.length < size) {
                table = new int[size];
            } else {
                Arrays.fill(table, 0, size, 0);
            }
            mask = size - 1;
            return this;
        }
    }

    /** The smallest vertex table. */
    private static final int MIN_TABLE = 16;

    /** Each thread's room for packing clusters, which are packed one at a time. */
    private static final ThreadLocal<PackScratch> PACK_SCRATCH =
            ThreadLocal.withInitial(PackScratch::new);

    /**
     * A vertex's hash, mixed so nearby positions spread over the table.
     *
     * @param x The position's x bits.
     * @param y Its y bits.
     * @param z Its z bits.
     * @param normal Its first attribute.
     * @param tangent Its second.
     * @param uv Its third.
     * @return The hash.
     */
    @SuppressWarnings("java:S107") // Six ints, so no key object is made per corner
    private static int vertexHash(int x, int y, int z, int normal, int tangent, int uv) {
        long h = x;
        h = h * HASH_PRIME + y;
        h = h * HASH_PRIME + z;
        h = h * HASH_PRIME + normal;
        h = h * HASH_PRIME + tangent;
        h = h * HASH_PRIME + uv;
        h ^= h >>> HASH_SHIFT;
        h *= HASH_MIX;
        h ^= h >>> HASH_SHIFT;
        return (int) h;
    }

    /** The multiplier that folds a vertex's ints together. */
    private static final long HASH_PRIME = 0x100000001b3L;

    /** The MurmurHash3 finalizer's shift. */
    private static final int HASH_SHIFT = 33;

    /** The MurmurHash3 finalizer's multiplier. */
    private static final long HASH_MIX = 0xff51afd7ed558ccdL;

    /**
     * Find a cluster's distinct vertices.
     *
     * @param cluster The cluster.
     * @return Its table and indices.
     */
    private static Packed pack(LodDag.@NonNull Cluster cluster) {
        final float[] corners = cluster.corners();
        final int[] attributes = cluster.attributes();
        final boolean any = attributes.length > 0;
        final int cornerCount = corners.length / AXES;
        final PackScratch scratch = PACK_SCRATCH.get().reserve(cornerCount);
        final float[] positions = scratch.positions;
        final int[] kept = scratch.kept;
        final int[] table = scratch.table;
        final int mask = scratch.mask;
        final short[] indices = new short[cornerCount];
        int count = 0;
        for (int c = 0; c < cornerCount; ++c) {
            final int a = c * Attributes.VALUES;
            // A vertex is its position's bits and its first three attributes, as found first
            final int x = Float.floatToRawIntBits(corners[c * AXES]);
            final int y = Float.floatToRawIntBits(corners[c * AXES + 1]);
            final int z = Float.floatToRawIntBits(corners[c * AXES + 2]);
            final int normal = any ? attributes[a] : 0;
            final int tangent = any ? attributes[a + 1] : 0;
            final int uv = any ? attributes[a + 2] : 0;
            int slot = vertexHash(x, y, z, normal, tangent, uv) & mask;
            int index;
            while (true) {
                final int held = table[slot];
                if (held == 0) {
                    index = count++;
                    table[slot] = index + 1;
                    System.arraycopy(corners, c * AXES, positions, index * AXES, AXES);
                    if (any) {
                        System.arraycopy(
                                attributes, a, kept, index * Attributes.VALUES, Attributes.VALUES);
                    }
                    break;
                }
                index = held - 1;
                if (Float.floatToRawIntBits(positions[index * AXES]) == x
                        && Float.floatToRawIntBits(positions[index * AXES + 1]) == y
                        && Float.floatToRawIntBits(positions[index * AXES + 2]) == z
                        && (!any
                                || kept[index * Attributes.VALUES] == normal
                                        && kept[index * Attributes.VALUES + 1] == tangent
                                        && kept[index * Attributes.VALUES + 2] == uv)) {
                    break;
                }
                slot = (slot + 1) & mask;
            }
            indices[c] = (short) index;
        }
        if (count > MAX_VERTICES) {
            throw new IllegalArgumentException("A cluster has too many vertices: " + count);
        }
        return new Packed(
                count,
                Arrays.copyOf(positions, count * AXES),
                any ? Arrays.copyOf(kept, count * Attributes.VALUES) : null,
                indices);
    }

    /**
     * The size of a cluster's record.
     *
     * @param cluster The cluster.
     * @param packed Its vertex table.
     * @return The bytes.
     */
    private static int clusterSize(LodDag.@NonNull Cluster cluster, @NonNull Packed packed) {
        return CLUSTER_HEADER_BYTES
                + packed.vertexCount() * AXES * Float.BYTES
                + (packed.attributes() == null ? 0 : packed.attributes().length * Integer.BYTES)
                + cluster.triangleCount() * TRIANGLE_BYTES;
    }

    /**
     * Decode one cluster.
     *
     * @param in The data, at the record.
     * @return The cluster.
     */
    static LodDag.Cluster decodeCluster(@NonNull ByteBuffer in) {
        final int start = in.position();
        final int size = in.getInt();
        final int id = in.getInt();
        final int level = in.getInt();
        if (level < 0 || level >= MAX_LEVELS) {
            throw new IllegalArgumentException(CLUSTER_PROBLEM + id + " is at level " + level);
        }
        final int triangles = in.getInt();
        final int producer = in.getInt();
        final int section = in.getInt();
        final double error = in.getDouble();
        final double[] bound = getSphere(in);
        final double[] tight = getSphere(in);
        final int vertexCount = in.getInt();
        final boolean any = in.getInt() != 0;
        // The vertex table and the triangles follow, so the data left must hold both
        count(triangles, 0, in, MAX_CLUSTER_TRIANGLES, "triangles");
        count(vertexCount, 0, in, MAX_VERTICES, "vertices");
        final int vertexBytes = AXES * Float.BYTES + (any ? Attributes.VALUES * Integer.BYTES : 0);
        fits(
                Math.addExact(
                        Math.multiplyExact((long) vertexCount, vertexBytes),
                        Math.multiplyExact((long) triangles, TRIANGLE_BYTES)),
                in,
                CLUSTER_PROBLEM + id + "'s vertices and triangles");
        final float[] positions = new float[vertexCount * AXES];
        for (int i = 0; i < positions.length; ++i) {
            positions[i] = in.getFloat();
        }
        final int[] table = any ? new int[vertexCount * Attributes.VALUES] : null;
        if (table != null) {
            for (int i = 0; i < table.length; ++i) {
                table[i] = in.getInt();
            }
        }
        final float[] corners = new float[triangles * TRIANGLE_VALUES];
        final int[] attributes =
                any ? new int[triangles * Attributes.PER_TRIANGLE] : Attributes.NONE;
        for (int c = 0; c < triangles * LodMesh.CORNERS; ++c) {
            final int index = Short.toUnsignedInt(in.getShort());
            if (index >= vertexCount) {
                throw new IllegalArgumentException(
                        CLUSTER_PROBLEM
                                + id
                                + " has a corner past its "
                                + vertexCount
                                + " vertices");
            }
            System.arraycopy(positions, index * AXES, corners, c * AXES, AXES);
            if (table != null) {
                System.arraycopy(
                        table,
                        index * Attributes.VALUES,
                        attributes,
                        c * Attributes.VALUES,
                        Attributes.VALUES);
            }
        }
        final int[] materials = new int[triangles];
        for (int i = 0; i < triangles; ++i) {
            materials[i] = in.getInt();
        }
        final float[] visibility = new float[triangles];
        for (int i = 0; i < triangles; ++i) {
            visibility[i] = in.getFloat();
        }
        if (in.position() - start != size) {
            throw new IllegalArgumentException(
                    CLUSTER_PROBLEM + id + "'s record size doesn't match");
        }
        return new LodDag.Cluster(
                id,
                level,
                corners,
                materials,
                visibility,
                attributes,
                error,
                bound,
                tight,
                producer,
                section);
    }

    /**
     * Encode every group.
     *
     * @param dag The DAG.
     * @return The data.
     */
    private static ByteBuffer encodeGroups(@NonNull LodDag dag) {
        int size = Integer.BYTES;
        for (LodDag.Group group : dag.groups()) {
            size += groupSize(group);
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(dag.groups().size());
        for (LodDag.Group g : dag.groups()) {
            final int start = out.position();
            out.putInt(groupSize(g));
            out.putInt(g.id());
            out.putInt(g.level());
            assert out.position() - start == GROUP_CHILDREN_AT : "The group layout changed";
            out.putInt(g.children().length);
            out.putInt(g.outputs().length);
            out.putDouble(g.error());
            putSphere(out, g.bound());
            out.putDouble(g.simplifyError());
            out.putDouble(g.quadricError());
            out.putInt(g.trianglesIn());
            out.putInt(g.trianglesOut());
            out.putInt(g.borderEdges());
            out.putInt(g.edges());
            out.putInt(g.virtualEdges());
            out.putInt(g.rejectedFlips());
            out.putInt(g.rejectedLinks());
            out.putLong(g.buildNanos());
            assert out.position() - start == GROUP_CHILDREN_START : "The group layout changed";
            for (int child : g.children()) {
                out.putInt(child);
            }
            for (int output : g.outputs()) {
                out.putInt(output);
            }
            out.putInt(g.bakeTiles().length);
            for (int tile : g.bakeTiles()) {
                out.putInt(tile);
            }
        }
        return out.flip();
    }

    /**
     * Encode the coverage volumes: how many, then each one's cluster, grid origin, voxel size and
     * voxel count, and its voxels' keys, densities, SGGX matrices, colors, roughness and metalness.
     *
     * @param dag The DAG.
     * @return The data, or null if it has no volumes.
     */
    private static ByteBuffer encodeVolumes(@NonNull LodDag dag) {
        int count = 0;
        int size = Integer.BYTES;
        for (int id = 0; id < dag.clusters().size(); ++id) {
            final CoverageVolume volume = dag.volumeOf(id);
            if (volume != null) {
                ++count;
                size += volumeSize(volume);
            }
        }
        if (count == 0) {
            return null;
        }
        final ByteBuffer out = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(count);
        for (int id = 0; id < dag.clusters().size(); ++id) {
            final CoverageVolume volume = dag.volumeOf(id);
            if (volume == null) {
                continue;
            }
            out.putInt(id);
            for (double value : volume.origin()) {
                out.putDouble(value);
            }
            out.putDouble(volume.voxelSize());
            final int n = volume.size();
            out.putInt(n);
            for (int v = 0; v < n; ++v) {
                out.putLong(volume.keyOf(v));
            }
            for (int v = 0; v < n; ++v) {
                out.putFloat(volume.density(v));
            }
            for (int v = 0; v < n; ++v) {
                for (int k = 0; k < CoverageVolume.SGGX_VALUES; ++k) {
                    out.putFloat(volume.sggx(v, k));
                }
            }
            for (int v = 0; v < n; ++v) {
                for (int c = 0; c < CoverageVolume.COLOR_VALUES; ++c) {
                    out.putFloat(volume.color(v, c));
                }
            }
            for (int v = 0; v < n; ++v) {
                out.putFloat(volume.roughness(v));
            }
            for (int v = 0; v < n; ++v) {
                out.putFloat(volume.metallic(v));
            }
            for (int v = 0; v < n; ++v) {
                out.putInt(volume.material(v));
            }
            for (int v = 0; v < n; ++v) {
                out.putFloat(volume.shade(v));
            }
        }
        return out.flip();
    }

    /**
     * The size of a coverage volume's record.
     *
     * @param volume The volume.
     * @return The bytes.
     */
    private static int volumeSize(@NonNull CoverageVolume volume) {
        return VOLUME_HEADER_BYTES + volume.size() * VOXEL_BYTES;
    }

    /**
     * Decode the coverage volumes into a DAG.
     *
     * @param in The data.
     * @param dag The DAG, its clusters already in.
     * @param clusters How many clusters it has.
     */
    private static void decodeVolumes(@NonNull ByteBuffer in, @NonNull LodDag dag, int clusters) {
        final int count = count(in.getInt(), VOLUME_HEADER_BYTES, in, clusters, "volumes");
        for (int i = 0; i < count; ++i) {
            final int id = clusterId(in.getInt(), clusters);
            final double[] origin = new double[AXES];
            for (int axis = 0; axis < AXES; ++axis) {
                origin[axis] = in.getDouble();
            }
            final double voxelSize = in.getDouble();
            final int n = count(in.getInt(), VOXEL_BYTES, in, Integer.MAX_VALUE, "voxels");
            final long[] keys = new long[n];
            final float[] density = new float[n];
            final float[] sggx = new float[n * CoverageVolume.SGGX_VALUES];
            final float[] color = new float[n * CoverageVolume.COLOR_VALUES];
            final float[] roughness = new float[n];
            final float[] metallic = new float[n];
            for (int v = 0; v < n; ++v) {
                keys[v] = in.getLong();
            }
            for (int v = 0; v < n; ++v) {
                density[v] = in.getFloat();
            }
            for (int k = 0; k < sggx.length; ++k) {
                sggx[k] = in.getFloat();
            }
            for (int k = 0; k < color.length; ++k) {
                color[k] = in.getFloat();
            }
            for (int v = 0; v < n; ++v) {
                roughness[v] = in.getFloat();
            }
            for (int v = 0; v < n; ++v) {
                metallic[v] = in.getFloat();
            }
            final int[] material = new int[n];
            final float[] shade = new float[n];
            for (int v = 0; v < n; ++v) {
                material[v] = in.getInt();
            }
            for (int v = 0; v < n; ++v) {
                shade[v] = in.getFloat();
            }
            dag.setVolume(
                    id,
                    new CoverageVolume(
                            origin, voxelSize, keys, density, sggx, color, roughness, metallic,
                            material, shade));
        }
    }

    /**
     * The size of a group's record.
     *
     * @param group The group.
     * @return The bytes.
     */
    private static int groupSize(LodDag.@NonNull Group group) {
        return GROUP_HEADER_BYTES
                + (group.children().length + group.outputs().length + group.bakeTiles().length)
                        * Integer.BYTES;
    }

    /**
     * Decode one group.
     *
     * @param in The data, at the record.
     * @param clusters How many clusters the DAG has, which its ids must be under.
     * @return The group.
     */
    private static LodDag.Group decodeGroup(@NonNull ByteBuffer in, int clusters) {
        final int start = in.position();
        final int size = in.getInt();
        final int id = in.getInt();
        final int level = in.getInt();
        // Each names a distinct cluster, so there can't be more than the DAG has
        final int childCount = count(in.getInt(), 0, in, clusters, "children");
        final int outputCount = count(in.getInt(), 0, in, clusters, "outputs");
        fits(
                Math.multiplyExact((long) childCount + outputCount, Integer.BYTES),
                in,
                GROUP_PROBLEM + id + "'s children and outputs");
        final int[] children = new int[childCount];
        final int[] outputs = new int[outputCount];
        final double error = in.getDouble();
        final double[] bound = getSphere(in);
        final double simplifyError = in.getDouble();
        final double quadricError = in.getDouble();
        final int trianglesIn = in.getInt();
        final int trianglesOut = in.getInt();
        final int borderEdges = in.getInt();
        final int edges = in.getInt();
        final int virtualEdges = in.getInt();
        final int rejectedFlips = in.getInt();
        final int rejectedLinks = in.getInt();
        final long buildNanos = in.getLong();
        for (int i = 0; i < children.length; ++i) {
            children[i] = clusterId(in.getInt(), clusters);
        }
        for (int i = 0; i < outputs.length; ++i) {
            outputs[i] = clusterId(in.getInt(), clusters);
        }
        final int tileCount = count(in.getInt(), Integer.BYTES, in, outputs.length, "bake tiles");
        if (tileCount != 0 && tileCount != outputs.length) {
            throw new IllegalArgumentException(
                    GROUP_PROBLEM + id + " has bake tiles for some outputs");
        }
        final int[] bakeTiles = new int[tileCount];
        for (int i = 0; i < bakeTiles.length; ++i) {
            bakeTiles[i] = in.getInt();
        }
        if (in.position() - start != size) {
            throw new IllegalArgumentException(GROUP_PROBLEM + id + "'s record size doesn't match");
        }
        return new LodDag.Group(
                id,
                level,
                children,
                outputs,
                error,
                bound,
                simplifyError,
                quadricError,
                trianglesIn,
                trianglesOut,
                borderEdges,
                edges,
                virtualEdges,
                rejectedFlips,
                rejectedLinks,
                buildNanos,
                bakeTiles);
    }

    /**
     * Check a cluster id read from a file.
     *
     * @param id The id.
     * @param clusters How many clusters there are.
     * @return The id.
     * @throws IllegalArgumentException If there is no such cluster.
     */
    private static int clusterId(int id, int clusters) {
        if (id < 0 || id >= clusters) {
            throw new IllegalArgumentException("No cluster " + id);
        }
        return id;
    }

    /**
     * Write a sphere.
     *
     * @param out Where it goes.
     * @param sphere x, y, z, radius.
     */
    private static void putSphere(@NonNull ByteBuffer out, double @NonNull [] sphere) {
        for (int i = 0; i < SPHERE_VALUES; ++i) {
            out.putDouble(sphere[i]);
        }
    }

    /**
     * Read a sphere.
     *
     * @param in The data.
     * @return x, y, z, radius.
     */
    private static double[] getSphere(@NonNull ByteBuffer in) {
        final double[] sphere = new double[SPHERE_VALUES];
        for (int i = 0; i < SPHERE_VALUES; ++i) {
            sphere[i] = in.getDouble();
        }
        return sphere;
    }

    /** Static helpers only. */
    private LodCellFile() {}
}
