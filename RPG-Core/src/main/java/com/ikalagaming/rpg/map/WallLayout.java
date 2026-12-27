package com.ikalagaming.rpg.map;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Where a map's walls stand. Rooms that touch share one wall, which belongs to the room that comes
 * first in the file.
 *
 * @param edges The edge of every room and fence with walls, whole, even where they are shared.
 * @param walls The walls that stand, each once.
 * @param clashes Rooms that share a wall but name different kinds.
 */
public record WallLayout(
        @NonNull List<Wall> edges, @NonNull List<Wall> walls, @NonNull List<Clash> clashes) {

    /** How far from a wall's line an opening may be, for slanted walls that miss whole numbers. */
    private static final double NEAR = 10;

    /**
     * A straight piece of wall.
     *
     * @param from One end.
     * @param to The other end.
     * @param kind The ID of its kind of wall.
     * @param owner The ID of the room or fence it belongs to.
     */
    public record Wall(
            @NonNull Point from, @NonNull Point to, @NonNull String kind, @NonNull String owner) {

        /**
         * How long it is.
         *
         * @return The length.
         */
        public double length() {
            return from.distance(to);
        }

        /**
         * How far along it the closest place to a point is.
         *
         * @param point The point.
         * @return The distance from its first end, from 0 to its length.
         */
        public double along(@NonNull Point point) {
            final double length = length();
            final double along =
                    (((double) point.x() - from.x()) * ((double) to.x() - from.x())
                                    + ((double) point.y() - from.y())
                                            * ((double) to.y() - from.y()))
                            / length;
            return Math.clamp(along, 0, length);
        }

        /**
         * Whether a point is on its line, or as close as whole numbers allow.
         *
         * @param point The point.
         * @return True if it is.
         */
        public boolean isAt(@NonNull Point point) {
            final double part = along(point) / length();
            final double x = from.x() + part * ((double) to.x() - from.x());
            final double y = from.y() + part * ((double) to.y() - from.y());
            return Math.hypot(point.x() - x, point.y() - y) <= NEAR;
        }
    }

    /**
     * Two rooms that share a wall but name different kinds.
     *
     * @param room The later room, whose kind isn't used there.
     * @param kind The kind it names.
     * @param first The room or fence whose wall it is.
     * @param used The kind that is used.
     */
    public record Clash(
            @NonNull String room,
            @NonNull String kind,
            @NonNull String first,
            @NonNull String used) {}

    /** Makes the lists unchangeable. */
    public WallLayout {
        edges = List.copyOf(edges);
        walls = List.copyOf(walls);
        clashes = List.copyOf(clashes);
    }

    /**
     * Work out where the walls of a map stand.
     *
     * @param rooms Its rooms.
     * @param fences Its fences.
     * @return The walls.
     */
    public static WallLayout of(
            @NonNull Map<String, Room> rooms, @NonNull Map<String, Fence> fences) {
        final List<Wall> edges = new ArrayList<>();
        for (Room room : rooms.values()) {
            if (room.walls() != null) {
                for (int i = 0; i < room.shape().corners().size(); ++i) {
                    edges.add(
                            new Wall(
                                    room.shape().corner(i),
                                    room.shape().corner(i + 1),
                                    room.walls(),
                                    room.id()));
                }
            }
        }
        for (Fence fence : fences.values()) {
            for (int i = 0; i + 1 < fence.line().size(); ++i) {
                edges.add(
                        new Wall(
                                fence.line().get(i),
                                fence.line().get(i + 1),
                                fence.walls(),
                                fence.id()));
            }
        }
        final List<Wall> walls = new ArrayList<>();
        final List<Clash> clashes = new ArrayList<>();
        for (Wall edge : edges) {
            List<Wall> left = List.of(edge);
            for (Wall standing : List.copyOf(walls)) {
                final List<Wall> rest = new ArrayList<>();
                for (Wall piece : left) {
                    if (!cut(piece, standing, rest) || standing.kind().equals(edge.kind())) {
                        continue;
                    }
                    final Clash clash =
                            new Clash(edge.owner(), edge.kind(), standing.owner(), standing.kind());
                    if (!clashes.contains(clash)) {
                        clashes.add(clash);
                    }
                }
                left = rest;
            }
            walls.addAll(left);
        }
        return new WallLayout(edges, walls, clashes);
    }

    /**
     * Take the part of a wall away where another already stands.
     *
     * @param piece The wall.
     * @param standing The other.
     * @param rest Where to add what is left of it, up to two pieces.
     * @return True if part of it was taken away.
     */
    private static boolean cut(
            @NonNull Wall piece, @NonNull Wall standing, @NonNull List<Wall> rest) {
        final Point a = piece.from();
        final Point b = piece.to();
        if (Shape.cross(a, b, standing.from()) != 0 || Shape.cross(a, b, standing.to()) != 0) {
            rest.add(piece);
            return false;
        }
        final Point near = first(a, b, standing.from(), standing.to());
        final Point far = near.equals(standing.from()) ? standing.to() : standing.from();
        final Point from = first(a, b, a, near).equals(a) ? near : a;
        final Point to = first(a, b, b, far).equals(b) ? b : far;
        if (from.equals(to) || !first(a, b, from, to).equals(from)) {
            rest.add(piece);
            return false;
        }
        if (!from.equals(a)) {
            rest.add(new Wall(a, from, piece.kind(), piece.owner()));
        }
        if (!to.equals(b)) {
            rest.add(new Wall(to, b, piece.kind(), piece.owner()));
        }
        return true;
    }

    /**
     * Which of two points on a line comes first.
     *
     * @param from Where the line starts.
     * @param to Where it goes.
     * @param one A point on it.
     * @param other Another.
     * @return The one that comes first, or the first given if they are the same.
     */
    private static Point first(
            @NonNull Point from, @NonNull Point to, @NonNull Point one, @NonNull Point other) {
        final long step =
                ((long) other.x() - one.x()) * ((long) to.x() - from.x())
                        + ((long) other.y() - one.y()) * ((long) to.y() - from.y());
        return step >= 0 ? one : other;
    }

    /**
     * The edges a point is on, whole, which is more than one where rooms share a wall.
     *
     * @param point The point.
     * @return The edges.
     */
    public List<Wall> edgesAt(@NonNull Point point) {
        return Collections.unmodifiableList(
                edges.stream().filter(edge -> edge.isAt(point)).toList());
    }
}
