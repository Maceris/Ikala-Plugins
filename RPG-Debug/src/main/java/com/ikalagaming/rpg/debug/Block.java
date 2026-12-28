package com.ikalagaming.rpg.debug;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.map.WallLayout;
import com.ikalagaming.rpg.map.WallLayout.Wall;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A box in the plain drawing of a map, in meters. Across on the map is x, down on it is z, and y is
 * up.
 *
 * @param paint What it is.
 * @param middle Its middle.
 * @param half How far it goes from there along its own axes.
 * @param turn How far it is turned, in degrees clockwise from above.
 */
record Block(@NonNull Paint paint, @NonNull Vector3d middle, @NonNull Vector3d half, double turn) {

    /** What a block is, which decides its color. */
    enum Paint {
        /** Floors and ground. */
        FLOOR(0.42f, 0.36f, 0.28f),
        /** What is left standing of walls. */
        WALL(0.30f, 0.27f, 0.25f),
        /** Doors and windows. */
        OPENING(0.55f, 0.30f, 0.12f),
        /** Things that stand on the floor. */
        THING(0.38f, 0.22f, 0.11f),
        /** Things on other things. */
        SMALL(0.72f, 0.62f, 0.36f),
        /** Creatures. */
        CREATURE(0.22f, 0.42f, 0.20f),
        /** Whoever speaks. */
        SPEAKER(0.20f, 0.30f, 0.60f);

        /** Its color, in linear light. */
        final float red;

        final float green;
        final float blue;

        Paint(float red, float green, float blue) {
            this.red = red;
            this.green = green;
            this.blue = blue;
        }
    }

    /** How high walls are drawn, in meters, so that they don't hide anything. */
    private static final double WALL_HEIGHT = 0.4;

    /** How thick floors are drawn, in meters. */
    private static final double FLOOR = 0.1;

    /** How thick an opening is drawn if it is in no wall, in meters. */
    private static final double LOOSE = 0.1;

    /** How high creatures hold what they have, in meters. */
    private static final double HAND = 1;

    /** The smallest a block is, from its middle, in meters, so that it can be seen. */
    private static final double LEAST = 0.02;

    /**
     * The parts of a map that never move.
     *
     * @param packs The packs.
     * @param map The map.
     * @return The floors and walls.
     */
    static List<Block> of(@NonNull LoadedPacks packs, @NonNull GameMap map) {
        final List<Block> out = new ArrayList<>();
        floors(map, out);
        final WallLayout layout = WallLayout.of(map.rooms(), map.fences());
        for (Wall wall : layout.walls()) {
            final double thick = meters(packs.definitions().walls().get(wall.kind()).thick());
            double from = 0;
            for (double[] gap : doors(packs, map, wall)) {
                wall(wall, from, gap[0], thick, out);
                from = Math.max(from, gap[1]);
            }
            wall(wall, from, wall.length(), thick, out);
        }
        return out;
    }

    /**
     * The floor, one row of cells after the other.
     *
     * @param map The map.
     * @param out Where to add it.
     */
    private static void floors(@NonNull GameMap map, @NonNull List<Block> out) {
        int left = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        int top = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        final List<Point> ends = new ArrayList<>();
        for (Shape shape : map.areas().values()) {
            ends.add(shape.least());
            ends.add(shape.most());
        }
        for (Cell cell : map.ground().keySet()) {
            ends.add(new Point(cell.x() * Units.THOUSAND, cell.y() * Units.THOUSAND));
        }
        for (Point end : ends) {
            left = Math.min(left, Math.floorDiv(end.x(), Units.THOUSAND));
            right = Math.max(right, Math.floorDiv(end.x(), Units.THOUSAND));
            top = Math.min(top, Math.floorDiv(end.y(), Units.THOUSAND));
            bottom = Math.max(bottom, Math.floorDiv(end.y(), Units.THOUSAND));
        }
        for (int y = top; y <= bottom; ++y) {
            int start = left;
            for (int x = left; x <= right + 1; ++x) {
                final Integer height = x > right ? null : height(map, x, y);
                final Integer before = start > right ? null : height(map, start, y);
                if (x > start && (height == null || !height.equals(before))) {
                    if (before != null) {
                        final double up = meters(before);
                        out.add(
                                new Block(
                                        Paint.FLOOR,
                                        new Vector3d((start + x) / 2.0, up - FLOOR / 2, y + 0.5),
                                        new Vector3d((x - start) / 2.0, FLOOR / 2, 0.5),
                                        0));
                    }
                    start = x;
                }
            }
        }
    }

    private static Integer height(@NonNull GameMap map, int x, int y) {
        final Point middle =
                new Point(
                        x * Units.THOUSAND + Units.THOUSAND / 2,
                        y * Units.THOUSAND + Units.THOUSAND / 2);
        return map.hasFloor(middle) ? map.floorHeight(middle) : null;
    }

    /**
     * Where a wall has a door, so that nothing is drawn there.
     *
     * @param packs The packs.
     * @param map The map.
     * @param wall The wall.
     * @return How far along the wall each starts and ends, in order.
     */
    private static List<double[]> doors(
            @NonNull LoadedPacks packs, @NonNull GameMap map, @NonNull Wall wall) {
        return map.things().values().stream()
                .filter(thing -> packs.blueprint(thing.blueprint()).size() != null)
                .filter(thing -> packs.blueprint(thing.blueprint()).size().isOpening())
                .filter(thing -> packs.blueprint(thing.blueprint()).size().up() == 0)
                .filter(thing -> wall.isAt(thing.place().at()))
                .map(
                        thing -> {
                            final double at = wall.along(thing.place().at());
                            final double half =
                                    packs.blueprint(thing.blueprint()).size().width() / 2.0;
                            return new double[] {at - half, at + half};
                        })
                .sorted(Comparator.comparingDouble(gap -> gap[0]))
                .toList();
    }

    private static void wall(
            @NonNull Wall wall, double from, double to, double thick, @NonNull List<Block> out) {
        if (to <= from) {
            return;
        }
        final double part = (from + to) / 2 / wall.length();
        out.add(
                new Block(
                        Paint.WALL,
                        new Vector3d(
                                meters(wall.from().x() + part * (wall.to().x() - wall.from().x())),
                                WALL_HEIGHT / 2,
                                meters(wall.from().y() + part * (wall.to().y() - wall.from().y()))),
                        new Vector3d(meters(to - from) / 2, WALL_HEIGHT / 2, thick / 2),
                        turn(wall)));
    }

    private static double turn(@NonNull Wall wall) {
        return Math.toDegrees(
                Math.atan2(wall.to().y() - wall.from().y(), wall.to().x() - wall.from().x()));
    }

    /**
     * Everything someone knows of, wherever it is.
     *
     * @param packs The packs.
     * @param map The map.
     * @param world What they know.
     * @return The things. What is inside others is there as well, so that it can be marked.
     */
    static Map<ThingId, Block> of(
            @NonNull LoadedPacks packs, @NonNull GameMap map, @NonNull KnownWorld world) {
        final WallLayout layout = WallLayout.of(map.rooms(), map.fences());
        final Map<ThingId, Block> out = new LinkedHashMap<>();
        for (ThingId id : world.known()) {
            final ThingView view = world.view(id);
            final Blueprint kind = packs.blueprint(view.blueprint());
            if (kind.size() != null) {
                out.put(id, thing(packs, map, layout, world, view, kind.size()));
            }
        }
        return out;
    }

    private static Block thing(
            @NonNull LoadedPacks packs,
            @NonNull GameMap map,
            @NonNull WallLayout layout,
            @NonNull KnownWorld world,
            @NonNull ThingView view,
            @NonNull Size size) {
        final Point at = view.at().at();
        double turn = view.at().turn() / (double) Units.THOUSAND;
        double depth = meters(size.isRound() ? size.radius() * 2 : size.depth());
        final double width = meters(size.isRound() ? size.radius() * 2 : size.width());
        double up = meters(map.floorHeight(at)) + meters(view.at().up());
        if (size.isOpening()) {
            up += meters(size.up());
            depth = LOOSE;
            final List<Wall> walls = layout.edgesAt(at);
            if (!walls.isEmpty()) {
                turn = turn(walls.getFirst());
                depth = meters(packs.definitions().walls().get(walls.getFirst().kind()).thick());
            }
        }
        final ThingView holder = view.holder() == null ? null : world.view(view.holder());
        if (holder != null && holder.at().equals(view.at())) {
            // It was put there by what someone said, and nobody worked out where on it
            final Size below = packs.blueprint(holder.blueprint()).size();
            if (view.relation() == Relation.HELD_BY) {
                up += HAND;
            } else if (view.relation() == Relation.ON && below != null) {
                up += meters(below.height());
            }
        }
        final double height = meters(size.height());
        return new Block(
                paint(packs, world, view, size),
                new Vector3d(meters(at.x()), up + height / 2, meters(at.y())),
                new Vector3d(
                        Math.max(width / 2, LEAST),
                        Math.max(height / 2, LEAST),
                        Math.max(depth / 2, LEAST)),
                turn);
    }

    private static Paint paint(
            @NonNull LoadedPacks packs,
            @NonNull KnownWorld world,
            @NonNull ThingView view,
            @NonNull Size size) {
        if (view.id().equals(world.self())) {
            return Paint.SPEAKER;
        }
        if (packs.blueprint(view.blueprint()).has(Relation.HELD_BY.getHolderTag())) {
            return Paint.CREATURE;
        }
        if (size.isOpening()) {
            return Paint.OPENING;
        }
        return view.holder() == null ? Paint.THING : Paint.SMALL;
    }

    private static double meters(double thousandths) {
        return thousandths / Units.THOUSAND;
    }
}
