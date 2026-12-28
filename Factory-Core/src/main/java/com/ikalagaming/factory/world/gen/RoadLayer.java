package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Turns roads' beds into blocks: the surface, the earthworks beside it, bridges and tunnels. See
 * {@link Roads}.
 */
final class RoadLayer {

    /** How high above the bed a tunnel's lights hang. */
    static final int LIGHT_HEIGHT = 2;

    /** How far apart along a bridge its piers stand, in bed points. */
    private static final int PIER_SPACING = 10;

    /** How far down a pier reaches at most, in blocks. */
    private static final int PIER_DEPTH = 96;

    /** The roads. */
    private final Roads roads;

    /** The kinds of road, in order. */
    private final List<RoadKind> kinds;

    /** The structures layer, which places the sites. */
    private final Structures structures;

    /** Chunks generated to the block rules stage. */
    private final Function<ChunkPos, Chunk> base;

    /** The blocks fluids fill with, which aren't ground. */
    private final Set<String> fluidBlocks;

    /**
     * Set up for some roads.
     *
     * @param roads The roads.
     * @param structures The structures layer, whose pieces the roads leave alone.
     * @param base Finds a chunk generated to the block rules stage.
     * @param fluidBlocks The names of blocks fluids fill with.
     */
    RoadLayer(
            @NonNull Roads roads,
            @NonNull Structures structures,
            @NonNull Function<ChunkPos, Chunk> base,
            @NonNull Set<String> fluidBlocks) {
        this.roads = roads;
        kinds = roads.kinds();
        this.structures = structures;
        this.base = base;
        this.fluidBlocks = Set.copyOf(fluidBlocks);
    }

    /**
     * Lay out one stretch of a road's blocks, sorted by chunk: every column whose nearest bed point
     * is in the stretch.
     *
     * @param key The stretch.
     * @return Its blocks in each chunk it reaches.
     */
    Map<ChunkPos, ChunkParts.Part> layout(Roads.StretchKey key) {
        final Roads.Route route = roads.routeOf(key.road());
        final RoadKind kind = kinds.get(key.road().kind());
        final Footprint area = route.stretches().get(key.stretch());
        final int first = key.stretch() * Roads.STRETCH;
        final int last = Math.min(route.xs().length, first + Roads.STRETCH) - 1;
        final double half = kind.width() / 2.0;
        final double reach = half + Roads.SLOPE;
        final List<Footprint> houses = structures.pieceBounds(area);
        final ChunkParts to = new ChunkParts();
        for (long z = area.minZ(); z <= area.maxZ(); ++z) {
            for (long x = area.minX(); x <= area.maxX(); ++x) {
                final int nearest = nearest(route, x, z, reach);
                if (nearest < first || nearest > last) {
                    continue;
                }
                final double distance =
                        Math.hypot(x - route.xs()[nearest], z - route.zs()[nearest]);
                final int bed = route.beds()[nearest];
                if (insideAny(houses, x, bed, z)) {
                    continue;
                }
                if (route.bridges()[nearest]) {
                    if (distance <= half && kind.bridge() != null) {
                        layBridge(to, kind.bridge(), x, z, bed, distance, half, nearest);
                    }
                    continue;
                }
                if (route.tunnels()[nearest]) {
                    layTunnel(to, kind, route, x, z, nearest, distance, half);
                    continue;
                }
                layColumn(to, kind, x, z, bed, distance, half);
            }
        }
        return to.build();
    }

    /**
     * The bed point nearest a column, within some distance.
     *
     * @param route The road.
     * @param x The column's x.
     * @param z The column's z.
     * @param reach How far to look.
     * @return The point's index, or -1 if none is that near.
     */
    static int nearest(Roads.Route route, long x, long z, double reach) {
        int best = -1;
        double bestDistance = reach * reach;
        final long low = Math.floorDiv(x - (long) Math.ceil(reach) - 1, World.CHUNK_SIZE);
        final long high = Math.floorDiv(x + (long) Math.ceil(reach) + 1, World.CHUNK_SIZE);
        final long lowZ = Math.floorDiv(z - (long) Math.ceil(reach) - 1, World.CHUNK_SIZE);
        final long highZ = Math.floorDiv(z + (long) Math.ceil(reach) + 1, World.CHUNK_SIZE);
        for (long cz = lowZ; cz <= highZ; ++cz) {
            for (long cx = low; cx <= high; ++cx) {
                final int[] points = route.index().get(Roads.column(cx, cz));
                if (points == null) {
                    continue;
                }
                for (int i : points) {
                    final double dx = x - route.xs()[i];
                    final double dz = z - route.zs()[i];
                    final double distance = dx * dx + dz * dz;
                    if (distance < bestDistance || (distance == bestDistance && i < best)) {
                        bestDistance = distance;
                        best = i;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Lay one column: the bed and what is under and over it, or the earthworks beside it.
     *
     * @param to Where the blocks go.
     * @param kind The road's kind.
     * @param x The column's x.
     * @param z The column's z.
     * @param bed The bed's height: where a walker stands.
     * @param distance How far the column is from the road's middle.
     * @param half Half the road's width.
     */
    private void layColumn(
            ChunkParts to, RoadKind kind, long x, long z, int bed, double distance, double half) {
        final long high = (long) bed + Roads.CUT_LIMIT + Roads.SLOPE + Roads.HEADROOM;
        final long low = (long) bed - Roads.FILL_LIMIT - Roads.SLOPE - 1;
        final long ground = ground(x, z, high, low);
        if (distance <= half) {
            final Block surface =
                    kind.edge() != null && distance > half - 1 ? kind.edge() : kind.surface();
            if (ground == Long.MAX_VALUE || ground > bed) {
                clear(to, x, z, bed, Math.min(ground, high + 1) - 1);
            }
            for (long y = bed; y < bed + Roads.HEADROOM; ++y) {
                if (solid(x, y, z)) {
                    to.add(x, y, z, World.AIR);
                }
            }
            final long bottom =
                    ground == Long.MIN_VALUE
                            ? bed - Roads.FILL_LIMIT
                            : Math.max(ground, bed - Roads.FILL_LIMIT);
            for (long y = bottom; y < bed - 1; ++y) {
                to.add(x, y, z, kind.fill());
            }
            to.add(x, bed - 1, z, surface);
            return;
        }
        final int out = (int) Math.ceil(distance - half);
        if (ground == Long.MIN_VALUE) {
            return;
        }
        if (ground == Long.MAX_VALUE || ground > bed + out) {
            // A cutting: cleared down to the slope, topped like the ground was
            final long top = Math.min(ground, high + 1);
            final Block cover = ground == Long.MAX_VALUE ? null : block(x, ground - 1, z);
            clear(to, x, z, bed + out, top - 1);
            if (cover != null && solid(x, bed + out - 1L, z)) {
                to.add(x, bed + out - 1L, z, cover);
            }
        } else if (ground < bed - out && ground >= bed - out - Roads.FILL_LIMIT) {
            // An embankment: filled up to the slope, topped like the ground was
            final Block cover = block(x, ground - 1, z);
            for (long y = ground; y < bed - out - 1; ++y) {
                to.add(x, y, z, kind.fill());
            }
            to.add(x, bed - out - 1L, z, cover);
        }
    }

    /**
     * Lay one column of a tunnel: the bore over the road's surface with its ceiling, or the wall
     * beside it, lined if the kind has a lining. Beyond the wall the rock is left alone.
     *
     * @param to Where the blocks go.
     * @param kind The road's kind.
     * @param route The road.
     * @param x The column's x.
     * @param z The column's z.
     * @param point The bed point the column belongs to.
     * @param distance How far the column is from the road's middle.
     * @param half Half the road's width.
     */
    private void layTunnel(
            ChunkParts to,
            RoadKind kind,
            Roads.Route route,
            long x,
            long z,
            int point,
            double distance,
            double half) {
        final int bed = route.beds()[point];
        final Block lining = kind.tunnel() == null ? null : kind.tunnel().lining();
        if (distance > half) {
            if (lining != null && distance <= half + 1) {
                for (long y = bed - 1L; y <= (long) bed + Roads.HEADROOM; ++y) {
                    to.add(x, y, z, lining);
                }
            }
            return;
        }
        final Light light = lightIn(kind, route, x, z, point);
        for (long y = bed; y < bed + Roads.HEADROOM; ++y) {
            if (light != null && y == light.y()) {
                to.add(x, y, z, light.block());
            } else if (solid(x, y, z)) {
                to.add(x, y, z, World.AIR);
            }
        }
        if (lining != null) {
            to.add(x, (long) bed + Roads.HEADROOM, z, lining);
        }
        final Block surface =
                kind.edge() != null && distance > half - 1 ? kind.edge() : kind.surface();
        to.add(x, bed - 1L, z, surface);
        // Over a cave, the floor stands on fill
        for (long y = bed - 2L; y >= bed - 1L - Roads.FILL_LIMIT && !solid(x, y, z); --y) {
            to.add(x, y, z, kind.fill());
        }
    }

    /**
     * A light hung on a tunnel's wall.
     *
     * @param y Its height.
     * @param block The light, facing the wall.
     */
    private record Light(long y, Block block) {}

    /**
     * The light that hangs in a column of a tunnel's bore, if one does: every so far along the
     * road, on alternate walls, in the bore column beside the wall.
     *
     * @param kind The road's kind.
     * @param route The road.
     * @param x The column's x.
     * @param z The column's z.
     * @param point The bed point the column belongs to.
     * @return The light, or null.
     */
    private Light lightIn(RoadKind kind, Roads.Route route, long x, long z, int point) {
        if (kind.tunnel() == null || kind.tunnel().light() == null) {
            return null;
        }
        final int spacing = kind.tunnel().lightSpacing();
        final int reach = (int) Math.ceil(kind.width() / 2.0) + 2;
        final int first = Math.floorDiv(point - reach, spacing) * spacing;
        for (int j = Math.max(spacing, first); j <= point + reach; j += spacing) {
            if (j >= route.xs().length - 1 || !route.tunnels()[j]) {
                continue;
            }
            final long[] cell = lightCell(kind, route, j);
            if (cell != null && cell[0] == x && cell[1] == z) {
                return new Light(
                        (long) route.beds()[j] + LIGHT_HEIGHT,
                        Template.turnBlock(kind.tunnel().light(), (int) cell[2]));
            }
        }
        return null;
    }

    /**
     * Where a tunnel's light for a bed point hangs: from the road's middle, straight toward the
     * wall on its side, the last column of the bore before the wall, if the wall there holds it.
     *
     * @param kind The road's kind.
     * @param route The road.
     * @param point The bed point.
     * @return The column's x and z and the quarter turns from north to face the wall, or null.
     */
    private long[] lightCell(RoadKind kind, Roads.Route route, int point) {
        final double half = kind.width() / 2.0;
        final double dx = route.xs()[point + 1] - route.xs()[point - 1];
        final double dz = route.zs()[point + 1] - route.zs()[point - 1];
        // Alternate walls: the left of the way the road runs, then the right
        final double side = (point / kind.tunnel().lightSpacing()) % 2 == 0 ? 1 : -1;
        final double nx = dz * side;
        final double nz = -dx * side;
        final int turns;
        final int stepX;
        final int stepZ;
        if (Math.abs(nx) >= Math.abs(nz)) {
            stepX = nx > 0 ? 1 : -1;
            stepZ = 0;
            turns = nx > 0 ? 1 : 3;
        } else {
            stepX = 0;
            stepZ = nz > 0 ? 1 : -1;
            turns = nz > 0 ? 2 : 0;
        }
        long x = Math.round(route.xs()[point]);
        long z = Math.round(route.zs()[point]);
        final double reach = half + Roads.SLOPE;
        for (int k = 0; k <= half + 1; ++k) {
            final long nextX = x + stepX;
            final long nextZ = z + stepZ;
            final int next = nearest(route, nextX, nextZ, reach);
            if (next < 0 || !route.tunnels()[next]) {
                return null;
            }
            final double out = Math.hypot(nextX - route.xs()[next], nextZ - route.zs()[next]);
            if (out > half) {
                final long y = (long) route.beds()[point] + LIGHT_HEIGHT;
                final boolean held =
                        kind.tunnel().lining() != null ? out <= half + 1 : solid(nextX, y, nextZ);
                return held ? new long[] {x, z, turns} : null;
            }
            x = nextX;
            z = nextZ;
        }
        return null;
    }

    /**
     * Lay one column of a bridge: its deck and railing, the air over it, and its pier if one stands
     * here, down to the ground.
     *
     * @param to Where the blocks go.
     * @param bridge What the bridge is made of.
     * @param x The column's x.
     * @param z The column's z.
     * @param bed The bed's height: where a walker stands.
     * @param distance How far the column is from the road's middle.
     * @param half Half the road's width.
     * @param point The bed point it belongs to.
     */
    private void layBridge(
            ChunkParts to,
            RoadKind.Bridge bridge,
            long x,
            long z,
            int bed,
            double distance,
            double half,
            int point) {
        clear(to, x, z, bed, (long) bed + Roads.HEADROOM - 1);
        to.add(x, bed - 1L, z, bridge.deck());
        if (bridge.railing() != null && distance > half - 1) {
            to.add(x, bed, z, bridge.railing());
        }
        if (point % PIER_SPACING != 0) {
            return;
        }
        for (long y = bed - 2L; y > bed - 2L - PIER_DEPTH && !solid(x, y, z); --y) {
            to.add(x, y, z, bridge.pier());
        }
    }

    /**
     * Clear the solid blocks in part of a column.
     *
     * @param to Where the blocks go.
     * @param x The column's x.
     * @param z The column's z.
     * @param low The lowest position.
     * @param high The highest position.
     */
    private void clear(ChunkParts to, long x, long z, long low, long high) {
        for (long y = low; y <= high; ++y) {
            if (solid(x, y, z)) {
                to.add(x, y, z, World.AIR);
            }
        }
    }

    /**
     * Find the top of the ground in a column: looking down, the first open position with solid
     * ground under it. Water is open.
     *
     * @param x The column's x.
     * @param z The column's z.
     * @param from The highest position to look at.
     * @param to The lowest position to look at.
     * @return The open position; {@link Long#MAX_VALUE} if the column is solid from the top, or
     *     {@link Long#MIN_VALUE} if it is open all the way.
     */
    private long ground(long x, long z, long from, long to) {
        for (long y = from; y >= to; --y) {
            if (solid(x, y, z)) {
                return y == from ? Long.MAX_VALUE : y + 1;
            }
        }
        return Long.MIN_VALUE;
    }

    /**
     * Whether a position holds solid ground, as the terrain and block rules make it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if solid: not air or a fluid.
     */
    private boolean solid(long x, long y, long z) {
        final Block here = block(x, y, z);
        return !World.AIR.equals(here) && !fluidBlocks.contains(here.getName());
    }

    /**
     * The block at a position, as the terrain and block rules make it.
     *
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return The block.
     */
    private Block block(long x, long y, long z) {
        final int mask = World.CHUNK_SIZE - 1;
        return base.apply(ChunkPos.containing(x, y, z))
                .getBlock((int) x & mask, (int) y & mask, (int) z & mask);
    }

    /**
     * Whether a position is inside any of some boxes.
     *
     * @param boxes The boxes.
     * @param x The x.
     * @param y The y.
     * @param z The z.
     * @return True if inside one.
     */
    private static boolean insideAny(List<Footprint> boxes, long x, long y, long z) {
        for (int i = 0; i < boxes.size(); ++i) {
            final Footprint box = boxes.get(i);
            if (x >= box.minX()
                    && x <= box.maxX()
                    && z >= box.minZ()
                    && z <= box.maxZ()
                    && y + Roads.HEADROOM >= box.minY()
                    && y - Roads.FILL_LIMIT <= box.maxY()) {
                return true;
            }
        }
        return false;
    }
}
