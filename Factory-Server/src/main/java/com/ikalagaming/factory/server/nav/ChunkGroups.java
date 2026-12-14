package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One chunk's groups for one size class, the first two levels of the hierarchy. See the Navigation
 * design doc, "Hierarchy".
 *
 * <ul>
 *   <li><b>Level 1</b> groups the chunk's places inside each 4 x 4 x 4 box: places joined by moves
 *       within the common reach both ways, so each group is strongly connected inside its box.
 *   <li><b>Level 2</b> groups the level 1 groups of the chunk the same way.
 *   <li><b>Links</b> are the moves that leave a group, each with the reach it needs. Links that
 *       leave the chunk end at places in a neighbor, found through that chunk's groups.
 * </ul>
 *
 * <p>Built from the chunk's nav chunk and its neighbors', with the moves of a reach covering every
 * profile of the class, and never changed after. Clinging places are places too when some profile
 * of the class climbs; they join the groups around them only when every one does, else climbing
 * moves are links.
 */
public final class ChunkGroups {

    /** Cells along a box's side at level 1. */
    public static final int BOX = 4;

    /** Shifts a cell coordinate to its box's. */
    private static final int BOX_SHIFT = 2;

    /** Boxes along a chunk's side. */
    private static final int BOXES = World.CHUNK_SIZE / BOX;

    /** Cells in a chunk. */
    private static final int CELLS = World.CHUNK_SIZE * World.CHUNK_SIZE * World.CHUNK_SIZE;

    /** How many chunks groups are built from: the chunk and its 26 neighbors. */
    public static final int NEIGHBORS = 27;

    /** Not in any group: the cell isn't a place for the class. */
    public static final int NONE = -1;

    /** Every level 1 box of a chunk, as a mask for {@link #rebuild}: 64 boxes, a bit each. */
    public static final long ALL_BOXES = -1L;

    /** The chunk. */
    private final ChunkPos pos;

    /** Each cell's level 1 group, or {@link #NONE}. */
    private final short[] level1;

    /** Each level 1 group's level 2 group. */
    private final int[] parent;

    /** Each level 1 group's representative place, as a cell index. */
    private final int[] representative1;

    /** Each level 2 group's representative place, as a cell index. */
    private final int[] representative2;

    /** The links leaving each level 1 group. */
    private final List<List<Link>> links1;

    /** The links leaving each level 2 group. */
    private final List<List<Link>> links2;

    /** How many places each level 1 group has. */
    private final int[] places1;

    /**
     * Groups.
     *
     * @param pos The chunk.
     * @param level1 Each cell's level 1 group.
     * @param parent Each level 1 group's level 2 group.
     * @param representative1 Each level 1 group's representative.
     * @param representative2 Each level 2 group's representative.
     * @param links1 Each level 1 group's links.
     * @param links2 Each level 2 group's links.
     * @param places1 Each level 1 group's place count.
     */
    private ChunkGroups(
            ChunkPos pos,
            short[] level1,
            int[] parent,
            int[] representative1,
            int[] representative2,
            List<List<Link>> links1,
            List<List<Link>> links2,
            int[] places1) {
        this.pos = pos;
        this.level1 = level1;
        this.parent = parent;
        this.representative1 = representative1;
        this.representative2 = representative2;
        this.links1 = links1;
        this.links2 = links2;
        this.places1 = places1;
    }

    /**
     * A cell's index in its chunk.
     *
     * @param x The cell's x, in the chunk or the world.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The index.
     */
    public static int index(int x, int y, int z) {
        final int mask = World.CHUNK_SIZE - 1;
        return (x & mask) | (z & mask) << World.CHUNK_SHIFT | (y & mask) << (2 * World.CHUNK_SHIFT);
    }

    /**
     * The x in its chunk of a cell index.
     *
     * @param index The index.
     * @return The x.
     */
    public static int indexX(int index) {
        return index & (World.CHUNK_SIZE - 1);
    }

    /**
     * The y in its chunk of a cell index.
     *
     * @param index The index.
     * @return The y.
     */
    public static int indexY(int index) {
        return index >> (2 * World.CHUNK_SHIFT);
    }

    /**
     * The z in its chunk of a cell index.
     *
     * @param index The index.
     * @return The z.
     */
    public static int indexZ(int index) {
        return index >> World.CHUNK_SHIFT & (World.CHUNK_SIZE - 1);
    }

    /**
     * Which of a chunk's 27 neighbors, itself in the middle, a chunk is.
     *
     * @param dx How far along x, -1 to 1.
     * @param dy How far along y.
     * @param dz How far along z.
     * @return The slot, 0 to 26.
     */
    static int neighbor(int dx, int dy, int dz) {
        return dx + 1 + 3 * (dz + 1 + 3 * (dy + 1));
    }

    /**
     * The box a cell is in.
     *
     * @param index The cell index.
     * @return The box's index in the chunk.
     */
    private static int box(int index) {
        return (indexX(index) >> BOX_SHIFT)
                + BOXES * ((indexZ(index) >> BOX_SHIFT) + BOXES * (indexY(index) >> BOX_SHIFT));
    }

    /**
     * Build a chunk's groups.
     *
     * @param pos The chunk.
     * @param view The chunk and its neighbors.
     * @param size The size class.
     * @param reach The reach links are made with: every profile of the class within it.
     * @param common The reach places are joined with: every profile of the class covers it.
     * @return The groups.
     */
    public static ChunkGroups build(
            @NonNull ChunkPos pos,
            @NonNull NavView view,
            @NonNull SizeClass size,
            @NonNull Reach reach,
            @NonNull Reach common) {
        return build(pos, view, size, reach, common, null, ALL_BOXES);
    }

    /**
     * Build a chunk's groups again after an edit, making moves only in the level 1 boxes it could
     * have changed: the rest keep the old build's groups and links. The result equals a fresh
     * build, as long as every place whose moves changed is in a box marked.
     *
     * @param old The build before the edit, of the same chunk, class and reaches.
     * @param dirty The boxes to build again, a bit per box ({@link #boxBit}).
     * @param view The chunk and its neighbors, as they are now.
     * @param size The size class.
     * @param reach The reach links are made with.
     * @param common The reach places are joined with.
     * @return The groups.
     */
    public static ChunkGroups rebuild(
            @NonNull ChunkGroups old,
            long dirty,
            @NonNull NavView view,
            @NonNull SizeClass size,
            @NonNull Reach reach,
            @NonNull Reach common) {
        return build(old.pos, view, size, reach, common, old, dirty);
    }

    /**
     * The bit of a level 1 box in a mask of boxes, for {@link #rebuild}.
     *
     * @param x The x of a cell in the box, in the chunk or the world.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The bit.
     */
    public static long boxBit(int x, int y, int z) {
        return 1L << box(index(x, y, z));
    }

    /**
     * Build a chunk's groups, making moves in some boxes and keeping the rest from an old build.
     *
     * @param pos The chunk.
     * @param view The chunk and its neighbors.
     * @param size The size class.
     * @param reach The reach links are made with.
     * @param common The reach places are joined with.
     * @param old The build to keep boxes from, or null to build every box.
     * @param dirty The boxes to build, a bit per box.
     * @return The groups.
     */
    private static ChunkGroups build(
            ChunkPos pos,
            NavView view,
            SizeClass size,
            Reach reach,
            Reach common,
            ChunkGroups old,
            long dirty) {
        final Reach joined = common.joining();
        final MovementProfile profile = reach.profile(size);
        final MoveGenerator generator = new MoveGenerator(view, profile);
        final int baseX = (int) pos.blockX();
        final int baseY = (int) pos.blockY();
        final int baseZ = (int) pos.blockZ();

        // Every new place's moves, and the moves every profile makes that stay in the chunk
        final List<List<Move>> moves = new ArrayList<>(CELLS);
        final int[] feet = new int[CELLS];
        final Pairs walks = new Pairs();
        final UnionFind cells = new UnionFind(CELLS);
        final boolean[] isPlace = new boolean[CELLS];
        final boolean[] fresh = new boolean[CELLS];
        // A cell of each old group kept, to join the rest of the group to
        final int[] oldFirst = old == null ? null : new int[old.count1()];
        if (oldFirst != null) {
            Arrays.fill(oldFirst, NONE);
        }
        for (int i = 0; i < CELLS; ++i) {
            if (old != null && (dirty & 1L << box(i)) == 0) {
                moves.add(List.of());
                final int group = old.level1[i];
                if (group == NONE) {
                    continue;
                }
                isPlace[i] = true;
                if (oldFirst[group] == NONE) {
                    oldFirst[group] = i;
                } else {
                    cells.union(oldFirst[group], i);
                }
                continue;
            }
            fresh[i] = true;
            final int x = baseX + indexX(i);
            final int y = baseY + indexY(i);
            final int z = baseZ + indexZ(i);
            if (!view.holds(size, reach.climbs(), reach.leaves(), x, y, z)) {
                moves.add(List.of());
                continue;
            }
            isPlace[i] = true;
            feet[i] = view.heldFeet(x, y, z);
            final List<Move> out = new ArrayList<>();
            generator.moves(x, y, z, out::add);
            moves.add(out);
            for (Move move : out) {
                final int to = inChunk(pos, move);
                if (to != NONE && joins(joined, move, x, z, feet[i])) {
                    walks.add(pair(i, to));
                }
            }
        }
        // Level 1: moves both ways inside a box, which only boxes built again need
        walks.seal();
        final int[] marks = new int[CELLS];
        for (int i = 0; i < CELLS; ++i) {
            if (isPlace[i]) {
                marks[i] =
                        view.marks(size, baseX + indexX(i), baseY + indexY(i), baseZ + indexZ(i));
            }
        }
        for (int w = 0; w < walks.size(); ++w) {
            final long walk = walks.get(w);
            final int from = (int) (walk >> Integer.SIZE);
            final int to = (int) walk;
            if (box(from) == box(to)
                    && entered(marks[from], marks[to]) == 0
                    && entered(marks[to], marks[from]) == 0
                    && walks.contains(pair(to, from))) {
                cells.union(from, to);
            }
        }
        final short[] level1 = new short[CELLS];
        Arrays.fill(level1, (short) NONE);
        final int[] rootGroup = new int[CELLS];
        Arrays.fill(rootGroup, NONE);
        int count1 = 0;
        for (int i = 0; i < CELLS; ++i) {
            if (!isPlace[i]) {
                continue;
            }
            final int root = cells.find(i);
            if (rootGroup[root] == NONE) {
                rootGroup[root] = count1++;
            }
            level1[i] = (short) rootGroup[root];
        }

        // Level 1 links, and level 1 groups joined by moves both ways
        final List<List<Link>> links1 = new ArrayList<>();
        for (int g = 0; g < count1; ++g) {
            links1.add(new ArrayList<>());
        }
        // A group kept whole takes its old links: every cell of it is in a box not built again
        final boolean[] kept = new boolean[count1];
        for (int i = 0; i < CELLS; ++i) {
            if (old != null && isPlace[i] && !fresh[i] && !kept[level1[i]]) {
                kept[level1[i]] = true;
                // What a link needs depends on where it lands, which may have changed
                for (Link link : old.links1(old.level1[i])) {
                    final int fx = NavView.unpackX(link.from());
                    final int fz = NavView.unpackZ(link.from());
                    final int from =
                            index(fx - baseX, NavView.unpackY(link.from()) - baseY, fz - baseZ);
                    final Move move = link.move();
                    final int to = inChunk(pos, move);
                    final int into =
                            to != NONE ? marks[to] : view.marks(size, move.x(), move.y(), move.z());
                    links1.get(level1[i])
                            .add(
                                    new Link(
                                            link.from(),
                                            move,
                                            Reach.of(
                                                            move,
                                                            fx,
                                                            fz,
                                                            view.heldFeet(
                                                                    fx,
                                                                    NavView.unpackY(link.from()),
                                                                    fz))
                                                    .entering(entered(marks[from], into))));
                }
            }
        }
        for (int i = 0; i < CELLS; ++i) {
            if (!isPlace[i] || !fresh[i]) {
                continue;
            }
            for (Move move : moves.get(i)) {
                final int to = inChunk(pos, move);
                if (to != NONE && level1[to] == level1[i]) {
                    continue;
                }
                final int into =
                        to != NONE ? marks[to] : view.marks(size, move.x(), move.y(), move.z());
                final Link link =
                        new Link(
                                NavView.pack(
                                        baseX + indexX(i), baseY + indexY(i), baseZ + indexZ(i)),
                                move,
                                Reach.of(move, baseX + indexX(i), baseZ + indexZ(i), feet[i])
                                        .entering(entered(marks[i], into)));
                links1.get(level1[i]).add(link);
            }
        }
        final Pairs groupWalks = new Pairs();
        for (int g = 0; g < count1; ++g) {
            for (Link link : links1.get(g)) {
                final int to = inChunk(pos, link.move());
                if (to != NONE
                        && level1[to] != NONE
                        && (joined.covers(link.need()) || link.move().kind().leafToLeaf())) {
                    groupWalks.add(pair(g, level1[to]));
                }
            }
        }
        final UnionFind groups = new UnionFind(count1);
        groupWalks.seal();
        for (int w = 0; w < groupWalks.size(); ++w) {
            final long walk = groupWalks.get(w);
            final int from = (int) (walk >> Integer.SIZE);
            final int to = (int) walk;
            if (groupWalks.contains(pair(to, from))) {
                groups.union(from, to);
            }
        }
        final int[] parent = new int[count1];
        final int[] rootParent = new int[count1];
        Arrays.fill(rootParent, NONE);
        int count2 = 0;
        for (int g = 0; g < count1; ++g) {
            final int root = groups.find(g);
            if (rootParent[root] == NONE) {
                rootParent[root] = count2++;
            }
            parent[g] = rootParent[root];
        }

        // Level 2 links: level 1 links that leave the level 2 group
        final List<List<Link>> links2 = new ArrayList<>();
        for (int g = 0; g < count2; ++g) {
            links2.add(new ArrayList<>());
        }
        for (int g = 0; g < count1; ++g) {
            for (Link link : links1.get(g)) {
                final int to = inChunk(pos, link.move());
                if (to != NONE && level1[to] != NONE && parent[level1[to]] == parent[g]) {
                    continue;
                }
                links2.get(parent[g]).add(link);
            }
        }

        // Representatives: the place nearest the middle of each group
        final int[] places1 = new int[count1];
        final int[] places2 = new int[count2];
        final long[][] sum1 = new long[count1][3];
        final long[][] sum2 = new long[count2][3];
        for (int i = 0; i < CELLS; ++i) {
            if (!isPlace[i]) {
                continue;
            }
            final int g = level1[i];
            ++places1[g];
            ++places2[parent[g]];
            add(sum1[g], i);
            add(sum2[parent[g]], i);
        }
        final int[] representative1 = nearest(level1, null, sum1, places1, isPlace);
        final int[] representative2 = nearest(level1, parent, sum2, places2, isPlace);
        return new ChunkGroups(
                pos,
                level1,
                parent,
                representative1,
                representative2,
                freeze(links1),
                freeze(links2),
                places1);
    }

    /**
     * Whether a move joins its ends into one group, when it goes both ways: every profile of the
     * class makes it, or it flies from one air leaf to another, where only fliers ever are.
     *
     * @param joined The reach every profile of the class covers.
     * @param move The move.
     * @param x The x of the place it starts at.
     * @param z The z of the place it starts at.
     * @param feet The feet where it starts.
     * @return True if it does.
     */
    private static boolean joins(Reach joined, Move move, int x, int z, int feet) {
        return move.kind().leafToLeaf() || joined.covers(Reach.of(move, x, z, feet));
    }

    /**
     * The kinds of place a move goes into that it wasn't in: a door or harmful place entered from
     * outside one. Only entering needs anything, so a body can always leave, and a stretch of
     * harmful ground or a double door is one group.
     *
     * @param from The {@link NavView#marks} of the place it starts at.
     * @param to The marks of the place it ends at.
     * @return The {@link NavView#KIND} bits entered.
     */
    static int entered(int from, int to) {
        return to & ~from & NavView.KIND;
    }

    /**
     * Add a cell's coordinates to a sum.
     *
     * @param sum The sum of x, y and z.
     * @param index The cell index.
     */
    private static void add(long[] sum, int index) {
        sum[0] += indexX(index);
        sum[1] += indexY(index);
        sum[2] += indexZ(index);
    }

    /**
     * The place in each group nearest the group's middle, the first in index order on ties.
     *
     * @param level1 Each cell's level 1 group.
     * @param parent Each level 1 group's level 2 group, or null for level 1.
     * @param sums Each group's sum of coordinates.
     * @param counts Each group's place count.
     * @param isPlace Whether each cell is a place.
     * @return Each group's representative, as a cell index.
     */
    private static int[] nearest(
            short[] level1, int[] parent, long[][] sums, int[] counts, boolean[] isPlace) {
        final int[] best = new int[counts.length];
        final double[] bestDistance = new double[counts.length];
        Arrays.fill(best, NONE);
        for (int i = 0; i < CELLS; ++i) {
            if (!isPlace[i]) {
                continue;
            }
            final int g = parent == null ? level1[i] : parent[level1[i]];
            final double dx = indexX(i) - (double) sums[g][0] / counts[g];
            final double dy = indexY(i) - (double) sums[g][1] / counts[g];
            final double dz = indexZ(i) - (double) sums[g][2] / counts[g];
            final double distance = dx * dx + dy * dy + dz * dz;
            if (best[g] == NONE || distance < bestDistance[g]) {
                best[g] = i;
                bestDistance[g] = distance;
            }
        }
        return best;
    }

    /**
     * Unchangeable copies of lists of links.
     *
     * @param links The lists.
     * @return The copies.
     */
    private static List<List<Link>> freeze(List<List<Link>> links) {
        return links.stream().map(List::copyOf).toList();
    }

    /** A set of pairs: added to, then sealed, then looked up. */
    private static final class Pairs {

        /** How many a new set has room for. */
        private static final int START = 256;

        /** The pairs, sorted once sealed. */
        private long[] pairs = new long[START];

        /** How many are held, duplicates gone once sealed. */
        private int size;

        /**
         * Add a pair, before sealing.
         *
         * @param pair The pair.
         */
        void add(long pair) {
            if (size == pairs.length) {
                pairs = Arrays.copyOf(pairs, size * 2);
            }
            pairs[size++] = pair;
        }

        /** Sort the pairs and drop duplicates, so they can be looked up. */
        void seal() {
            Arrays.sort(pairs, 0, size);
            int kept = 0;
            for (int i = 0; i < size; ++i) {
                if (kept == 0 || pairs[i] != pairs[kept - 1]) {
                    pairs[kept++] = pairs[i];
                }
            }
            size = kept;
        }

        /**
         * How many pairs are held.
         *
         * @return The count.
         */
        int size() {
            return size;
        }

        /**
         * A pair, once sealed.
         *
         * @param index Which, in order.
         * @return The pair.
         */
        long get(int index) {
            return pairs[index];
        }

        /**
         * Whether a pair is held, once sealed.
         *
         * @param pair The pair.
         * @return True if it is.
         */
        boolean contains(long pair) {
            return Arrays.binarySearch(pairs, 0, size, pair) >= 0;
        }
    }

    /**
     * Two numbers in one, for sets of pairs.
     *
     * @param from The first.
     * @param to The second.
     * @return The pair.
     */
    private static long pair(int from, int to) {
        return (long) from << Integer.SIZE | to & 0xFFFFFFFFL;
    }

    /**
     * Where a move ends in a chunk.
     *
     * @param pos The chunk.
     * @param move The move.
     * @return The cell index, or {@link #NONE} if it ends in another chunk.
     */
    private static int inChunk(ChunkPos pos, Move move) {
        if (move.x() >> World.CHUNK_SHIFT != pos.x()
                || move.y() >> World.CHUNK_SHIFT != pos.y()
                || move.z() >> World.CHUNK_SHIFT != pos.z()) {
            return NONE;
        }
        return index(move.x(), move.y(), move.z());
    }

    /**
     * The chunk.
     *
     * @return Its position.
     */
    public ChunkPos pos() {
        return pos;
    }

    /**
     * A cell's level 1 group.
     *
     * @param index The cell index.
     * @return The group, or {@link #NONE} if the cell isn't a place for the class.
     */
    public int level1(int index) {
        return level1[index];
    }

    /**
     * A cell's level 2 group.
     *
     * @param index The cell index.
     * @return The group, or {@link #NONE} if the cell isn't a place for the class.
     */
    public int level2(int index) {
        final int group = level1[index];
        return group == NONE ? NONE : parent[group];
    }

    /**
     * How many level 1 groups there are.
     *
     * @return The count.
     */
    public int count1() {
        return parent.length;
    }

    /**
     * How many level 2 groups there are.
     *
     * @return The count.
     */
    public int count2() {
        return representative2.length;
    }

    /**
     * A level 1 group's level 2 group.
     *
     * @param group The level 1 group.
     * @return Its parent.
     */
    public int parent(int group) {
        return parent[group];
    }

    /**
     * How many places a level 1 group has.
     *
     * @param group The group.
     * @return The count.
     */
    public int places1(int group) {
        return places1[group];
    }

    /**
     * A level 1 group's representative place.
     *
     * @param group The group.
     * @return The cell index.
     */
    public int representative1(int group) {
        return representative1[group];
    }

    /**
     * A level 2 group's representative place.
     *
     * @param group The group.
     * @return The cell index.
     */
    public int representative2(int group) {
        return representative2[group];
    }

    /**
     * The links leaving a level 1 group.
     *
     * @param group The group.
     * @return The links.
     */
    public List<Link> links1(int group) {
        return links1.get(group);
    }

    /**
     * The links leaving a level 2 group.
     *
     * @param group The group.
     * @return The links.
     */
    public List<Link> links2(int group) {
        return links2.get(group);
    }

    /**
     * Whether every place in both builds is in the same level 2 group in each: then links from
     * other chunks that land here, which are only at places in both, name the same groups.
     *
     * @param other The other build, of the same chunk.
     * @return True if no place in both changed level 2 group.
     */
    boolean sameLevel2(@NonNull ChunkGroups other) {
        for (int i = 0; i < CELLS; ++i) {
            final int mine = level2(i);
            final int theirs = other.level2(i);
            if (mine != NONE && theirs != NONE && mine != theirs) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether two builds hold the same groups, numbered the same, with the same links and
     * representatives.
     *
     * @param other The other build.
     * @return True if they are the same.
     */
    boolean sameAs(@NonNull ChunkGroups other) {
        return pos.equals(other.pos)
                && Arrays.equals(level1, other.level1)
                && Arrays.equals(parent, other.parent)
                && Arrays.equals(representative1, other.representative1)
                && Arrays.equals(representative2, other.representative2)
                && Arrays.equals(places1, other.places1)
                && links1.equals(other.links1)
                && links2.equals(other.links2);
    }

    /**
     * Roughly how much memory the groups take, for measuring.
     *
     * @return The estimate, in bytes.
     */
    public long bytes() {
        long bytes =
                MemoryEstimate.OBJECT
                        + MemoryEstimate.array(level1.length, Short.BYTES)
                        + MemoryEstimate.array(parent.length, Integer.BYTES)
                        + MemoryEstimate.array(representative1.length, Integer.BYTES)
                        + MemoryEstimate.array(representative2.length, Integer.BYTES)
                        + MemoryEstimate.array(places1.length, Integer.BYTES);
        // Level 2 lists hold the same links as level 1's
        for (List<Link> links : links1) {
            bytes += MemoryEstimate.list(links.size()) + links.size() * MemoryEstimate.LINK;
        }
        for (List<Link> links : links2) {
            bytes += MemoryEstimate.list(links.size());
        }
        return bytes;
    }
}
