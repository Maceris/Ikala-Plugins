package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.SizeClass;

import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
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
 * {@link #changed} when one changes, and a build that overlaps a change isn't kept, so nothing
 * stale is used twice; two threads building the same box just do the work twice.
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

    /** Counts changes, so a build that overlaps one isn't kept. */
    private final AtomicLong changes = new AtomicLong();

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
        this.common = common;
        this.top = top;
        this.navChunks = navChunks;
        this.occupied = occupied;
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
        final ChunkGroups known = groups.get(pos);
        if (known != null) {
            return Optional.of(known);
        }
        final long before = changes.get();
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
        final ChunkGroups built = ChunkGroups.build(pos, view, size, reach, common);
        // Not kept if something changed meanwhile, since it may be built on what changed
        if (changes.get() == before) {
            groups.put(pos, built);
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
        changes.incrementAndGet();
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    final ChunkPos near = new ChunkPos(pos.x() + dx, pos.y() + dy, pos.z() + dz);
                    groups.remove(near);
                    merged.keySet()
                            .removeIf(
                                    ref ->
                                            ref.x() == near.x()
                                                    && ref.y() == near.y()
                                                    && ref.z() == near.z());
                    dropAbove(near);
                }
            }
        }
    }

    /**
     * Drop every upper box above a chunk.
     *
     * @param pos The chunk.
     */
    private void dropAbove(ChunkPos pos) {
        changes.incrementAndGet();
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
        final UpperBox known = upper.get(key);
        if (known != null) {
            return known;
        }
        final long before = changes.get();
        final UpperBox built = buildUpper(level, x, y, z);
        if (changes.get() == before) {
            upper.put(key, built);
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
            if (changes.get() == before) {
                merged.put(ref, links);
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
                if (!bodyReach.covers(link.need())) {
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
