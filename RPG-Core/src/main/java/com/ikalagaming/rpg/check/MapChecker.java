package com.ikalagaming.rpg.check;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.content.WallKind;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Room;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.map.WallLayout;
import com.ikalagaming.rpg.map.WallLayout.Wall;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Checks that what is on a map fits: openings in their walls, things on the floor, and so on. */
final class MapChecker {

    /** Anything this low can be stood on, such as a rug or ash, in thousandths of a meter. */
    private static final int FLAT = 50;

    /** How far apart the places are where an area is checked for a floor. */
    private static final int SAMPLE = 250;

    /** The most places checked across an area. */
    private static final int MOST_SAMPLES = 64;

    /** What the map can be built of. */
    private final LoadedPacks packs;

    /** The map. */
    private final GameMap map;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** Where its walls stand. */
    private final WallLayout layout;

    /** The map as it starts, which works out where things on others are. */
    private final GameState state;

    /**
     * Something that takes up room.
     *
     * @param thing The thing.
     * @param size How big it is.
     * @param at Where it is.
     * @param covers The floor it covers.
     * @param bottom How high its underside is.
     */
    private record Solid(
            @NonNull MapThing thing,
            @NonNull Size size,
            @NonNull Position at,
            @NonNull Footprint covers,
            int bottom) {
        int top() {
            return bottom + size.height();
        }

        boolean overlaps(@NonNull Solid other) {
            return bottom < other.top() && other.bottom < top() && covers.overlaps(other.covers);
        }
    }

    /**
     * A piece of wall without the openings one can walk through.
     *
     * @param owner The room or fence it belongs to.
     * @param covers The floor it covers.
     * @param bottom How high the floor is there.
     * @param top How high it goes.
     */
    private record Barrier(@NonNull String owner, @NonNull Footprint covers, int bottom, int top) {}

    MapChecker(@NonNull LoadedPacks packs, @NonNull GameMap map, @NonNull Problems problems) {
        this.packs = packs;
        this.map = map;
        this.problems = problems;
        layout = WallLayout.of(map.rooms(), map.fences());
        state = new GameState(packs);
        state.open(map.id());
    }

    /** Check everything. */
    void check() {
        for (WallLayout.Clash clash : layout.clashes()) {
            problems.add(
                    map.file(),
                    (map.rooms().containsKey(clash.room()) ? "rooms." : "fences.") + clash.room(),
                    ProblemKind.WALLS_DIFFER,
                    clash.first(),
                    clash.used(),
                    clash.kind());
        }
        map.areas().forEach(this::checkArea);
        final List<MapThing> openings =
                map.things().values().stream().filter(this::isOpening).toList();
        openings.forEach(this::checkOpening);
        for (int i = 0; i < openings.size(); ++i) {
            for (int j = 0; j < i; ++j) {
                checkOpenings(openings.get(i), openings.get(j));
            }
        }
        checkThings(openings);
    }

    private Size size(@NonNull MapThing thing) {
        return packs.blueprint(thing.blueprint()).size();
    }

    private boolean isOpening(@NonNull MapThing thing) {
        return size(thing).isOpening();
    }

    private WallKind kind(@NonNull Wall wall) {
        return packs.definitions().walls().get(wall.kind());
    }

    /**
     * Check that an area has a floor.
     *
     * @param id The area.
     * @param shape Where it is.
     */
    private void checkArea(@NonNull String id, @NonNull Shape shape) {
        final Room room = map.rooms().get(id);
        if (room != null && room.floor() != null) {
            return;
        }
        final String field = (room == null ? "areas." : "rooms.") + id;
        final Point least = shape.least();
        final Point most = shape.most();
        final int stepX = step(most.x() - least.x());
        final int stepY = step(most.y() - least.y());
        boolean floor = false;
        Point without = null;
        for (int y = least.y() + stepY / 2; y < most.y(); y += stepY) {
            for (int x = least.x() + stepX / 2; x < most.x(); x += stepX) {
                final Point point = new Point(x, y);
                if (shape.contains(point)) {
                    if (map.hasFloor(point)) {
                        floor = true;
                    } else if (without == null) {
                        without = point;
                    }
                }
            }
        }
        if (!floor) {
            problems.add(map.file(), field, ProblemKind.AREA_NO_FLOOR);
        } else if (without != null) {
            problems.add(map.file(), field, ProblemKind.AREA_PAST_FLOOR, without);
        }
    }

    /**
     * How far apart to look for a floor.
     *
     * @param length How long the area is.
     * @return The distance, at least 1.
     */
    private static int step(int length) {
        return Math.max(1, Math.max(Math.min(SAMPLE, length / 4), length / MOST_SAMPLES));
    }

    /**
     * Check that an opening fits its wall.
     *
     * @param opening The opening.
     */
    private void checkOpening(@NonNull MapThing opening) {
        final String field = "in_walls." + opening.id();
        final Point at = opening.place().at();
        final Size size = size(opening);
        final List<Wall> edges = layout.edgesAt(at);
        if (edges.isEmpty()) {
            problems.add(map.file(), field, ProblemKind.OPENING_OFF_WALL, at);
            return;
        }
        // Where rooms share a wall it has to fit both, or it would end behind another wall
        for (Wall edge : edges) {
            final double along = edge.along(at);
            if (Math.min(along, edge.length() - along) < size.width() / 2.0) {
                problems.add(
                        map.file(),
                        field,
                        ProblemKind.OPENING_TOO_WIDE,
                        Units.text(size.width()),
                        edge.owner());
                break;
            }
        }
        final int wall = kind(edges.getFirst()).height();
        if (size.up() + size.height() > wall) {
            problems.add(
                    map.file(),
                    field,
                    ProblemKind.OPENING_TOO_HIGH,
                    Units.text(size.up() + size.height()),
                    Units.text(wall));
        }
    }

    /**
     * Check that two openings aren't in one place.
     *
     * @param one An opening.
     * @param other Another.
     */
    private void checkOpenings(@NonNull MapThing one, @NonNull MapThing other) {
        final Size first = size(one);
        final Size second = size(other);
        if (first.up() >= second.up() + second.height()
                || second.up() >= first.up() + first.height()) {
            return;
        }
        for (Wall edge : layout.edgesAt(one.place().at())) {
            if (edge.isAt(other.place().at())
                    && Math.abs(edge.along(one.place().at()) - edge.along(other.place().at()))
                            < (first.width() + second.width()) / 2.0) {
                problems.add(
                        map.file(),
                        "in_walls." + one.id(),
                        ProblemKind.OPENINGS_OVERLAP,
                        other.id());
                return;
            }
        }
    }

    /**
     * Check that things stand where there is room for them.
     *
     * @param openings The map's openings.
     */
    private void checkThings(@NonNull List<MapThing> openings) {
        final List<Barrier> barriers =
                layout.walls().stream().flatMap(wall -> barriers(wall, openings).stream()).toList();
        final List<Solid> solids = new ArrayList<>();
        for (MapThing thing : map.things().values()) {
            final Relation relation = thing.place().relation();
            if (isOpening(thing) || relation != null && relation != Relation.ON) {
                continue;
            }
            final Position at =
                    state.whereIs(state.find(new ThingId(map.id(), thing.id())).orElseThrow());
            final Size size = size(thing);
            final Solid solid =
                    new Solid(
                            thing,
                            size,
                            at,
                            Footprint.of(size, at.at(), at.turn()),
                            map.floorHeight(at.at()) + at.up());
            final String field = "things." + thing.id();
            if (relation == null) {
                checkStanding(field, solid, barriers);
            } else {
                final MapThing holder = map.things().get(thing.place().holder());
                if (!Footprint.of(size(holder), Point.ZERO, 0).contains(thing.place().at())) {
                    problems.add(map.file(), field, ProblemKind.THING_HANGS_OFF, holder.id());
                }
            }
            if (size.height() > FLAT) {
                solids.stream()
                        .filter(solid::overlaps)
                        .forEach(
                                other ->
                                        problems.add(
                                                map.file(),
                                                field,
                                                ProblemKind.THINGS_OVERLAP,
                                                at.at(),
                                                other.thing().id()));
                solids.add(solid);
            }
        }
    }

    /**
     * Check that a thing on the map itself has a floor, and isn't in a wall or the ceiling.
     *
     * @param field Its field, for messages.
     * @param solid The thing.
     * @param barriers The walls.
     */
    private void checkStanding(
            @NonNull String field, @NonNull Solid solid, @NonNull List<Barrier> barriers) {
        final Point at = solid.at().at();
        if (!map.hasFloor(at)) {
            problems.add(map.file(), field, ProblemKind.THING_NO_FLOOR, at);
        }
        for (Barrier barrier : barriers) {
            if (solid.bottom() < barrier.top()
                    && barrier.bottom() < solid.top()
                    && solid.covers().overlaps(barrier.covers())) {
                problems.add(map.file(), field, ProblemKind.THING_IN_WALL, at, barrier.owner());
                break;
            }
        }
        final Optional<Room> room = map.roomAt(at);
        if (room.isPresent() && room.get().ceiling() != null && room.get().walls() != null) {
            final int ceiling = packs.definitions().walls().get(room.get().walls()).height();
            if (solid.top() > ceiling) {
                problems.add(
                        map.file(),
                        field,
                        ProblemKind.THING_IN_CEILING,
                        Units.text(solid.top()),
                        Units.text(ceiling));
            }
        }
    }

    /**
     * The parts of a wall that are in the way, which leaves out its doors.
     *
     * @param wall The wall.
     * @param openings The map's openings.
     * @return The parts.
     */
    private List<Barrier> barriers(@NonNull Wall wall, @NonNull List<MapThing> openings) {
        final WallKind kind = kind(wall);
        final double length = wall.length();
        final List<double[]> gaps = new ArrayList<>();
        for (MapThing opening : openings) {
            final Size size = size(opening);
            if (size.up() == 0 && wall.isAt(opening.place().at())) {
                final double along = wall.along(opening.place().at());
                gaps.add(new double[] {along - size.width() / 2.0, along + size.width() / 2.0});
            }
        }
        gaps.sort(Comparator.comparingDouble(gap -> gap[0]));
        // Past both ends by half its thickness, which fills the corners
        gaps.add(new double[] {length + kind.thick() / 2.0, 0});
        final double stepX = (wall.to().x() - wall.from().x()) / length;
        final double stepY = (wall.to().y() - wall.from().y()) / length;
        final int floor =
                map.floorHeight(
                        new Point(
                                (int) (((long) wall.from().x() + wall.to().x()) / 2),
                                (int) (((long) wall.from().y() + wall.to().y()) / 2)));
        final List<Barrier> out = new ArrayList<>();
        double from = -kind.thick() / 2.0;
        for (double[] gap : gaps) {
            if (gap[0] > from) {
                out.add(
                        new Barrier(
                                wall.owner(),
                                Footprint.wall(
                                        wall.from().x() + stepX * from,
                                        wall.from().y() + stepY * from,
                                        wall.from().x() + stepX * gap[0],
                                        wall.from().y() + stepY * gap[0],
                                        kind.thick()),
                                floor,
                                floor + kind.height()));
            }
            from = Math.max(from, gap[1]);
        }
        return out;
    }
}
