package com.ikalagaming.rpg.server.space;

import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Room;
import com.ikalagaming.rpg.map.Shape;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Where a creature of some size can walk on a map: on the floor, past what is in the way. */
public final class Space {

    /**
     * How much closer than its size a creature may come to things when working out a path, since
     * places are whole numbers. It lets a creature through a gap exactly as wide as it is.
     */
    static final double SLACK = 2;

    /** The same while walking it, so rounding on the way never stops anyone. */
    static final double WALKING_SLACK = 5;

    /** How far inside the edge of a floor to turn, so rounding never leads off it. */
    private static final int INSET = 5;

    /** Parts of a line shorter than this don't need a floor, which is only ever rounding. */
    private static final double HAIR = 3;

    /** How far apart places are when looking for a free one. */
    private static final int SPACING = 250;

    /** The most places to look at for a free one. */
    private static final int MOST_PLACES = 4000;

    /** The walls. */
    private final Walls walls;

    /** What is in the way. */
    private final List<Solid> solids;

    /** The openings that can be walked through. */
    private final Predicate<Walls.Opening> isWay;

    /** The ground by cell, or null where there is none. */
    private final Function<Cell, Ground> ground;

    /** The highest step that can be taken. */
    private final int climb;

    /** How big the creature is, from its middle. */
    private final int radius;

    /**
     * Where a creature can walk.
     *
     * @param walls The map's walls.
     * @param things What stands in the way besides walls, without the creature itself.
     * @param isWay Whether the creature can walk through an opening.
     * @param ground The ground by cell, or null where there is none.
     * @param climb The highest step it can take.
     * @param radius How big it is, from its middle.
     */
    public Space(
            @NonNull Walls walls,
            @NonNull List<Solid> things,
            @NonNull Predicate<Walls.Opening> isWay,
            @NonNull Function<Cell, Ground> ground,
            int climb,
            int radius) {
        this.walls = walls;
        this.isWay = isWay;
        this.ground = ground;
        this.climb = climb;
        this.radius = radius;
        solids = new ArrayList<>(walls.solids(isWay));
        solids.addAll(things);
    }

    /**
     * How high the floor is somewhere.
     *
     * @param point The place.
     * @return The height, or null if there is no floor.
     */
    private Integer floor(@NonNull Point point) {
        if (walls.map().roomAt(point).isPresent()) {
            return 0;
        }
        final Ground cell = ground.apply(Cell.at(point));
        return cell == null ? null : cell.height();
    }

    /**
     * Whether the creature can stand somewhere.
     *
     * @param point The place.
     * @return True if it can.
     */
    public boolean isFree(@NonNull Point point) {
        return isClear(point, point, SLACK);
    }

    /**
     * Whether the creature can go a little further on a path it worked out, with everything where
     * it is now.
     *
     * @param from Where it is.
     * @param to Where it goes.
     * @return True if it can.
     */
    public boolean canStep(@NonNull Point from, @NonNull Point to) {
        return isClear(from, to, WALKING_SLACK);
    }

    /**
     * Whether the creature can walk in a straight line. If it is already too close to something, it
     * can still walk away from that.
     *
     * @param from Where it starts.
     * @param to Where it goes.
     * @param slack How much closer than its size it may come to things.
     * @return True if it can.
     */
    boolean isClear(@NonNull Point from, @NonNull Point to, double slack) {
        final double least = radius - slack;
        for (Solid solid : solids) {
            if (solid.roughDistance(from, to) >= least || solid.distance(from, to) >= least) {
                continue;
            }
            final double start = solid.distance(from);
            if (from.equals(to) || start >= least || solid.distance(to) <= start) {
                return false;
            }
        }
        return hasFloor(from, to);
    }

    /**
     * Whether there is a floor all along a line, without steps too high to take.
     *
     * @param from Where the line starts.
     * @param to Where it ends.
     * @return True if there is.
     */
    private boolean hasFloor(@NonNull Point from, @NonNull Point to) {
        Integer height = floor(from);
        if (height == null || floor(to) == null) {
            return false;
        }
        if (from.equals(to)) {
            return true;
        }
        final double length = from.distance(to);
        final List<Double> crossings = crossings(from, to);
        double before = 0;
        for (double crossing : crossings) {
            if ((crossing - before) * length > HAIR) {
                final double middle = (before + crossing) / 2;
                final Integer next =
                        floor(
                                Solid.rounded(
                                        from.x() + middle * ((double) to.x() - from.x()),
                                        from.y() + middle * ((double) to.y() - from.y())));
                if (next == null || Math.abs(next - height) > climb) {
                    return false;
                }
                height = next;
                before = crossing;
            }
        }
        return Math.abs(floor(to) - height) <= climb;
    }

    /**
     * Where a line crosses the edges of floors, between which the floor can't change.
     *
     * @param from Where the line starts.
     * @param to Where it ends.
     * @return How far along it each is, from 0 to 1, in order, ending with 1.
     */
    private List<Double> crossings(@NonNull Point from, @NonNull Point to) {
        final double alongX = (double) to.x() - from.x();
        final double alongY = (double) to.y() - from.y();
        final List<Double> out = new ArrayList<>();
        out.add(1.0);
        if (!walls.map().ground().isEmpty()) {
            addLines(out, from.x(), alongX);
            addLines(out, from.y(), alongY);
        }
        for (Room room : walls.map().rooms().values()) {
            if (room.floor() == null) {
                continue;
            }
            for (int i = 0; i < room.shape().corners().size(); ++i) {
                final Point a = room.shape().corner(i);
                final Point b = room.shape().corner(i + 1);
                final double edgeX = (double) b.x() - a.x();
                final double edgeY = (double) b.y() - a.y();
                final double across = alongX * edgeY - alongY * edgeX;
                if (across != 0) {
                    final double part =
                            ((a.x() - (double) from.x()) * edgeY
                                            - (a.y() - (double) from.y()) * edgeX)
                                    / across;
                    if (part > 0 && part < 1) {
                        out.add(part);
                    }
                }
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * Add where a line crosses the edges of cells in one direction.
     *
     * @param out Where to add them.
     * @param from Where the line starts.
     * @param along How far it goes.
     */
    private static void addLines(@NonNull List<Double> out, int from, double along) {
        if (along == 0) {
            return;
        }
        final double to = from + along;
        final int least = Math.floorDiv((int) Math.min(from, to), Units.THOUSAND) + 1;
        final int most = Math.floorDiv((int) Math.max(from, to), Units.THOUSAND);
        for (int line = least; line <= most; ++line) {
            final double part = (line * (double) Units.THOUSAND - from) / along;
            if (part > 0 && part < 1) {
                out.add(part);
            }
        }
    }

    /**
     * The places where a shortest path can turn: around what is in the way, through openings, and
     * around the corners of floors.
     *
     * @return The places the creature can stand at.
     */
    List<Point> turns() {
        final Set<Point> out = new LinkedHashSet<>();
        for (Solid solid : solids) {
            out.addAll(solid.around(radius + 1.0));
        }
        for (Walls.Piece piece : walls.pieces()) {
            for (Walls.Opening opening : piece.openings()) {
                if (isWay.test(opening)) {
                    out.add(opening.at());
                    out.addAll(piece.sides(opening, radius + 1.0));
                }
            }
        }
        for (Room room : walls.map().rooms().values()) {
            if (room.floor() != null) {
                room.shape().corners().forEach(corner -> addInset(out, corner));
            }
        }
        for (Cell cell : walls.map().ground().keySet()) {
            for (int x = 0; x < 2; ++x) {
                for (int y = 0; y < 2; ++y) {
                    if (isGroundCorner(cell.x() + x, cell.y() + y)) {
                        addInset(
                                out,
                                new Point(
                                        (cell.x() + x) * Units.THOUSAND,
                                        (cell.y() + y) * Units.THOUSAND));
                    }
                }
            }
        }
        out.removeIf(point -> !isFree(point));
        return List.copyOf(out);
    }

    /**
     * Whether the ground isn't the same all around a corner of a cell.
     *
     * @param x The corner, across, in meters.
     * @param y The corner, down, in meters.
     * @return True if it differs.
     */
    private boolean isGroundCorner(int x, int y) {
        final Integer first = height(x, y);
        return !Objects.equals(first, height(x - 1, y))
                || !Objects.equals(first, height(x, y - 1))
                || !Objects.equals(first, height(x - 1, y - 1));
    }

    /**
     * How high the ground of a cell is.
     *
     * @param x Its left edge, in meters.
     * @param y Its top edge, in meters.
     * @return The height, or null if there is no ground.
     */
    private Integer height(int x, int y) {
        final Ground cell = ground.apply(new Cell(x, y));
        return cell == null ? null : cell.height();
    }

    /**
     * Add the places a hair away from a corner, since which side of it has a floor depends.
     *
     * @param out Where to add them.
     * @param corner The corner.
     */
    private static void addInset(@NonNull Set<Point> out, @NonNull Point corner) {
        for (int x = -INSET; x <= INSET; x += 2 * INSET) {
            for (int y = -INSET; y <= INSET; y += 2 * INSET) {
                out.add(corner.plus(new Point(x, y)));
            }
        }
    }

    /**
     * Free places in an area.
     *
     * @param area The area.
     * @param near Where to look first.
     * @param most How many to find.
     * @return The places, the closest first.
     */
    public List<Point> freeIn(@NonNull Shape area, @NonNull Point near, int most) {
        final Point least = area.least();
        final Point last = area.most();
        final List<Point> places = new ArrayList<>();
        places.add(near);
        final long across = ((long) last.x() - least.x()) / SPACING + 1;
        final long down = ((long) last.y() - least.y()) / SPACING + 1;
        // Further apart in huge areas
        final int skip = (int) Math.ceil(Math.sqrt((double) across * down / MOST_PLACES));
        final int spacing = SPACING * Math.max(1, skip);
        for (int x = least.x() + spacing / 2; x <= last.x(); x += spacing) {
            for (int y = least.y() + spacing / 2; y <= last.y(); y += spacing) {
                places.add(new Point(x, y));
            }
        }
        places.sort(
                Comparator.<Point>comparingDouble(near::distance)
                        .thenComparingInt(Point::x)
                        .thenComparingInt(Point::y));
        return places.stream()
                .filter(place -> area.contains(place) && isFree(place))
                .limit(most)
                .toList();
    }
}
