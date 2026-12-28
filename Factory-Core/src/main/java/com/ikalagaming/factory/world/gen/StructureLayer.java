package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Turns pieces and lanes into blocks: buildings with their foundations and cleared ground, paths,
 * lanes and squares. See {@link Structures}.
 */
final class StructureLayer {

    /** The most a town square cuts or fills a column to bring it to the square's height. */
    static final int SQUARE_SLACK = 8;

    /** How many rings of steps a town square may have around it, up or down to the ground. */
    static final int SQUARE_RINGS = 8;

    /** How far above and below a town square's height it looks for the ground. */
    static final int SQUARE_REACH = SQUARE_SLACK + SQUARE_RINGS;

    /** Fits structures to the ground. */
    private final StructureFitter fitter;

    /**
     * Set up for structures.
     *
     * @param fitter What fitted them, which finds the ground.
     */
    StructureLayer(@NonNull StructureFitter fitter) {
        this.fitter = fitter;
    }

    /**
     * Lay out one piece's or lane's blocks of a placement, which a cell or a road's stop holds.
     *
     * @param placement The placement.
     * @param part The piece's index, or a lane's index plus one, negated.
     * @return Its blocks in each chunk it reaches.
     */
    Map<ChunkPos, ChunkParts.Part> layout(@NonNull Structures.Placement placement, int part) {
        final ChunkParts out = new ChunkParts();
        if (part >= 0) {
            layPiece(placement.pieces().get(part), out);
        } else {
            layLane(placement, placement.lanes().get(-part - 1), out);
        }
        return out.build();
    }

    /**
     * Lay out one piece's blocks: its foundation, its template and the ground cleared above it.
     *
     * @param instance The piece.
     * @param out Where the blocks go.
     */
    private void layPiece(Structures.Instance instance, ChunkParts out) {
        final Template template = fitter.shape(instance);
        final Structure structure = instance.structure();
        final long top = instance.y() + template.sizeY();
        for (int tz = 0; tz < template.sizeZ(); ++tz) {
            for (int tx = 0; tx < template.sizeX(); ++tx) {
                final long wx = instance.x() + tx;
                final long wz = instance.z() + tz;
                final long here = instance.grounds()[tz * template.sizeX() + tx];
                if (structure.foundation() != null && !overOpen(structure, template, tx, tz)) {
                    for (long wy = here; wy < instance.y(); ++wy) {
                        out.add(wx, wy, wz, structure.foundation());
                    }
                }
                for (int ty = 0; ty < template.sizeY(); ++ty) {
                    final Block block = template.at(tx, ty, tz);
                    if (block != null) {
                        out.add(wx, instance.y() + ty, wz, block);
                    }
                }
                for (long wy = top; wy < here; ++wy) {
                    out.add(wx, wy, wz, World.AIR);
                }
            }
        }
    }

    /**
     * Whether a column of a raised building is open under its floor, between its posts.
     *
     * @param structure The structure.
     * @param template Its template.
     * @param x The column's x in the template.
     * @param z The column's z.
     * @return True if so.
     */
    private static boolean overOpen(Structure structure, Template template, int x, int z) {
        if (structure.building() == null || structure.building().raise() == 0) {
            return false;
        }
        final Block floor = template.at(x, structure.building().raise(), z);
        return template.at(x, 0, z) == null && floor != null && !World.AIR.equals(floor);
    }

    /**
     * Lay out a path or lane: through its points, over the top of the ground and around its
     * structure's pieces, replacing the ground's top block.
     *
     * @param placement Its structure's placement.
     * @param lane The lane.
     * @param out Where the blocks go.
     */
    private void layLane(Structures.Placement placement, Structures.Lane lane, ChunkParts out) {
        final List<Structures.Instance> pieces = placement.pieces();
        if (lane.round()) {
            laySquare(placement, lane, out);
            return;
        }
        if (lane.from() >= 0 ? layPath(placement, lane, out) : lane.works() != null) {
            if (lane.from() < 0) {
                paver(placement, lane, out).lay(lane);
            }
            return;
        }
        final Structures.Lane square = squareOf(placement);
        final int count = lane.xs().length + (lane.from() >= 0 ? 1 : 0);
        final long[] xs = new long[count];
        final long[] zs = new long[count];
        final long[] ys = new long[count];
        int n = 0;
        if (lane.from() >= 0) {
            final Structures.Instance piece = pieces.get(lane.from());
            final long[] door = fitter.door(piece);
            xs[0] = door[0];
            zs[0] = door[1];
            ys[0] = lane.ys()[0];
            n = 1;
        }
        System.arraycopy(lane.xs(), 0, xs, n, lane.xs().length);
        System.arraycopy(lane.zs(), 0, zs, n, lane.zs().length);
        System.arraycopy(lane.ys(), 0, ys, n, lane.ys().length);
        final Structures.Instance stop = lane.to() >= 0 ? pieces.get(lane.to()) : null;
        for (int i = 0; i + 1 < count || i == 0 && count == 1; ++i) {
            final int j = Math.min(i + 1, count - 1);
            final long dx = xs[j] - xs[i];
            final long dz = zs[j] - zs[i];
            final long steps = Math.max(Math.abs(dx), Math.abs(dz));
            final boolean alongX = Math.abs(dx) >= Math.abs(dz);
            // Each segment after the first starts where the last ended
            for (long step = i == 0 ? 0 : 1; step <= steps; ++step) {
                final double t = steps == 0 ? 0 : (double) step / steps;
                final long x = xs[i] + Math.round(dx * t);
                final long z = zs[i] + Math.round(dz * t);
                final long y = ys[i] + Math.round((ys[j] - ys[i]) * t);
                if (stop != null && inside(stop, x, z)) {
                    return;
                }
                for (int w = 0; w < lane.width(); ++w) {
                    final int side = w - (lane.width() - 1) / 2;
                    final long px = alongX ? x : x + side;
                    final long pz = alongX ? z + side : z;
                    if (insideAny(pieces, px, pz)
                            || square != null && squareColumn(placement, square, px, pz) != null) {
                        continue;
                    }
                    final long here = fitter.ground(px, pz, y + lane.slack(), y - lane.slack());
                    if (here != Structures.NO_GROUND && here != Structures.UNDER_WATER) {
                        out.add(px, here - 1, pz, lane.block());
                    }
                }
            }
        }
    }

    /**
     * A paver for one of a placement's lanes, which keeps off its pieces and square.
     *
     * @param placement The placement.
     * @param lane The lane.
     * @param out Where the blocks go.
     * @return The paver.
     */
    private LanePaver paver(Structures.Placement placement, Structures.Lane lane, ChunkParts out) {
        final Structures.Lane square = squareOf(placement);
        final Footprint in = lane.bounds();
        final Footprint all = placement.bounds();
        return new LanePaver(
                fitter::ground,
                (x, z) ->
                        x < Math.max(in.minX(), all.minX())
                                || x > Math.min(in.maxX(), all.maxX())
                                || z < Math.max(in.minZ(), all.minZ())
                                || z > Math.min(in.maxZ(), all.maxZ())
                                || insideAny(placement.pieces(), x, z)
                                || square != null && squareColumn(placement, square, x, z) != null,
                out::add);
    }

    /**
     * A placement's square.
     *
     * @param placement The placement.
     * @return The square, or null if it has none.
     */
    private static Structures.Lane squareOf(Structures.Placement placement) {
        return placement.lanes().isEmpty() || !placement.lanes().getFirst().round()
                ? null
                : placement.lanes().getFirst();
    }

    /**
     * Lay out a path from a piece's door by the shortest easy way to where it goes, or to the first
     * lane or square it meets.
     *
     * @param placement Its structure's placement.
     * @param lane The path.
     * @param out Where the blocks go.
     * @return False if there is no way, with nothing laid.
     */
    private boolean layPath(Structures.Placement placement, Structures.Lane lane, ChunkParts out) {
        final Structures.Instance piece = placement.pieces().get(lane.from());
        final Structures.Instance stop = lane.to() >= 0 ? placement.pieces().get(lane.to()) : null;
        final Structures.Lane square = squareOf(placement);
        final long[] end = {lane.xs()[0], lane.zs()[0], lane.ys()[0]};
        // Straight out of the front, which is south as saved, to the first column outside
        final long[] at = fitter.door(piece);
        final int front = (2 + piece.turns()) % Template.TURNS;
        while (inside(piece, at[0], at[1])) {
            at[0] += LanePaver.wayX(front);
            at[1] += LanePaver.wayZ(front);
        }
        final List<Structures.Lane> streets = new ArrayList<>();
        for (Structures.Lane other : placement.lanes()) {
            if (other.from() < 0 && !other.round() && other.bounds().overlaps(lane.bounds())) {
                streets.add(other);
            }
        }
        return paver(placement, lane, out)
                .layPath(
                        lane,
                        new LanePaver.Errand(
                                at[0],
                                at[1],
                                (long) piece.y() + piece.structure().ground(),
                                end,
                                lane.slack()),
                        (x, z) ->
                                x == end[0] && z == end[1]
                                        || stop != null && inside(stop, x, z)
                                        || square != null
                                                && squareColumn(placement, square, x, z) != null
                                        || LanePaver.onAny(streets, x, z));
    }

    /**
     * Lay out a town's square: flat at its height, cut or filled by up to {@link #SQUARE_SLACK},
     * with rings of steps around it up or down to the ground where the ground is higher or lower.
     * Columns under its pieces are left to them.
     *
     * @param placement Its structure's placement.
     * @param square The square.
     * @param out Where the blocks go.
     */
    private void laySquare(Structures.Placement placement, Structures.Lane square, ChunkParts out) {
        final int reach = square.width() / 2 + SQUARE_RINGS;
        for (long dz = -reach; dz <= reach; ++dz) {
            for (long dx = -reach; dx <= reach; ++dx) {
                final long px = square.xs()[0] + dx;
                final long pz = square.zs()[0] + dz;
                final SquareColumn column = squareColumn(placement, square, px, pz);
                if (column == null) {
                    continue;
                }
                // Fill up to the top, or clear down to it
                for (long at = column.ground(); at < column.top(); ++at) {
                    out.add(px, at, pz, square.block());
                }
                for (long at = column.top() + 1; at < column.ground(); ++at) {
                    out.add(px, at, pz, World.AIR);
                }
                out.add(px, column.top(), pz, column.block());
            }
        }
    }

    /**
     * What a town's square makes of one column.
     *
     * @param ground The ground's top before: the first open position.
     * @param top Where the square's or a step's top block goes.
     * @param block That block.
     */
    private record SquareColumn(long ground, long top, Block block) {}

    /**
     * What a town's square makes of a column: paved at its height on the square, a step in a ring
     * around it where the ground is higher or lower, or nothing.
     *
     * @param placement Its structure's placement.
     * @param square The square.
     * @param x The column's x.
     * @param z The column's z.
     * @return The column, or null where the square leaves it as it is.
     */
    private SquareColumn squareColumn(
            Structures.Placement placement, Structures.Lane square, long x, long z) {
        final long dx = x - square.xs()[0];
        final long dz = z - square.zs()[0];
        final int ring = (int) Math.max(Math.abs(dx), Math.abs(dz)) - square.width() / 2;
        if (ring > SQUARE_RINGS || insideAny(placement.pieces(), x, z)) {
            return null;
        }
        final long level = square.ys()[0];
        final long here = fitter.ground(x, z, level + square.slack(), level - square.slack());
        if (here == Structures.NO_GROUND || here == Structures.UNDER_WATER) {
            return null;
        }
        if (ring <= 0) {
            return Math.abs(here - level) > SQUARE_SLACK
                    ? null
                    : new SquareColumn(here, level - 1, square.block());
        }
        // A step a block nearer the ground for each ring out, rising toward the square where
        // the ground is lower and away from it where it is higher
        final long plaza = level - 1;
        final long ground = here - 1;
        final boolean down = ground < plaza;
        final long top = down ? plaza - ring : plaza + ring;
        if (ground == plaza || (down ? ground >= top : ground <= top)) {
            return null;
        }
        final Block steps = placement.structure().village().squareSteps();
        if (steps == null) {
            return new SquareColumn(here, top, square.block());
        }
        // Which side of the square the column is on: north, east, south or west
        final int side = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 1 : 3) : (dz > 0 ? 2 : 0);
        final int rise = down ? (side + 2) % Template.TURNS : side;
        return new SquareColumn(here, top, rise == 0 ? steps : Template.turnBlock(steps, rise));
    }

    /**
     * Whether a column is inside a piece.
     *
     * @param piece The piece.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside.
     */
    private static boolean inside(Structures.Instance piece, long x, long z) {
        return piece.bounds().contains(x, z);
    }

    /**
     * Whether a column is inside any piece.
     *
     * @param pieces The pieces.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside one.
     */
    private static boolean insideAny(List<Structures.Instance> pieces, long x, long z) {
        for (Structures.Instance piece : pieces) {
            if (inside(piece, x, z)) {
                return true;
            }
        }
        return false;
    }
}
