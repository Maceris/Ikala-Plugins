package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.scene.WaterTile;
import com.ikalagaming.util.LongIntMap;

import lombok.NonNull;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Builds the water's surfaces from its tiles, see {@code WaterRender}: two triangles for each cell
 * that holds water, and side faces where the water ends, so a surface raised by waves never shows
 * as a sheet. Each corner of the surface has a calm factor, how much of the waves it takes: less in
 * shallow water, and fading out over the last {@link #EDGE_CELLS} cells before an edge, land or a
 * step to water at another level, where waves would otherwise rise past the bank. Sides go down
 * from the edge of a cell whose neighbor holds no water to the cell's bottom, or to the neighbor's
 * surface where it stands lower, which makes banks, steps between levels and the tops of
 * waterfalls. Neighbors are found across tiles that share a cell size, and by height as well as
 * place, since water can stand on floors one above another: a neighbor is the water beside a cell
 * that reaches its height, or for tiles that {@linkplain WaterTile#spills() spill}, the highest
 * water lower down that it can fall onto.
 *
 * <p>Surface corners are shared by the cells around them, and drawn through indices, so the waves
 * are worked out once a corner. Each vertex is {@link #VERTEX_FLOATS} floats: its place relative to
 * its tile's corner, its tile's index as an int's bits, its calm factor, or on a side how far the
 * water has fallen from the lip, for sides the face's outward normal along x and z, zero on the
 * surface, how fast the water flows there along x and z, and how deep it is, on a side at the lip.
 *
 * <p>A builder is used again for every version of the tiles, so a world streamed around the camera,
 * whose lakes change every few frames, doesn't allocate a new set of large arrays each time: they
 * were most of the garbage collector's humongous allocations while flying. Its scratch is kept, and
 * a build's mesh and cell data come back through {@link #recycle(Mesh)} and {@link
 * #recycle(CellData)} once a newer build replaces them. One thread builds at a time; another may
 * recycle.
 */
public final class WaterMesh {

    /** Floats in a vertex. */
    public static final int VERTEX_FLOATS = 10;

    /** Where in a vertex its tile's index is, as an int's bits. */
    public static final int TILE_FLOAT = 3;

    /** Where in a vertex its calm factor is, or on a side how far the water has fallen. */
    public static final int CALM_FLOAT = 4;

    /** Where in a vertex its side's outward normal is, x then z. */
    public static final int NORMAL_FLOAT = 5;

    /** Where in a vertex how fast the water flows is, x then z, in meters a second. */
    public static final int FLOW_FLOAT = 7;

    /** Where in a vertex how deep the water is, in meters. */
    public static final int DEPTH_FLOAT = 9;

    /** How deep water is taken to be where the tile doesn't give the bottom, in meters. */
    public static final float UNKNOWN_DEPTH = 1000;

    /** How shallow water calms its waves from, in meters: none at the bottom, all this deep. */
    public static final float CALM_DEPTH = 2;

    /** How many cells waves fade out over before an edge. */
    public static final int EDGE_CELLS = 2;

    /** How much higher one cell's surface must stand than its neighbor's to make a step. */
    public static final float LEVEL_STEP = 0.05f;

    /** How deep a side goes where the tile doesn't give the bottom, in meters. */
    public static final float SIDE_DEPTH = 1;

    /** Vertices a quad is drawn with: two triangles. */
    private static final int QUAD_VERTICES = 6;

    /**
     * Values a cell's data has: flow along x and z, depth, its wind climate, how far water falling
     * onto it falls, and its surface's height at rest.
     */
    public static final int CELL_DATA = 6;

    /** Where in a cell's data its wind climate is, -1 for none. */
    public static final int CELL_CLIMATE = 3;

    /** Corners of a cell. */
    private static final int CELL_CORNERS = 4;

    /** Which of a side's corners is the low one under its first, see {@code addSide}. */
    private static final int SIDE_LOW_A = 3;

    /** Where in a cell's data how far water falling onto it falls, in meters; 0 for none. */
    public static final int CELL_PLUNGE = 4;

    /** Where in a cell's data its surface's height at rest is, in the world. */
    public static final int CELL_SURFACE = 5;

    /** A side's four corners in its two triangles. */
    private static final int[] SIDE_TRIANGLES = {0, 1, 2, 0, 2, 3};

    /** A cell's corners in a quad's two triangles, along x and z. */
    private static final int[][] QUAD = {{0, 0}, {1, 0}, {1, 1}, {0, 0}, {1, 1}, {0, 1}};

    /** The four neighbors across a cell's edges, and each edge's two corners. */
    private static final int[][] EDGES = {
        {-1, 0, 0, 0, 0, 1}, {1, 0, 1, 0, 1, 1}, {0, -1, 0, 0, 1, 0}, {0, 1, 0, 1, 1, 1}
    };

    /** Bits of a key for each cell coordinate. */
    private static final int KEY_BITS = 32;

    /** The low bits of a key. */
    private static final long KEY_MASK = 0xFFFFFFFFL;

    /**
     * The built surfaces.
     *
     * @param vertices The vertices, {@link #VERTEX_FLOATS} floats each.
     * @param count How many vertices.
     * @param indices The triangles' corners, three a triangle, indices into the vertices: the
     *     surfaces' first, then the sides', then the open tiles' coarser levels.
     * @param indexCount How many indices.
     * @param surfaceIndexCount How many of them are the surfaces'.
     * @param sideIndexCount How many after those are the sides'.
     * @param levels Each tile's levels of detail, {@link #LEVELS} pairs a tile of its first index
     *     and how many: level 0 every cell, level k a cell every 2^k along each axis, from the same
     *     vertices; a count of 0 where the tile has no such level, see {@link #addLevels}.
     */
    public record Mesh(
            float[] vertices,
            int count,
            int[] indices,
            int indexCount,
            int surfaceIndexCount,
            int sideIndexCount,
            int[] levels) {}

    /**
     * How many levels of detail a tile's surface may have: cells of 1, 2, 4, 8 and 16 times its
     * cell size, far water needing fewer vertices to carry its long waves.
     */
    public static final int LEVELS = 5;

    /**
     * A cell of a tile, found by its place in the world.
     *
     * @param tile The tile's index.
     * @param x The cell along the tile's x.
     * @param z The cell along its z.
     */
    /**
     * Values each cell has in {@link #cellValues}: its tile, x and z, and the next cell in the same
     * column of the world, at another height, or -1.
     */
    private static final int CELL_VALUES = 4;

    /** Where in a cell's values the next cell in its column is. */
    private static final int CELL_NEXT = 3;

    /** The tiles being built. */
    private List<WaterTile> tiles = List.of();

    /**
     * Each cell size's cells that hold water, by world cell, as indices into {@link #cellValues}:
     * the first of the column's cells, which chain on to the others. In primitive maps, since every
     * corner looks around itself, and boxed keys were most of what building water allocated.
     */
    private final Map<Float, LongIntMap> cells = new HashMap<>();

    /** The cells that hold water, {@link #CELL_VALUES} each: tile, x, z, next. */
    private int[] cellValues = new int[CELL_VALUES * EXPECTED_CELLS];

    /** How many cells hold water. */
    private int cellCount;

    /** Spare mesh arrays from a replaced build, taken by the next one, or null. */
    private final AtomicReference<Mesh> spareMesh = new AtomicReference<>();

    /** A replaced build's cell data, reused by the next one, or null. */
    private final AtomicReference<CellData> spareCells = new AtomicReference<>();

    /** The cells of the cell size of the tile being added, which {@link #cellAt} looks in. */
    private LongIntMap sizeCells;

    /** About how many cells a cell size's map starts out holding. */
    private static final int EXPECTED_CELLS = 1024;

    /** The vertices so far. */
    private float[] vertices = new float[QUAD_VERTICES * VERTEX_FLOATS];

    /** How many vertices so far. */
    private int count;

    /** The indices so far. */
    private int[] indices = new int[QUAD_VERTICES];

    /** How many indices so far. */
    private int indexCount;

    /** The sides' indices so far, which go after the surfaces'. */
    private int[] sideIndices = new int[QUAD_VERTICES];

    /** How many side indices so far. */
    private int sideIndexCount;

    /** Each surface corner's vertex in the tile being added, -1 before it is made. */
    private int[] cornerVertices = new int[0];

    /** The coarser levels' indices so far, which go after the sides'. */
    private int[] levelIndices = new int[QUAD_VERTICES];

    /** How many coarser level indices so far. */
    private int levelIndexCount;

    /**
     * Each tile's levels so far, see {@link Mesh#levels}: the coarser ones' first indices count
     * from the start of {@link #levelIndices} until the mesh is put together.
     */
    private int[] levels = new int[0];

    /** Make a builder, to use for every version of some tiles. */
    public WaterMesh() {
        // Its scratch starts small and grows to fit the tiles
    }

    /**
     * Build the surfaces and sides of a list of tiles, once.
     *
     * @param tiles The tiles, by index.
     * @return The vertices.
     */
    public static Mesh build(@NonNull List<WaterTile> tiles) {
        return new WaterMesh().mesh(tiles);
    }

    /**
     * Build the surfaces and sides of a list of tiles, into a replaced build's arrays if one was
     * {@link #recycle(Mesh) recycled}.
     *
     * @param list The tiles, by index.
     * @return The vertices, owned by the caller until recycled.
     */
    public Mesh mesh(@NonNull List<WaterTile> list) {
        tiles = list;
        final Mesh spare = spareMesh.getAndSet(null);
        vertices = spare != null ? spare.vertices() : new float[QUAD_VERTICES * VERTEX_FLOATS];
        indices = spare != null ? spare.indices() : new int[QUAD_VERTICES];
        count = 0;
        indexCount = 0;
        sideIndexCount = 0;
        levelIndexCount = 0;
        levels = new int[list.size() * LEVELS * 2];
        index();
        for (int index = 0; index < list.size(); ++index) {
            final int first = indexCount;
            addTile(index);
            levels[index * LEVELS * 2] = first;
            levels[index * LEVELS * 2 + 1] = indexCount - first;
            addLevels(index);
        }
        final int surfaceIndices = indexCount;
        for (int i = 0; i < sideIndexCount; ++i) {
            addIndex(sideIndices[i]);
        }
        final int levelStart = indexCount;
        for (int i = 0; i < levelIndexCount; ++i) {
            addIndex(levelIndices[i]);
        }
        for (int index = 0; index < list.size(); ++index) {
            for (int level = 1; level < LEVELS; ++level) {
                final int at = (index * LEVELS + level) * 2;
                if (levels[at + 1] > 0) {
                    levels[at] += levelStart;
                }
            }
        }
        final Mesh built =
                new Mesh(
                        vertices,
                        count,
                        indices,
                        indexCount,
                        surfaceIndices,
                        sideIndexCount,
                        levels);
        levels = new int[0];
        // The mesh's arrays are the caller's now
        vertices = null;
        indices = null;
        tiles = List.of();
        sizeCells = null;
        return built;
    }

    /**
     * Give back a mesh no one draws any more, for the next build to fill again. Any thread.
     *
     * @param mesh The mesh.
     */
    public void recycle(@NonNull Mesh mesh) {
        spareMesh.set(mesh);
    }

    /**
     * Give back cell data no one reads any more, for the next build to fill again. Any thread.
     *
     * @param data The cell data.
     */
    public void recycle(@NonNull CellData data) {
        if (data != CellData.EMPTY) {
            spareCells.set(data);
        }
    }

    /** Index every water cell by its place in the world. */
    private void index() {
        for (LongIntMap bySize : cells.values()) {
            bySize.clear();
        }
        cellCount = 0;
        for (int index = 0; index < tiles.size(); ++index) {
            final WaterTile tile = tiles.get(index);
            final LongIntMap bySize =
                    cells.computeIfAbsent(tile.cellSize(), s -> new LongIntMap(EXPECTED_CELLS));
            for (int z = 0; z < tile.cellsZ(); ++z) {
                for (int x = 0; x < tile.cellsX(); ++x) {
                    if (tile.isWater(x, z)) {
                        final long key = key(worldCell(tile, x, true), worldCell(tile, z, false));
                        final int next = bySize.get(key);
                        bySize.put(key, cellCount);
                        if ((cellCount + 1) * CELL_VALUES > cellValues.length) {
                            cellValues = Arrays.copyOf(cellValues, cellValues.length * 2);
                        }
                        cellValues[cellCount * CELL_VALUES] = index;
                        cellValues[cellCount * CELL_VALUES + 1] = x;
                        cellValues[cellCount * CELL_VALUES + 2] = z;
                        cellValues[cellCount * CELL_VALUES + CELL_NEXT] =
                                next == LongIntMap.MISSING ? -1 : next;
                        ++cellCount;
                    }
                }
            }
        }
    }

    /**
     * Add a tile's surface cells and sides.
     *
     * @param index The tile's index.
     */
    private void addTile(int index) {
        final WaterTile tile = tiles.get(index);
        sizeCells = cells.get(tile.cellSize());
        final int stride = tile.cellsX() + 1;
        final int corners = stride * (tile.cellsZ() + 1);
        if (cornerVertices.length < corners) {
            cornerVertices = new int[corners];
        }
        Arrays.fill(cornerVertices, 0, corners, -1);
        for (int z = 0; z < tile.cellsZ(); ++z) {
            for (int x = 0; x < tile.cellsX(); ++x) {
                if (!tile.isWater(x, z)) {
                    continue;
                }
                for (int[] corner : QUAD) {
                    final int cx = x + corner[0];
                    final int cz = z + corner[1];
                    int vertex = cornerVertices[cz * stride + cx];
                    if (vertex < 0) {
                        vertex =
                                add(
                                        index,
                                        cx * tile.cellSize(),
                                        tile.heightAt(cx, cz),
                                        cz * tile.cellSize(),
                                        calm(tile, cx, cz),
                                        0,
                                        0);
                        flowAndDepth(vertex, tile, cx, cz);
                        cornerVertices[cz * stride + cx] = vertex;
                    }
                    addIndex(vertex);
                }
                final float top = surfaceOf(tile, x, z);
                final float bottom = bottomOf(tile, x, z);
                for (int[] edge : EDGES) {
                    addSide(index, tile, x, z, edge, top, bottom);
                }
            }
        }
    }

    /**
     * Add the coarser levels of a tile just added, if it is open water: every cell holds water and
     * every corner takes the waves in full, so no bank, step or shallows needs its cells. A level's
     * cells are 2^k of the tile's on a side, made of the corners the tile already has, where its
     * cells divide evenly. Where a coarser tile meets a finer one, the finer one's edge corners are
     * moved onto the coarser one's, see {@code water.vert}, so no crack opens.
     *
     * @param index The tile's index.
     */
    private void addLevels(int index) {
        final WaterTile tile = tiles.get(index);
        final int stride = tile.cellsX() + 1;
        for (int z = 0; z <= tile.cellsZ(); ++z) {
            for (int x = 0; x <= tile.cellsX(); ++x) {
                final int vertex = cornerVertices[z * stride + x];
                if (vertex < 0 || vertices[vertex * VERTEX_FLOATS + CALM_FLOAT] < 1) {
                    return;
                }
            }
        }
        for (int level = 1; level < LEVELS; ++level) {
            final int step = 1 << level;
            if (tile.cellsX() % step != 0 || tile.cellsZ() % step != 0) {
                break;
            }
            final int first = levelIndexCount;
            for (int z = 0; z < tile.cellsZ(); z += step) {
                for (int x = 0; x < tile.cellsX(); x += step) {
                    for (int[] corner : QUAD) {
                        addLevelIndex(
                                cornerVertices[
                                        (z + corner[1] * step) * stride + x + corner[0] * step]);
                    }
                }
            }
            levels[(index * LEVELS + level) * 2] = first;
            levels[(index * LEVELS + level) * 2 + 1] = levelIndexCount - first;
        }
    }

    /**
     * Add a coarser level's index, drawn instead of a tile's cells when it is far.
     *
     * @param vertex The vertex it points to.
     */
    private void addLevelIndex(int vertex) {
        if (levelIndexCount == levelIndices.length) {
            levelIndices = Arrays.copyOf(levelIndices, levelIndices.length * 2);
        }
        levelIndices[levelIndexCount++] = vertex;
    }

    /**
     * Add the side across one edge of a cell, if the water ends or steps down there.
     *
     * @param index The tile's index.
     * @param tile The tile.
     * @param x The cell along x.
     * @param z The cell along z.
     * @param edge The neighbor's offset along x and z, then the edge's two corners' offsets.
     * @param top The cell's surface, in the world.
     * @param bottom Its bottom, in the world, or negative infinity where the tile has none.
     */
    private void addSide(
            int index, WaterTile tile, int x, int z, int[] edge, float top, float bottom) {
        final int ax = x + edge[2];
        final int az = z + edge[3];
        final int bx = x + edge[4];
        final int bz = z + edge[5];
        final float topA = tile.heightAt(ax, az);
        final float topB = tile.heightAt(bx, bz);
        final int neighbor = cellAt(tile, x + edge[0], z + edge[1], top, bottom);
        float lowA;
        float lowB;
        final float ownLowA = tile.hasBottoms() ? tile.bottomAt(ax, az) : topA - SIDE_DEPTH;
        final float ownLowB = tile.hasBottoms() ? tile.bottomAt(bx, bz) : topB - SIDE_DEPTH;
        if (neighbor < 0) {
            lowA = ownLowA;
            lowB = ownLowB;
        } else {
            // The neighbor's surface at the same two corners, from its tile's base
            final WaterTile other = tiles.get(cellValues[neighbor * CELL_VALUES]);
            final float base = (float) (other.origin().y() - tile.origin().y());
            final int dx = cellValues[neighbor * CELL_VALUES + 1] - (x + edge[0]);
            final int dz = cellValues[neighbor * CELL_VALUES + 2] - (z + edge[1]);
            lowA = base + other.heightAt(ax + dx, az + dz);
            lowB = base + other.heightAt(bx + dx, bz + dz);
            if (topA - lowA <= LEVEL_STEP && topB - lowB <= LEVEL_STEP) {
                return;
            }
            if (!tile.spills()) {
                // Water that doesn't spill ends at its own bottom
                lowA = Math.max(lowA, ownLowA);
                lowB = Math.max(lowB, ownLowB);
            }
        }
        if (lowA >= topA && lowB >= topB) {
            return;
        }
        final float size = tile.cellSize();
        final float[][] corners = {{ax, topA, az}, {bx, topB, bz}, {bx, lowB, bz}, {ax, lowA, az}};
        final int first = count;
        for (int c = 0; c < corners.length; ++c) {
            final float[] corner = corners[c];
            // How far the water has fallen from the lip above this corner
            final float fallen = (c == 0 || c == SIDE_LOW_A ? topA : topB) - corner[1];
            final int vertex =
                    add(
                            index,
                            corner[0] * size,
                            corner[1],
                            corner[2] * size,
                            fallen,
                            edge[0],
                            edge[1]);
            flowAndDepth(vertex, tile, (int) corner[0], (int) corner[2]);
        }
        for (int corner : SIDE_TRIANGLES) {
            addSideIndex(first + corner);
        }
    }

    /**
     * How much of the waves a surface corner takes: less in shallow water, and less near an edge,
     * land or a step to another level, none on one.
     *
     * @param tile The tile.
     * @param cx The corner along x.
     * @param cz The corner along z.
     * @return The calm factor, 0 to 1.
     */
    private float calm(WaterTile tile, int cx, int cz) {
        final float height = tile.heightAt(cx, cz);
        float calm = 1;
        if (tile.hasBottoms()) {
            calm = Math.clamp((height - tile.bottomAt(cx, cz)) / CALM_DEPTH, 0, 1);
        }
        for (int ring = 0; ring < EDGE_CELLS; ++ring) {
            if (edgeInRing(tile, cx, cz, ring, height)) {
                return Math.min(calm, ring / (float) EDGE_CELLS);
            }
        }
        return calm;
    }

    /**
     * Whether any cell a ring out from a corner is an edge: holds no water, or stands at another
     * level. Ring 0 is the four cells sharing the corner.
     *
     * @param tile The corner's tile.
     * @param cx The corner along x.
     * @param cz The corner along z.
     * @param ring How far out.
     * @param height The corner's height.
     * @return Whether an edge is there.
     */
    private boolean edgeInRing(WaterTile tile, int cx, int cz, int ring, float height) {
        final float base = (float) tile.origin().y();
        final float low = tile.hasBottoms() ? tile.bottomAt(cx, cz) : Float.NEGATIVE_INFINITY;
        for (int z = cz - 1 - ring; z <= cz + ring; ++z) {
            for (int x = cx - 1 - ring; x <= cx + ring; ++x) {
                final boolean onRing =
                        x == cx - 1 - ring
                                || x == cx + ring
                                || z == cz - 1 - ring
                                || z == cz + ring;
                if (!onRing) {
                    continue;
                }
                final int cell = cellAt(tile, x, z, base + height, base + low);
                if (cell < 0) {
                    return true;
                }
                final WaterTile other = tiles.get(cellValues[cell * CELL_VALUES]);
                final int ox = cellValues[cell * CELL_VALUES + 1];
                final int oz = cellValues[cell * CELL_VALUES + 2];
                final float level =
                        (float) (other.origin().y() - tile.origin().y())
                                + (other.heightAt(ox, oz) + other.heightAt(ox + 1, oz + 1)) / 2;
                if (Math.abs(level - height) > LEVEL_STEP) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The water cell beside water at some height, at a place given in a tile's cells, which may be
     * in another tile of the same cell size. Only for the tile being added, whose cell size's cells
     * it looks in. Of the column's cells, the highest that reaches the height counts; failing that,
     * if the tile spills, the highest standing lower, which its water falls onto.
     *
     * @param tile The tile the place is given in.
     * @param x The cell along its x, perhaps outside it.
     * @param z The cell along its z.
     * @param top The surface of the water looking, in the world.
     * @param bottom Its bottom, in the world, or negative infinity where unknown.
     * @return The cell's index in {@link #cellValues}, or -1 where no water is beside it.
     */
    private int cellAt(WaterTile tile, int x, int z, float top, float bottom) {
        if (sizeCells == null) {
            return -1;
        }
        final int first = sizeCells.get(key(worldCell(tile, x, true), worldCell(tile, z, false)));
        if (first == LongIntMap.MISSING) {
            return -1;
        }
        int meeting = -1;
        float meetingTop = Float.NEGATIVE_INFINITY;
        int lower = -1;
        float lowerTop = Float.NEGATIVE_INFINITY;
        for (int cell = first; cell >= 0; cell = cellValues[cell * CELL_VALUES + CELL_NEXT]) {
            final WaterTile other = tiles.get(cellValues[cell * CELL_VALUES]);
            final int ox = cellValues[cell * CELL_VALUES + 1];
            final int oz = cellValues[cell * CELL_VALUES + 2];
            final float otherTop = surfaceOf(other, ox, oz);
            if (meets(otherTop, bottomOf(other, ox, oz), top, bottom)) {
                if (otherTop > meetingTop) {
                    meeting = cell;
                    meetingTop = otherTop;
                }
            } else if (otherTop < top && otherTop > lowerTop) {
                lower = cell;
                lowerTop = otherTop;
            }
        }
        return meeting >= 0 || !tile.spills() ? meeting : lower;
    }

    /**
     * Whether two columns of water side by side reach the same height, more than a level step's
     * worth, so they are one water rather than water stacked on different floors.
     *
     * @param topA The first's surface.
     * @param bottomA Its bottom, or negative infinity where unknown.
     * @param topB The second's surface.
     * @param bottomB Its bottom.
     * @return Whether they meet.
     */
    static boolean meets(float topA, float bottomA, float topB, float bottomB) {
        return bottomA < topB - LEVEL_STEP && bottomB < topA - LEVEL_STEP;
    }

    /**
     * A cell's surface at rest, in the world: its corners' average.
     *
     * @param tile Its tile.
     * @param x The cell along x.
     * @param z Along z.
     * @return The height.
     */
    private static float surfaceOf(WaterTile tile, int x, int z) {
        return (float) tile.origin().y()
                + (tile.heightAt(x, z)
                                + tile.heightAt(x + 1, z)
                                + tile.heightAt(x, z + 1)
                                + tile.heightAt(x + 1, z + 1))
                        / CELL_CORNERS;
    }

    /**
     * A cell's bottom, in the world: the highest of its corners', since each corner takes the
     * deepest cell around it.
     *
     * @param tile Its tile.
     * @param x The cell along x.
     * @param z Along z.
     * @return The height, or negative infinity where the tile has no bottoms.
     */
    private static float bottomOf(WaterTile tile, int x, int z) {
        if (!tile.hasBottoms()) {
            return Float.NEGATIVE_INFINITY;
        }
        return (float) tile.origin().y()
                + Math.max(
                        Math.max(tile.bottomAt(x, z), tile.bottomAt(x + 1, z)),
                        Math.max(tile.bottomAt(x, z + 1), tile.bottomAt(x + 1, z + 1)));
    }

    /**
     * What each one meter cell water covers holds, see {@link #waterCellData}, looked up without
     * boxing.
     */
    public static final class CellData {
        /** None. */
        public static final CellData EMPTY = new CellData(new LongIntMap(0), new float[0]);

        /** Each cell's row in {@link #rows}, by {@link #worldKey}. */
        private final LongIntMap index;

        /**
         * The rows of values, {@link #CELL_DATA} each, all in one array, since there is one for
         * every water cell; one meter cells of a larger cell share its row.
         */
        private float[] rows;

        /** How many rows there are. */
        private int rowCount;

        /**
         * Hold some cells.
         *
         * @param index Each cell's row, by {@link #worldKey}.
         * @param rows Room for the values.
         */
        private CellData(@NonNull LongIntMap index, float @NonNull [] rows) {
            this.index = index;
            this.rows = rows;
        }

        /**
         * Add a row of zeros.
         *
         * @return Its index.
         */
        private int addRow() {
            if ((rowCount + 1) * CELL_DATA > rows.length) {
                rows = Arrays.copyOf(rows, Math.max(CELL_DATA, rows.length * 2));
            }
            Arrays.fill(rows, rowCount * CELL_DATA, (rowCount + 1) * CELL_DATA, 0);
            return rowCount++;
        }

        /**
         * Which row a cell's values are in.
         *
         * @param x The cell along x.
         * @param z Along z.
         * @return The row, for {@link #value}, or -1 where no water is.
         */
        public int row(long x, long z) {
            final int at = index.get(worldKey(x, z));
            return at == LongIntMap.MISSING ? -1 : at;
        }

        /**
         * One of a row's values.
         *
         * @param row The row, from {@link #row}.
         * @param value Which value, such as {@link #CELL_CLIMATE}.
         * @return The value.
         */
        public float value(int row, int value) {
            return rows[row * CELL_DATA + value];
        }

        /**
         * How many cells hold water.
         *
         * @return The count.
         */
        public int size() {
            return index.size();
        }
    }

    /**
     * A cell's index across the whole world, along one axis.
     *
     * @param tile Its tile.
     * @param cell Its index in the tile.
     * @param alongX Whether along x, rather than z.
     * @return The world cell index.
     */
    private static long worldCell(WaterTile tile, int cell, boolean alongX) {
        final double origin = alongX ? tile.origin().x() : tile.origin().z();
        return Math.round(origin / tile.cellSize()) + cell;
    }

    /**
     * The world's one meter cells that water covers, as {@link #worldKey} has them, for the wave
     * grid's mask.
     *
     * @param tiles The tiles.
     * @return The cells' keys.
     */
    public static Set<Long> waterCells(@NonNull List<WaterTile> tiles) {
        final Set<Long> covered = new HashSet<>();
        for (WaterTile tile : tiles) {
            final double size = tile.cellSize();
            for (int z = 0; z < tile.cellsZ(); ++z) {
                for (int x = 0; x < tile.cellsX(); ++x) {
                    if (!tile.isWater(x, z)) {
                        continue;
                    }
                    final double minX = tile.origin().x() + x * size;
                    final double minZ = tile.origin().z() + z * size;
                    for (long cz = (long) Math.floor(minZ); cz < Math.ceil(minZ + size); ++cz) {
                        for (long cx = (long) Math.floor(minX); cx < Math.ceil(minX + size); ++cx) {
                            covered.add(worldKey(cx, cz));
                        }
                    }
                }
            }
        }
        return covered;
    }

    /**
     * The key of a world cell.
     *
     * @param x The cell along x.
     * @param z Along z.
     * @return Its key.
     */
    public static long worldKey(long x, long z) {
        return key(x, z);
    }

    /**
     * Pack two world cell indices into a key, its bits mixed: a packed pair's own hash, the two
     * halves XORed, is the same along every diagonal, which turned the maps' buckets into trees and
     * a streamed world's rebuilds into hundreds of milliseconds. The mix is the MurmurHash3
     * finalizer, which never maps two values to one, so keys stay unique.
     *
     * @param x The index along x.
     * @param z The index along z.
     * @return The key.
     */
    private static long key(long x, long z) {
        long h = (x << KEY_BITS) | (z & KEY_MASK);
        h ^= h >>> MIX_SHIFT;
        h *= MIX_A;
        h ^= h >>> MIX_SHIFT;
        h *= MIX_B;
        h ^= h >>> MIX_SHIFT;
        return h;
    }

    /** The first constant of the MurmurHash3 finalizer. */
    private static final long MIX_A = 0xff51afd7ed558ccdL;

    /** The second constant of the MurmurHash3 finalizer. */
    private static final long MIX_B = 0xc4ceb9fe1a85ec53L;

    /** The shift of the MurmurHash3 finalizer. */
    private static final int MIX_SHIFT = 33;

    /**
     * Add a vertex.
     *
     * @param index Its tile's index.
     * @param x Its x relative to the tile's corner.
     * @param y Its height above the tile's corner.
     * @param z Its z.
     * @param calm Its calm factor.
     * @param normalX Its side's outward normal along x.
     * @param normalZ Along z.
     * @return Its index.
     */
    private int add(
            int index, float x, float y, float z, float calm, float normalX, float normalZ) {
        if ((count + 1) * VERTEX_FLOATS > vertices.length) {
            vertices = Arrays.copyOf(vertices, vertices.length * 2);
        }
        final int at = count * VERTEX_FLOATS;
        vertices[at] = x;
        vertices[at + 1] = y;
        vertices[at + 2] = z;
        vertices[at + TILE_FLOAT] = Float.intBitsToFloat(index);
        vertices[at + CALM_FLOAT] = calm;
        vertices[at + NORMAL_FLOAT] = normalX;
        vertices[at + NORMAL_FLOAT + 1] = normalZ;
        return count++;
    }

    /**
     * Set a vertex's flow and depth from its tile's corner.
     *
     * @param vertex The vertex.
     * @param tile Its tile.
     * @param cx The corner along x.
     * @param cz Along z.
     */
    private void flowAndDepth(int vertex, WaterTile tile, int cx, int cz) {
        final int at = vertex * VERTEX_FLOATS;
        vertices[at + FLOW_FLOAT] = tile.flowAt(cx, cz, false);
        vertices[at + FLOW_FLOAT + 1] = tile.flowAt(cx, cz, true);
        vertices[at + DEPTH_FLOAT] =
                tile.hasBottoms()
                        ? Math.max(0, tile.heightAt(cx, cz) - tile.bottomAt(cx, cz))
                        : UNKNOWN_DEPTH;
    }

    /**
     * What each one meter cell water covers holds, for the wave grid: how fast the water flows
     * there, along x and z, and how deep it is, from the cell's corners, its tile's wind climate,
     * and how far water falls onto it from a higher neighbor, the most of any, by {@link
     * #worldKey}.
     *
     * @param tiles The tiles.
     * @param climates Each tile's wind climate, -1 for none.
     * @return The cells' flows, depths and climates.
     */
    public static CellData waterCellData(
            @NonNull List<WaterTile> tiles, @NonNull List<Integer> climates) {
        return new WaterMesh().cellData(tiles, climates);
    }

    /**
     * What each one meter cell water covers holds, see {@link #waterCellData}, into a replaced
     * build's data if one was {@link #recycle(CellData) recycled}.
     *
     * @param tiles The tiles.
     * @param climates Each tile's wind climate, -1 for none.
     * @return The cells' flows, depths and climates, owned by the caller until recycled.
     */
    public CellData cellData(@NonNull List<WaterTile> tiles, @NonNull List<Integer> climates) {
        CellData result = spareCells.getAndSet(null);
        if (result == null) {
            result = new CellData(new LongIntMap(EXPECTED_CELLS), new float[0]);
        } else {
            result.index.clear();
            result.rowCount = 0;
        }
        final LongIntMap covered = result.index;
        this.tiles = tiles;
        index();
        for (int t = 0; t < tiles.size(); ++t) {
            final WaterTile tile = tiles.get(t);
            final int climate = t < climates.size() ? climates.get(t) : -1;
            final double size = tile.cellSize();
            for (int z = 0; z < tile.cellsZ(); ++z) {
                for (int x = 0; x < tile.cellsX(); ++x) {
                    if (!tile.isWater(x, z)) {
                        continue;
                    }
                    final int row = result.addRow();
                    final float[] data = result.rows;
                    final int at = row * CELL_DATA;
                    data[at + CELL_CLIMATE] = climate;
                    data[at + CELL_PLUNGE] = plunge(tile, x, z);
                    data[at + CELL_SURFACE] = (float) tile.origin().y();
                    for (int c = 0; c < CELL_CORNERS; ++c) {
                        final int cx = x + (c & 1);
                        final int cz = z + (c >> 1);
                        data[at + CELL_SURFACE] += tile.heightAt(cx, cz) / CELL_CORNERS;
                        data[at] += tile.flowAt(cx, cz, false) / CELL_CORNERS;
                        data[at + 1] += tile.flowAt(cx, cz, true) / CELL_CORNERS;
                        data[at + 2] +=
                                (tile.hasBottoms()
                                                ? tile.heightAt(cx, cz) - tile.bottomAt(cx, cz)
                                                : UNKNOWN_DEPTH)
                                        / CELL_CORNERS;
                    }
                    final double minX = tile.origin().x() + x * size;
                    final double minZ = tile.origin().z() + z * size;
                    for (long wz = (long) Math.floor(minZ); wz < Math.ceil(minZ + size); ++wz) {
                        for (long wx = (long) Math.floor(minX); wx < Math.ceil(minX + size); ++wx) {
                            covered.put(worldKey(wx, wz), row);
                        }
                    }
                }
            }
        }
        this.tiles = List.of();
        sizeCells = null;
        return result;
    }

    /** The four neighbors a cell's water can fall from. */
    private static final int[][] PLUNGE_NEIGHBORS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * How far water falls onto a cell from a higher neighbor, the most of any: one whose water
     * reaches down past the cell's surface, or that spills. Only after {@link #index()}.
     *
     * @param tile The cell's tile.
     * @param x The cell along x.
     * @param z Along z.
     * @return The drop, in meters, 0 for none.
     */
    private float plunge(WaterTile tile, int x, int z) {
        final LongIntMap bySize = cells.get(tile.cellSize());
        if (bySize == null) {
            return 0;
        }
        final float top = surfaceOf(tile, x, z);
        float drop = 0;
        for (int[] step : PLUNGE_NEIGHBORS) {
            final long key =
                    key(worldCell(tile, x + step[0], true), worldCell(tile, z + step[1], false));
            final int first = bySize.get(key);
            if (first == LongIntMap.MISSING) {
                continue;
            }
            for (int cell = first; cell >= 0; cell = cellValues[cell * CELL_VALUES + CELL_NEXT]) {
                final WaterTile other = tiles.get(cellValues[cell * CELL_VALUES]);
                final int ox = cellValues[cell * CELL_VALUES + 1];
                final int oz = cellValues[cell * CELL_VALUES + 2];
                final float above = surfaceOf(other, ox, oz) - top;
                if (above > LEVEL_STEP
                        && (other.spills() || bottomOf(other, ox, oz) < top - LEVEL_STEP)) {
                    drop = Math.max(drop, above);
                }
            }
        }
        return drop;
    }

    /**
     * Add an index.
     *
     * @param vertex The vertex it points to.
     */
    private void addIndex(int vertex) {
        if (indexCount == indices.length) {
            indices = Arrays.copyOf(indices, indices.length * 2);
        }
        indices[indexCount++] = vertex;
    }

    /**
     * Add a side's index, drawn after every surface.
     *
     * @param vertex The vertex it points to.
     */
    private void addSideIndex(int vertex) {
        if (sideIndexCount == sideIndices.length) {
            sideIndices = Arrays.copyOf(sideIndices, sideIndices.length * 2);
        }
        sideIndices[sideIndexCount++] = vertex;
    }
}
