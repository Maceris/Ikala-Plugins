package com.ikalagaming.rpg.server.space;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.WallKind;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.WallLayout;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * A map's walls and the openings in them, which never move.
 *
 * @param map The map.
 * @param pieces The walls.
 */
public record Walls(@NonNull GameMap map, @NonNull List<Piece> pieces) {

    /**
     * An opening in a wall.
     *
     * @param id Its ID on the map.
     * @param at Its middle.
     * @param along How far along the wall its middle is.
     * @param size How big it is.
     */
    public record Opening(
            @NonNull String id, @NonNull Point at, double along, @NonNull Size size) {}

    /**
     * A straight wall.
     *
     * @param line Where it stands.
     * @param kind What kind it is.
     * @param openings The openings in it, in order along it.
     */
    public record Piece(
            @NonNull WallLayout.Wall line,
            @NonNull WallKind kind,
            @NonNull List<Opening> openings) {

        /**
         * A step along the wall.
         *
         * @param length How long.
         * @return How far across and down that is.
         */
        double[] step(double length) {
            final double whole = line.length();
            return new double[] {
                (line.to().x() - (double) line.from().x()) / whole * length,
                (line.to().y() - (double) line.from().y()) / whole * length
            };
        }

        /**
         * Places on both sides of an opening.
         *
         * @param opening The opening.
         * @param distance How far from the wall.
         * @return The places.
         */
        List<Point> sides(@NonNull Opening opening, double distance) {
            final double[] step = step(kind.thick() / 2.0 + distance);
            final Point at = opening.at();
            return List.of(
                    Solid.rounded(at.x() - step[1], at.y() + step[0]),
                    Solid.rounded(at.x() + step[1], at.y() - step[0]));
        }
    }

    /**
     * Work out where a map's walls are.
     *
     * @param packs The packs.
     * @param map The map.
     * @return The walls.
     */
    public static Walls of(@NonNull LoadedPacks packs, @NonNull GameMap map) {
        final List<Piece> pieces = new ArrayList<>();
        for (WallLayout.Wall wall : WallLayout.of(map.rooms(), map.fences()).walls()) {
            final List<Opening> openings = new ArrayList<>();
            for (MapThing thing : map.things().values()) {
                final Size size = packs.blueprint(thing.blueprint()).size();
                if (size.isOpening() && wall.isAt(thing.place().at())) {
                    openings.add(
                            new Opening(
                                    thing.id(),
                                    thing.place().at(),
                                    wall.along(thing.place().at()),
                                    size));
                }
            }
            openings.sort((one, other) -> Double.compare(one.along(), other.along()));
            pieces.add(new Piece(wall, packs.definitions().walls().get(wall.kind()), openings));
        }
        return new Walls(map, List.copyOf(pieces));
    }

    /**
     * The wall an opening is in.
     *
     * @param id The opening's ID on the map.
     * @return The wall. Where walls meet at the opening, the first.
     * @throws IllegalArgumentException If there is no such opening.
     */
    public Piece around(@NonNull String id) {
        for (Piece piece : pieces) {
            if (piece.openings().stream().anyMatch(opening -> opening.id().equals(id))) {
                return piece;
            }
        }
        throw new IllegalArgumentException("There is no opening " + id + " on " + map.id());
    }

    /**
     * An opening.
     *
     * @param id Its ID on the map.
     * @return The opening.
     */
    public Opening opening(@NonNull String id) {
        return around(id).openings().stream()
                .filter(opening -> opening.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    /**
     * What an opening takes up in its wall.
     *
     * @param id The opening's ID on the map.
     * @return What it takes up.
     */
    public Solid solid(@NonNull String id) {
        final Piece piece = around(id);
        final Opening opening = opening(id);
        final double[] half = piece.step(opening.size().width() / 2.0);
        return Solid.box(
                opening.at().x(), opening.at().y(), half[0], half[1], piece.kind().thick() / 2.0);
    }

    /**
     * What the walls take up, without the openings that can be walked through.
     *
     * @param isWay Whether an opening can be.
     * @return What is in the way.
     */
    List<Solid> solids(@NonNull Predicate<Opening> isWay) {
        final List<Solid> out = new ArrayList<>();
        for (Piece piece : pieces) {
            double from = 0;
            for (Opening opening : piece.openings()) {
                if (isWay.test(opening)) {
                    add(out, piece, from, opening.along() - opening.size().width() / 2.0);
                    from = opening.along() + opening.size().width() / 2.0;
                }
            }
            add(out, piece, from, piece.line().length());
        }
        return out;
    }

    /**
     * Add part of a wall.
     *
     * @param out Where to add it.
     * @param piece The wall.
     * @param from How far along it the part starts.
     * @param to How far along it ends.
     */
    private static void add(
            @NonNull List<Solid> out, @NonNull Piece piece, double from, double to) {
        if (to - from < 1) {
            return;
        }
        final double[] middle = piece.step((from + to) / 2);
        final double[] half = piece.step((to - from) / 2);
        out.add(
                Solid.box(
                        piece.line().from().x() + middle[0],
                        piece.line().from().y() + middle[1],
                        half[0],
                        half[1],
                        piece.kind().thick() / 2.0));
    }
}
