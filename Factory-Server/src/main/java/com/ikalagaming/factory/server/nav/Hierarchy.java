package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.Predicate;

/**
 * One size class's groups at every level, built when a search first needs them. See the Navigation
 * design doc, "Hierarchy".
 *
 * <ul>
 *   <li>Levels 1 and 2 are a chunk's {@link ChunkGroups}, built from its nav chunk and its
 *       neighbors', and built again when one of those is replaced.
 *   <li>Levels 3 to {@link #top()} are {@link UpperBox}es over 2 x 2 x 2 boxes of the level below,
 *       an octree over chunks, dropped when a chunk under them changes.
 * </ul>
 *
 * <p>Safe to use from any thread: groups never change once built. Whoever owns the nav chunks calls
 * {@link #changed} when one is added or dropped, and {@link #edited} when one is rebuilt after
 * blocks changed, and a build that overlaps a change isn't kept, so nothing stale is used twice;
 * two threads building the same box just do the work twice.
 *
 * <p>After an edit, only the level 1 boxes holding places whose moves could pass through a changed
 * block are built again ({@link ChunkGroups#rebuild}); the rest of the chunk keeps its groups. See
 * the Navigation design doc, "Edits and Streaming".
 */
public final class Hierarchy {

    /** What a reachability query found. */
    public enum Answer {
        /** The goal can be reached. */
        YES,
        /** It can't. */
        NO,
        /** The query ran out of groups to look at before it knew. */
        UNKNOWN
    }

    /** How many groups a reachability query looks at, unless told otherwise. */
    public static final int DEFAULT_LIMIT = 20_000;

    /** The top level unless told otherwise: boxes of 16 chunks, 256 m, along a side. */
    public static final int DEFAULT_TOP = 6;

    /** The class. */
    private final SizeClass size;

    /** The reach links are built with, covering every profile that uses this. */
    private final Reach reach;

    /**
     * The reach places are joined into groups with, which every profile that uses this covers, so
     * each group is strongly connected for all of them.
     */
    private final Reach common;

    /** The top level. */
    private final int top;

    /** Finds a chunk's finished nav chunk, or gives null. */
    private final Function<ChunkPos, NavChunk> navChunks;

    /** Whether a box at level 3 or above holds any nav chunk; empty boxes are skipped. */
    private final Predicate<GroupRef> occupied;

    /** The chunk groups built so far. */
    private final Map<ChunkPos, ChunkGroups> groups = new ConcurrentHashMap<>();

    /** The upper boxes built so far. */
    private final Map<BoxKey, UpperBox> upper = new ConcurrentHashMap<>();

    /** Each level 2 group's links merged so far. */
    private final Map<GroupRef, List<Link>> merged = new ConcurrentHashMap<>();

    /** The groups in {@link #merged}, by their chunk. Guarded by {@link #keeping}. */
    private final Map<ChunkPos, List<GroupRef>> mergedIn = new HashMap<>();

    /**
     * Counts changes, so a build that overlaps one isn't kept. Raised once all a change drops is
     * gone, as a build that begins before then may still use it. Raised under {@link #keeping}.
     */
    private final AtomicLong changes = new AtomicLong();

    /** Each kept chunk's level 1 boxes to build again before it is used, a bit per box. */
    private final Map<ChunkPos, Long> dirty = new ConcurrentHashMap<>();

    /** How many chunks' groups were built again in part after edits, for tests. */
    private final AtomicInteger partial = new AtomicInteger();

    /** Keeps a build from being kept across a change that started after it. */
    private final ReentrantLock keeping = new ReentrantLock();

    /** Blocks along x and z from a changed block to the places whose moves could pass it. */
    private final int nearSide;

    /** Blocks under a changed block to the places whose moves could pass it: jumps and arcs. */
    private final int nearBelow;

    /** Blocks over a changed block to the places whose moves could pass it: steps and gaps. */
    private final int nearAbove;

    /** Blocks along x and z from a changed block to the places whose drops could pass it. */
    private final int dropSide;

    /** Blocks over a changed block to the places whose drops could pass it. */
    private final int dropAbove;

    /** Blocks added to every margin, in case a move reads a little further than worked out. */
    private static final int SLACK = 1;

    /** An upper box's place in the octree. */
    private record BoxKey(int level, int x, int y, int z) {}

    /**
     * A size class's hierarchy, up to the default top level.
     *
     * @param size The class.
     * @param reach The reach its links are built with, and places are joined with: one profile's.
     * @param navChunks Finds a chunk's finished nav chunk, or gives null.
     */
    public Hierarchy(
            @NonNull SizeClass size,
            @NonNull Reach reach,
            @NonNull Function<ChunkPos, NavChunk> navChunks) {
        this(size, reach, reach, DEFAULT_TOP, navChunks, box -> true);
    }

    /**
     * A size class's hierarchy.
     *
     * @param size The class.
     * @param reach The reach its links are built with, covering every profile that uses it.
     * @param common The reach places are joined into groups with, which every profile that uses it
     *     covers.
     * @param top The top level, 2 or more.
     * @param navChunks Finds a chunk's finished nav chunk, or gives null.
     * @param occupied Whether a box at level 3 or above, given as a group 0 in it, holds any nav
     *     chunk; when in doubt, true.
     * @throws IllegalArgumentException If the top is below level 2, or the reach doesn't cover the
     *     common one.
     */
    public Hierarchy(
            @NonNull SizeClass size,
            @NonNull Reach reach,
            @NonNull Reach common,
            int top,
            @NonNull Function<ChunkPos, NavChunk> navChunks,
            @NonNull Predicate<GroupRef> occupied) {
        if (top < GroupRef.CHUNK_LEVEL) {
            throw new IllegalArgumentException("The top level is 2 or more");
        }
        if (!reach.covers(common)) {
            throw new IllegalArgumentException("The links' reach must cover the common one");
        }
        this.size = size;
        this.reach = reach;
        this.common = common.joining();
        this.top = top;
        this.navChunks = navChunks;
        this.occupied = occupied;
        // How far a body's box reaches past its cell, and how many cells tall it is
        final int body =
                Math.max(
                        -Math.floorDiv(size.low(), BlockShape.CELL),
                        Math.floorDiv(size.high() - 1, BlockShape.CELL));
        final int tall = Math.ceilDiv(size.height(), BlockShape.CELL);
        // Moves read the cells a gap away and beside them, as far up as a jump's arc and as far
        // down as a gap lands; drops read the column one over, as far down as the longest drop
        // A wall climb reads its own column and the wall's up to the floor on top
        final int rise =
                Math.max(
                        Math.ceilDiv(Math.max(reach.jump(), BlockShape.CELL), BlockShape.CELL),
                        reach.clings() ? MoveGenerator.WALL_BLOCKS : 0);
        // An edit changes the air clearance of cells whose box reaches it, for every class up to
        // the largest, which changes the leaves in their boxes, which the leaves and standing
        // places around them fly to, from far below as well as near. Water leaves need no more
        // than the moves' own margins: every move into, through and out of them reaches only the
        // next cell or leaf
        final SizeClass largest = SizeClass.values()[SizeClass.values().length - 1];
        final int largestTall = Math.ceilDiv(largest.height(), BlockShape.CELL);
        final int largestBody =
                Math.max(
                        -Math.floorDiv(largest.low(), BlockShape.CELL),
                        Math.floorDiv(largest.high() - 1, BlockShape.CELL));
        final int air =
                reach.fly() ? 2 * ChunkGroups.BOX + largestTall + 2 * largestBody + SLACK : 0;
        // Special moves: a leap's arc reaches its length out and its rise up; a glide goes out
        // and down at most its limit each way; a blink reads the places within its reach
        final int glide = reach.glide() > 0 ? MoveGenerator.GLIDE_BLOCKS : 0;
        final int special = Math.max(Math.max(reach.leap(), glide), reach.blink());
        final int specialRise =
                Math.max(Math.ceilDiv(reach.leapHeight(), BlockShape.CELL), reach.blink());
        final int specialDrop = Math.max(glide, reach.blink());
        nearSide = Math.max(Math.max(reach.gap(), special) + 1 + 2 * body + SLACK, air);
        nearBelow = Math.max(Math.max(rise, specialRise) + tall + 1 + SLACK, air);
        nearAbove =
                Math.max(
                        Math.max(Math.ceilDiv(reach.safeDrop(), BlockShape.CELL), specialDrop)
                                + 2
                                + SLACK,
                        air);
        dropSide = 1 + 2 * body + SLACK;
        // A wall climb down reads the wall under its edge and the column beside it
        dropAbove =
                Math.max(
                                Math.ceilDiv(reach.maxDrop(), BlockShape.CELL),
                                reach.clings() ? MoveGenerator.WALL_BLOCKS : 0)
                        + 2
                        + SLACK;
    }

    /**
     * The class.
     *
     * @return The size class.
     */
    public SizeClass size() {
        return size;
    }

    /**
     * The reach its links are built with.
     *
     * @return The reach.
     */
    public Reach reach() {
        return reach;
    }

    /**
     * The reach places are joined into groups with.
     *
     * @return The reach.
     */
    public Reach common() {
        return common;
    }

    /**
     * Whether a profile with a reach can use this: its moves are within the links' reach, and it
     * makes every move groups are joined with.
     *
     * @param body The profile's reach.
     * @return True if the groups and links answer for it exactly.
     */
    public boolean serves(@NonNull Reach body) {
        return reach.covers(body) && body.covers(common);
    }

    /**
     * A view of the nav chunks this is built from, for one thread to read.
     *
     * @return A new view.
     */
    public NavView view() {
        return new NavView(navChunks);
    }

    /**
     * Whether a body with a reach makes a link now: it covers the link's need, or the link goes
     * into a door that is open now.
     *
     * @param view The world.
     * @param body The body's reach.
     * @param link The link.
     * @return True if it does.
     */
    boolean allows(@NonNull NavView view, @NonNull Reach body, @NonNull Link link) {
        if (body.covers(link.need())) {
            return true;
        }
        final Move move = link.move();
        return body.allows(link.need(), view.marks(size, move.x(), move.y(), move.z()));
    }

    /**
     * The top level.
     *
     * @return The level.
     */
    public int top() {
        return top;
    }

    /**
     * A chunk's groups, built now if they aren't kept. Whoever owns the nav chunks calls {@link
     * #changed} when one is replaced or dropped, so kept groups are current.
     *
     * @param pos The chunk.
     * @return The groups, or empty if the chunk has no nav chunk.
     */
    public Optional<ChunkGroups> groups(@NonNull ChunkPos pos) {
        final long before = changes.get();
        final ChunkGroups known = groups.get(pos);
        final Long boxes = dirty.get(pos);
        if (known != null && boxes == null) {
            return Optional.of(known);
        }
        if (navChunks.apply(pos) == null) {
            return Optional.empty();
        }
        final NavChunk[] near = new NavChunk[ChunkGroups.NEIGHBORS];
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final int slot = ChunkGroups.neighbor(dx, dy, dz);
                    near[slot] =
                            navChunks.apply(new ChunkPos(pos.x() + dx, pos.y() + dy, pos.z() + dz));
                }
            }
        }
        if (near[ChunkGroups.neighbor(0, 0, 0)] == null) {
            return Optional.empty();
        }
        // Built from the nav chunks just read, so a build finishing meanwhile can't mix in
        final NavView view =
                new NavView(
                        other -> {
                            final int dx = other.x() - pos.x();
                            final int dy = other.y() - pos.y();
                            final int dz = other.z() - pos.z();
                            if (Math.abs(dx) > 1 || Math.abs(dy) > 1 || Math.abs(dz) > 1) {
                                return null;
                            }
                            return near[ChunkGroups.neighbor(dx, dy, dz)];
                        });
        // Past the early return, a kept build always has dirty boxes
        final ChunkGroups built =
                known != null
                        ? ChunkGroups.rebuild(known, boxes, view, size, reach, common)
                        : ChunkGroups.build(pos, view, size, reach, common);
        if (known != null && boxes != ChunkGroups.ALL_BOXES) {
            partial.incrementAndGet();
        }
        // What is kept above the chunk goes only if its groups changed; the neighbors' merged links
        // name its level 2 groups by number, so they go only if those were numbered anew
        final boolean same = known != null && known.sameAs(built);
        final boolean renumbered = known != null && !known.sameLevel2(built);
        // Not kept if something changed meanwhile, since it may be built on what changed
        keeping.lock();
        try {
            if (changes.get() == before) {
                groups.put(pos, built);
                dirty.remove(pos);
                if (renumbered) {
                    forNeighbors(pos, this::dropLinked);
                    changes.incrementAndGet();
                } else if (known != null && !same) {
                    dropLinked(pos);
                    changes.incrementAndGet();
                }
            }
        } finally {
            keeping.unlock();
        }
        return Optional.of(built);
    }

    /**
     * Forget what was built on a nav chunk, when it is replaced or dropped: the groups of it and
     * its neighbors, whose moves look into it, and every upper box above those.
     *
     * @param pos The chunk.
     */
    public void changed(@NonNull ChunkPos pos) {
        keeping.lock();
        try {
            forNeighbors(
                    pos,
                    near -> {
                        groups.remove(near);
                        dirty.remove(near);
                        dropLinked(near);
                    });
            changes.incrementAndGet();
        } finally {
            keeping.unlock();
        }
    }

    /**
     * Do something for a chunk and each of its 26 neighbors.
     *
     * @param pos The chunk.
     * @param action What to do with each.
     */
    private static void forNeighbors(ChunkPos pos, Consumer<ChunkPos> action) {
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    action.accept(new ChunkPos(pos.x() + dx, pos.y() + dy, pos.z() + dz));
                }
            }
        }
    }

    /**
     * Build again, now, the groups of every chunk marked by an edit in a region of chunks, so what
     * is kept around them is current before it is handed out: building one again drops its
     * neighbors' merged links and upper boxes if its level 2 groups were numbered anew.
     *
     * @param minX The least chunk x.
     * @param minY The least chunk y.
     * @param minZ The least chunk z.
     * @param maxX The greatest chunk x, included.
     * @param maxY The greatest chunk y, included.
     * @param maxZ The greatest chunk z, included.
     */
    private void settle(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (dirty.isEmpty()) {
            return;
        }
        for (ChunkPos pos : List.copyOf(dirty.keySet())) {
            if (pos.x() >= minX
                    && pos.x() <= maxX
                    && pos.y() >= minY
                    && pos.y() <= maxY
                    && pos.z() >= minZ
                    && pos.z() <= maxZ) {
                groups(pos);
            }
        }
    }

    /**
     * Mark what changed blocks may have changed, when the nav chunks around them are rebuilt: the
     * level 1 boxes of every place whose moves could pass through one, built again before they or
     * anything kept over or next to them is next used. A chunk whose groups come out different
     * drops its merged links and the upper boxes over it; the chunks next to it keep theirs unless
     * its level 2 groups were numbered anew, since their links name them.
     *
     * @param cells The changed blocks, as x, y and z.
     */
    public void edited(@NonNull Collection<int[]> cells) {
        edited(cells, box -> {});
    }

    /**
     * Mark what changed blocks may have changed, and tell which level 1 boxes that is. See {@link
     * #edited(Collection)}.
     *
     * @param cells The changed blocks, as x, y and z.
     * @param boxes Gets each level 1 box marked, packed ({@link #boxOf}), in every chunk, whether
     *     or not its groups are kept; a box may come more than once.
     */
    public void edited(@NonNull Collection<int[]> cells, @NonNull LongConsumer boxes) {
        keeping.lock();
        try {
            final NavView view = new NavView(navChunks);
            for (int[] cell : cells) {
                mark(
                        cell[0] - nearSide,
                        cell[1] - nearBelow,
                        cell[2] - nearSide,
                        cell[0] + nearSide,
                        cell[1] + nearAbove,
                        cell[2] + nearSide,
                        boxes);
                final int top = dropTop(view, cell[0], cell[1], cell[2]);
                if (top > cell[1] + nearAbove) {
                    mark(
                            cell[0] - dropSide,
                            cell[1],
                            cell[2] - dropSide,
                            cell[0] + dropSide,
                            top,
                            cell[2] + dropSide,
                            boxes);
                }
            }
            changes.incrementAndGet();
        } finally {
            keeping.unlock();
        }
    }

    /**
     * The highest place whose drops could pass a changed block. A drop falls through open cells
     * only, so it can't come from above the first block over the changed one in any column near it:
     * a drop that lands on that block, or stops at a floor on it, never reaches lower. Blocks above
     * changed in the same batch mark their own drops.
     *
     * @param view The nav chunks as they are now.
     * @param x The changed block's x.
     * @param y Its y.
     * @param z Its z.
     * @return The highest y to mark.
     */
    private int dropTop(NavView view, int x, int y, int z) {
        int open = y;
        for (int cz = z - dropSide; cz <= z + dropSide; ++cz) {
            for (int cx = x - dropSide; cx <= x + dropSide; ++cx) {
                int cy = y + 1;
                while (cy <= y + dropAbove
                        && view.cell(cx, cy, cz).kind() == BlockShape.Kind.OPEN) {
                    ++cy;
                }
                open = Math.max(open, cy);
            }
        }
        // The place on top of that block, and the slack
        return Math.min(y + dropAbove, open + 1 + SLACK);
    }

    /**
     * Mark the level 1 boxes a block region overlaps to be built again, in chunks with groups kept.
     *
     * @param minX The region's least x.
     * @param minY Its least y.
     * @param minZ Its least z.
     * @param maxX Its greatest x, included.
     * @param maxY Its greatest y, included.
     * @param maxZ Its greatest z, included.
     * @param boxes Gets each box the region overlaps, packed.
     */
    private void mark(
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ, LongConsumer boxes) {
        final int shift = World.CHUNK_SHIFT;
        final int box = ChunkGroups.BOX;
        for (int cy = minY >> shift; cy <= maxY >> shift; ++cy) {
            for (int cz = minZ >> shift; cz <= maxZ >> shift; ++cz) {
                for (int cx = minX >> shift; cx <= maxX >> shift; ++cx) {
                    final ChunkPos pos = new ChunkPos(cx, cy, cz);
                    long bits = 0;
                    final int baseX = cx << shift;
                    final int baseY = cy << shift;
                    final int baseZ = cz << shift;
                    for (int y = Math.max(minY, baseY);
                            y <= Math.min(maxY, baseY + World.CHUNK_SIZE - 1);
                            y = (y & -box) + box) {
                        for (int z = Math.max(minZ, baseZ);
                                z <= Math.min(maxZ, baseZ + World.CHUNK_SIZE - 1);
                                z = (z & -box) + box) {
                            for (int x = Math.max(minX, baseX);
                                    x <= Math.min(maxX, baseX + World.CHUNK_SIZE - 1);
                                    x = (x & -box) + box) {
                                bits |= ChunkGroups.boxBit(x, y, z);
                                boxes.accept(boxOf(x, y, z));
                            }
                        }
                    }
                    // Groups not kept are built whole when first used
                    if (groups.containsKey(pos)) {
                        dirty.merge(pos, bits, (a, b) -> a | b);
                    }
                }
            }
        }
    }

    /**
     * The level 1 box holding a cell, packed like a place ({@link NavView#pack}) in box units.
     *
     * @param x The cell's x.
     * @param y The cell's y.
     * @param z The cell's z.
     * @return The packed box.
     */
    public static long boxOf(int x, int y, int z) {
        final int shift = Integer.numberOfTrailingZeros(ChunkGroups.BOX);
        return NavView.pack(x >> shift, y >> shift, z >> shift);
    }

    /**
     * Drop a chunk's merged links and every upper box above it. Called holding {@link #keeping}.
     *
     * @param pos The chunk.
     */
    private void dropLinked(ChunkPos pos) {
        final List<GroupRef> kept = mergedIn.remove(pos);
        if (kept != null) {
            kept.forEach(merged::remove);
        }
        dropAbove(pos);
    }

    /**
     * Drop every upper box above a chunk.
     *
     * @param pos The chunk.
     */
    private void dropAbove(ChunkPos pos) {
        for (int level = GroupRef.CHUNK_LEVEL + 1; level <= top; ++level) {
            final int shift = level - GroupRef.CHUNK_LEVEL;
            upper.remove(new BoxKey(level, pos.x() >> shift, pos.y() >> shift, pos.z() >> shift));
        }
    }

    /**
     * How many chunks have groups kept.
     *
     * @return The count.
     */
    public int builtCount() {
        return groups.size();
    }

    /**
     * How many chunks' groups were built again in part after edits.
     *
     * @return The count.
     */
    int partialBuilds() {
        return partial.get();
    }

    /**
     * How many upper boxes are kept.
     *
     * @return The count.
     */
    public int upperCount() {
        return upper.size();
    }

    /**
     * Roughly how much memory the kept groups, boxes and merged links take, for measuring.
     *
     * @return The estimate, in bytes.
     */
    public long bytes() {
        long bytes = 0;
        for (ChunkGroups chunk : groups.values()) {
            bytes += chunk.bytes();
        }
        for (UpperBox box : upper.values()) {
            bytes +=
                    MemoryEstimate.OBJECT
                            + box.groupOf().size() * MemoryEstimate.MAP_ENTRY
                            + MemoryEstimate.array(box.count(), Long.BYTES);
            for (List<Link> links : box.links()) {
                bytes += MemoryEstimate.list(links.size());
            }
        }
        for (List<Link> links : merged.values()) {
            bytes += MemoryEstimate.MAP_ENTRY + MemoryEstimate.list(links.size());
        }
        return bytes;
    }

    /**
     * An upper box, built now if it isn't kept.
     *
     * @param level The level, 3 to the top.
     * @param x The box's x.
     * @param y The box's y.
     * @param z The box's z.
     * @return The box.
     */
    public UpperBox upper(int level, int x, int y, int z) {
        final BoxKey key = new BoxKey(level, x, y, z);
        final int shift = level - GroupRef.CHUNK_LEVEL;
        // Chunks whose links land in the box can renumber what it names
        settle(
                (x << shift) - 1,
                (y << shift) - 1,
                (z << shift) - 1,
                (x + 1 << shift),
                (y + 1 << shift),
                (z + 1 << shift));
        final UpperBox known = upper.get(key);
        if (known != null) {
            return known;
        }
        final long before = changes.get();
        final UpperBox built = buildUpper(level, x, y, z);
        keeping.lock();
        try {
            if (changes.get() == before) {
                upper.put(key, built);
            }
        } finally {
            keeping.unlock();
        }
        return built;
    }

    /**
     * The group a place is in at a level.
     *
     * @param place The packed place.
     * @param level The level, 2 to the top.
     * @return The group, or null if it isn't a place for the class.
     */
    public GroupRef resolve(long place, int level) {
        final int x = NavView.unpackX(place);
        final int y = NavView.unpackY(place);
        final int z = NavView.unpackZ(place);
        final ChunkPos pos = ChunkPos.containing(x, y, z);
        final Optional<ChunkGroups> chunk = groups(pos);
        if (chunk.isEmpty()) {
            return null;
        }
        final int id = chunk.get().level2(ChunkGroups.index(x, y, z));
        if (id == ChunkGroups.NONE) {
            return null;
        }
        GroupRef ref = new GroupRef(GroupRef.CHUNK_LEVEL, pos.x(), pos.y(), pos.z(), id);
        for (int k = GroupRef.CHUNK_LEVEL + 1; k <= level; ++k) {
            final int shift = k - GroupRef.CHUNK_LEVEL;
            final int bx = pos.x() >> shift;
            final int by = pos.y() >> shift;
            final int bz = pos.z() >> shift;
            final Integer group = upper(k, bx, by, bz).groupOf().get(ref);
            if (group == null) {
                return null;
            }
            ref = new GroupRef(k, bx, by, bz, group);
        }
        return ref;
    }

    /**
     * The links leaving a group.
     *
     * @param ref The group.
     * @return The links, empty if the group is gone.
     */
    public List<Link> links(@NonNull GroupRef ref) {
        if (ref.level() == GroupRef.CHUNK_LEVEL) {
            settle(ref.x() - 1, ref.y() - 1, ref.z() - 1, ref.x() + 1, ref.y() + 1, ref.z() + 1);
            final List<Link> known = merged.get(ref);
            if (known != null) {
                return known;
            }
            final long before = changes.get();
            final Optional<ChunkGroups> chunk = groups(ref.chunk());
            if (chunk.isEmpty() || ref.id() >= chunk.get().count2()) {
                return List.of();
            }
            final List<Link> links = merge(chunk.get(), chunk.get().links2(ref.id()));
            keeping.lock();
            try {
                if (changes.get() == before && merged.put(ref, links) == null) {
                    mergedIn.computeIfAbsent(ref.chunk(), key -> new ArrayList<>()).add(ref);
                }
            } finally {
                keeping.unlock();
            }
            return links;
        }
        final UpperBox box = upper(ref.level(), ref.x(), ref.y(), ref.z());
        return ref.id() < box.count() ? box.links().get(ref.id()) : List.of();
    }

    /** What makes two links the same: where they leave from, where they land, and their need. */
    private record LinkKey(int fromGroup, GroupRef to, Reach need) {}

    /**
     * Merge a level 2 group's links: of the links from one level 1 group to one level 2 group with
     * one need, only the cheapest is kept. Exact for reachability, since the group landed in is
     * strongly connected, and keeping one per level 1 group keeps crossings spread along the
     * group's edge. A link landing on no group is dropped.
     *
     * @param chunk The groups of the chunk the links leave.
     * @param links The links.
     * @return The merged links.
     */
    private List<Link> merge(ChunkGroups chunk, List<Link> links) {
        final Map<LinkKey, Link> best = new LinkedHashMap<>();
        for (Link link : links) {
            final GroupRef to = resolve(link.move().place(), GroupRef.CHUNK_LEVEL);
            if (to == null) {
                continue;
            }
            final long from = link.from();
            final int fromGroup =
                    chunk.level1(
                            ChunkGroups.index(
                                    NavView.unpackX(from),
                                    NavView.unpackY(from),
                                    NavView.unpackZ(from)));
            best.merge(
                    new LinkKey(fromGroup, to, link.need()),
                    link,
                    (a, b) -> b.move().cost() < a.move().cost() ? b : a);
        }
        return List.copyOf(best.values());
    }

    /**
     * Build an upper box from the eight boxes a level down.
     *
     * @param level The level.
     * @param x The box's x.
     * @param y The box's y.
     * @param z The box's z.
     * @return The box.
     */
    private UpperBox buildUpper(int level, int x, int y, int z) {
        final List<GroupRef> children = new ArrayList<>();
        final List<List<Link>> childLinks = new ArrayList<>();
        final List<Long> childReps = new ArrayList<>();
        final int below = level - 1;
        for (int dy = 0; dy <= 1; ++dy) {
            for (int dz = 0; dz <= 1; ++dz) {
                for (int dx = 0; dx <= 1; ++dx) {
                    final int cx = 2 * x + dx;
                    final int cy = 2 * y + dy;
                    final int cz = 2 * z + dz;
                    if (below == GroupRef.CHUNK_LEVEL) {
                        final ChunkPos pos = new ChunkPos(cx, cy, cz);
                        final Optional<ChunkGroups> chunk = groups(pos);
                        if (chunk.isEmpty()) {
                            continue;
                        }
                        for (int id = 0; id < chunk.get().count2(); ++id) {
                            children.add(new GroupRef(below, cx, cy, cz, id));
                            childLinks.add(links(new GroupRef(below, cx, cy, cz, id)));
                            final int rep = chunk.get().representative2(id);
                            childReps.add(
                                    NavView.pack(
                                            (int) pos.blockX() + ChunkGroups.indexX(rep),
                                            (int) pos.blockY() + ChunkGroups.indexY(rep),
                                            (int) pos.blockZ() + ChunkGroups.indexZ(rep)));
                        }
                    } else {
                        if (!occupied.test(new GroupRef(below, cx, cy, cz, 0))) {
                            continue;
                        }
                        final UpperBox child = upper(below, cx, cy, cz);
                        for (int id = 0; id < child.count(); ++id) {
                            children.add(new GroupRef(below, cx, cy, cz, id));
                            childLinks.add(child.links().get(id));
                            childReps.add(child.representatives()[id]);
                        }
                    }
                }
            }
        }
        final Map<GroupRef, Integer> childIndex = new HashMap<>();
        for (int i = 0; i < children.size(); ++i) {
            childIndex.put(children.get(i), i);
        }
        final GroupRef box = new GroupRef(level, x, y, z, 0);
        // Where each link lands among the children, if inside the box
        final List<int[]> targets = new ArrayList<>();
        final Set<Long> walks = new HashSet<>();
        for (int i = 0; i < children.size(); ++i) {
            final List<Link> links = childLinks.get(i);
            final int[] to = new int[links.size()];
            for (int l = 0; l < links.size(); ++l) {
                to[l] = ChunkGroups.NONE;
                final Move move = links.get(l).move();
                if (!box.boxHolds(move.x(), move.y(), move.z())) {
                    continue;
                }
                final GroupRef target = resolve(move.place(), below);
                final Integer j = target == null ? null : childIndex.get(target);
                if (j == null) {
                    // A dead end: lands on nothing the box knows
                    to[l] = Integer.MIN_VALUE;
                    continue;
                }
                to[l] = j;
                if (common.covers(links.get(l).need())) {
                    walks.add((long) i << Integer.SIZE | j);
                }
            }
            targets.add(to);
        }
        final UnionFind sets = new UnionFind(children.size());
        for (long walk : walks) {
            final int from = (int) (walk >> Integer.SIZE);
            final int to = (int) walk;
            if (walks.contains((long) to << Integer.SIZE | from)) {
                sets.union(from, to);
            }
        }
        final int[] group = new int[children.size()];
        final Map<Integer, Integer> rootGroup = new HashMap<>();
        for (int i = 0; i < children.size(); ++i) {
            group[i] = rootGroup.computeIfAbsent(sets.find(i), root -> rootGroup.size());
        }
        final int count = rootGroup.size();
        final List<List<Link>> links = new ArrayList<>();
        final List<List<Long>> members = new ArrayList<>();
        for (int g = 0; g < count; ++g) {
            links.add(new ArrayList<>());
            members.add(new ArrayList<>());
        }
        final Map<GroupRef, Integer> groupOf = new HashMap<>();
        for (int i = 0; i < children.size(); ++i) {
            groupOf.put(children.get(i), group[i]);
            members.get(group[i]).add(childReps.get(i));
            final List<Link> out = childLinks.get(i);
            final int[] to = targets.get(i);
            for (int l = 0; l < out.size(); ++l) {
                if (to[l] == Integer.MIN_VALUE || to[l] >= 0 && group[to[l]] == group[i]) {
                    continue;
                }
                links.get(group[i]).add(out.get(l));
            }
        }
        final long[] representatives = new long[count];
        for (int g = 0; g < count; ++g) {
            representatives[g] = middle(members.get(g));
        }
        return new UpperBox(
                level,
                x,
                y,
                z,
                Map.copyOf(groupOf),
                links.stream().map(List::copyOf).toList(),
                representatives);
    }

    /**
     * The place of a list nearest their middle, the first on ties.
     *
     * @param places The packed places.
     * @return The place.
     */
    private static long middle(List<Long> places) {
        double sx = 0;
        double sy = 0;
        double sz = 0;
        for (long place : places) {
            sx += NavView.unpackX(place);
            sy += NavView.unpackY(place);
            sz += NavView.unpackZ(place);
        }
        sx /= places.size();
        sy /= places.size();
        sz /= places.size();
        long best = places.getFirst();
        double bestDistance = Double.MAX_VALUE;
        for (long place : places) {
            final double dx = NavView.unpackX(place) - sx;
            final double dy = NavView.unpackY(place) - sy;
            final double dz = NavView.unpackZ(place) - sz;
            final double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = place;
            }
        }
        return best;
    }

    /**
     * Whether a body with a reach can get from a place to another, by a search over the top level's
     * groups. It is exact for a body this {@link #serves}, since each group is strongly connected
     * inside its box for it and its links are every move out of it.
     *
     * @param bodyReach The body's reach.
     * @param start The packed start place.
     * @param goal The packed goal place.
     * @param limit The most groups to look at.
     * @return The answer, {@link Answer#NO} if either end isn't a place for the class.
     */
    public Answer reachable(@NonNull Reach bodyReach, long start, long goal, int limit) {
        final GroupRef from = resolve(start, top);
        final GroupRef to = resolve(goal, top);
        if (from == null || to == null) {
            return Answer.NO;
        }
        final NavView view = view();
        final Set<GroupRef> visited = new HashSet<>();
        final ArrayDeque<GroupRef> open = new ArrayDeque<>();
        visited.add(from);
        open.add(from);
        while (!open.isEmpty()) {
            final GroupRef node = open.poll();
            if (node.equals(to)) {
                return Answer.YES;
            }
            if (visited.size() > limit) {
                return Answer.UNKNOWN;
            }
            for (Link link : links(node)) {
                if (!allows(view, bodyReach, link)) {
                    continue;
                }
                final GroupRef next = resolve(link.move().place(), top);
                if (next != null && visited.add(next)) {
                    open.add(next);
                }
            }
        }
        return Answer.NO;
    }
}
