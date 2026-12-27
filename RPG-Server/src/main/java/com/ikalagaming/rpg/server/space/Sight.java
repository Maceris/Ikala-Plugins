package com.ikalagaming.rpg.server.space;

import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.WallLayout;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * What can be seen from where. Walls block it, unless one looks over them or through an opening.
 * Furniture doesn't yet.
 */
public final class Sight {

    /** How far past the end of a wall still counts as the wall, so corners don't leak. */
    private static final double HAIR = 1;

    /** The walls. */
    private final Walls walls;

    /** Whether an opening can be looked through. */
    private final Predicate<Walls.Opening> isSeeThrough;

    /**
     * What can be seen on a map.
     *
     * @param walls The map's walls.
     * @param isSeeThrough Whether an opening can be looked through.
     */
    public Sight(@NonNull Walls walls, @NonNull Predicate<Walls.Opening> isSeeThrough) {
        this.walls = walls;
        this.isSeeThrough = isSeeThrough;
    }

    /**
     * A place with how high it is.
     *
     * @param at The place.
     * @param height How high, in thousandths of a meter.
     */
    public record Spot(@NonNull Point at, int height) {}

    /**
     * Whether there is a clear line from one place to another.
     *
     * @param eye Where someone looks from.
     * @param spot What they look at.
     * @return True if they see it.
     */
    public boolean isClear(@NonNull Spot eye, @NonNull Spot spot) {
        for (Walls.Piece piece : walls.pieces()) {
            if (blocks(piece, eye, spot)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a wall is in between.
     *
     * @param piece The wall.
     * @param eye Where someone looks from.
     * @param spot What they look at.
     * @return True if it is.
     */
    private boolean blocks(@NonNull Walls.Piece piece, @NonNull Spot eye, @NonNull Spot spot) {
        final WallLayout.Wall line = piece.line();
        final double length = line.length();
        final double wallX = (line.to().x() - (double) line.from().x()) / length;
        final double wallY = (line.to().y() - (double) line.from().y()) / length;
        final double lookX = (double) spot.at().x() - eye.at().x();
        final double lookY = (double) spot.at().y() - eye.at().y();
        final double across = lookX * wallY - lookY * wallX;
        if (across == 0) {
            return false;
        }
        final double toX = (double) line.from().x() - eye.at().x();
        final double toY = (double) line.from().y() - eye.at().y();
        final double part = (toX * wallY - toY * wallX) / across;
        final double along = (toX * lookY - toY * lookX) / across;
        if (part <= 0 || part >= 1 || along < -HAIR || along > length + HAIR) {
            return false;
        }
        final double height = eye.height() + part * ((double) spot.height() - eye.height());
        if (height >= piece.kind().height()) {
            return false;
        }
        for (Walls.Opening opening : piece.openings()) {
            final Size size = opening.size();
            if (Math.abs(along - opening.along()) <= size.width() / 2.0
                    && height >= size.up()
                    && height <= size.up() + size.height()
                    && isSeeThrough.test(opening)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether any of a thing can be seen.
     *
     * @param eye Where someone looks from.
     * @param spots Places on it.
     * @return True if they see one.
     */
    public boolean seesAny(@NonNull Spot eye, @NonNull List<Spot> spots) {
        return spots.stream().anyMatch(spot -> isClear(eye, spot));
    }

    /**
     * Places on a thing to look for: its middle and around its edge, at its top.
     *
     * @param size How big it is. Not an opening.
     * @param at Its middle.
     * @param bottom How high it starts.
     * @param turn How far it is turned.
     * @return The places.
     */
    public static List<Spot> spots(@NonNull Size size, @NonNull Point at, int bottom, int turn) {
        final int top = bottom + size.height();
        final List<Spot> out = new ArrayList<>();
        out.add(new Spot(at, top));
        if (size.isRound()) {
            for (int part = 0; part < 8; ++part) {
                out.add(new Spot(at.plus(new Point(size.radius(), 0).turned(part * 45_000)), top));
            }
        } else {
            for (int x = -1; x <= 1; x += 2) {
                for (int y = -1; y <= 1; y += 2) {
                    out.add(
                            new Spot(
                                    at.plus(
                                            new Point(x * size.width() / 2, y * size.depth() / 2)
                                                    .turned(turn)),
                                    top));
                }
            }
        }
        return out;
    }

    /**
     * Places on both sides of an opening to look for, since the opening itself is inside its wall.
     *
     * @param id Its ID on the map.
     * @return The places.
     */
    public List<Spot> openingSpots(@NonNull String id) {
        final Walls.Opening opening = walls.opening(id);
        final int middle = opening.size().up() + opening.size().height() / 2;
        return walls.around(id).sides(opening, 1).stream()
                .map(side -> new Spot(side, middle))
                .toList();
    }
}
