package com.ikalagaming.rpg.client.scene;

import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.content.WallKind;
import com.ikalagaming.rpg.look.CeilingLook;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.look.WallLook;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Room;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.map.WallLayout;

import lombok.NonNull;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Works out what the rooms, fences and ground of a map look like from how they are laid out. */
public final class RoomShapes {

    /** How much of a wall stays when the rest is out of the way, in meters. */
    public static final float STUB = 0.35f;

    /** Walls up to this high never get in the way, in meters. */
    private static final float LOW = 1.2f;

    /** How thick floors and ceilings are, in meters. */
    private static final float SLAB = 0.15f;

    /** How deep the ground goes at its edges, in meters. */
    private static final float DEEP = 0.4f;

    /** How far under a floor ground is that reaches into its room, in meters. */
    private static final float UNDER = 0.02f;

    /** How far a board along the foot of a wall sticks out, in meters. */
    private static final float TRIM = 0.02f;

    /** Half of how wide a beam is, and how far it hangs down, in meters. */
    private static final float BEAM = 0.1f;

    /** The paint of whatever has no look. There is none by this name, so it is drawn plainly. */
    private static final String PLAIN = "";

    private final Definitions definitions;
    private final Looks looks;
    private final GameMap map;
    private final Predicate<String> isKnown;
    private final WallLayout layout;

    /** What never gets in the way. */
    private final SortedMap<String, Shapes> fixed = new TreeMap<>();

    private final List<Piece> pieces = new ArrayList<>();

    private RoomShapes(
            Definitions definitions, Looks looks, GameMap map, Predicate<String> isKnown) {
        this.definitions = definitions;
        this.looks = looks;
        this.map = map;
        this.isKnown = isKnown;
        layout = WallLayout.of(map.rooms(), map.fences());
    }

    /**
     * Build what someone knows of a map.
     *
     * @param definitions What everything is.
     * @param looks How it looks.
     * @param map The map.
     * @param isKnown Whether they know a room, by its ID.
     * @return Everything but the things.
     */
    public static List<Piece> of(
            @NonNull Definitions definitions,
            @NonNull Looks looks,
            @NonNull GameMap map,
            @NonNull Predicate<String> isKnown) {
        final RoomShapes shapes = new RoomShapes(definitions, looks, map, isKnown);
        shapes.ground();
        map.rooms().values().stream().filter(room -> isKnown.test(room.id())).forEach(shapes::room);
        shapes.layout.walls().stream().filter(shapes::isKnown).forEach(shapes::wall);
        shapes.pieces.add(new Piece(shapes.fixed, null, null));
        return List.copyOf(shapes.pieces);
    }

    /**
     * Turn a length in files into meters.
     *
     * @param length The length, in thousandths.
     * @return The same in meters.
     */
    public static double meters(int length) {
        return length / (double) Units.THOUSAND;
    }

    private static Vector3f at(@NonNull Point point, float y) {
        return new Vector3f((float) meters(point.x()), y, (float) meters(point.y()));
    }

    private static Shapes in(@NonNull Map<String, Shapes> all, @NonNull String paint) {
        return all.computeIfAbsent(paint, key -> new Shapes());
    }

    /** A wall that rooms share is known with any of them, and fences are outside. */
    private boolean isKnown(@NonNull WallLayout.Wall wall) {
        final Point middle =
                new Point(
                        Math.floorDiv(wall.from().x() + wall.to().x(), 2),
                        Math.floorDiv(wall.from().y() + wall.to().y(), 2));
        return !map.rooms().containsKey(wall.owner())
                || isKnown.test(wall.owner())
                || layout.edgesAt(middle).stream().anyMatch(edge -> isKnown.test(edge.owner()));
    }

    private void ground() {
        map.ground()
                .forEach(
                        (cell, ground) -> {
                            final Shapes shapes =
                                    in(
                                            fixed,
                                            looks.terrain().getOrDefault(ground.terrain(), PLAIN));
                            final float x = cell.x();
                            final float z = cell.y();
                            final float top = top(cell, ground);
                            final Vector3f[] corners = {
                                new Vector3f(x, top, z + 1),
                                new Vector3f(x + 1, top, z + 1),
                                new Vector3f(x + 1, top, z),
                                new Vector3f(x, top, z)
                            };
                            shapes.level(corners[0], corners[1], corners[2], true);
                            shapes.level(corners[0], corners[2], corners[3], true);
                            edge(shapes, corners[0], corners[1], new Cell(cell.x(), cell.y() + 1));
                            edge(shapes, corners[1], corners[2], new Cell(cell.x() + 1, cell.y()));
                            edge(shapes, corners[2], corners[3], new Cell(cell.x(), cell.y() - 1));
                            edge(shapes, corners[3], corners[0], new Cell(cell.x() - 1, cell.y()));
                        });
    }

    private float top(@NonNull Cell cell, @NonNull Ground ground) {
        final Point middle =
                new Point(
                        cell.x() * Units.THOUSAND + Units.THOUSAND / 2,
                        cell.y() * Units.THOUSAND + Units.THOUSAND / 2);
        return map.roomAt(middle).isPresent() ? -UNDER : (float) meters(ground.height()) - fine();
    }

    /** Ground lies a little lower than floors, as cells can reach under the edge of one. */
    private static float fine() {
        return UNDER / 4;
    }

    /** Close the side of a cell, down to the next one if that is lower. */
    private void edge(
            @NonNull Shapes shapes,
            @NonNull Vector3f left,
            @NonNull Vector3f right,
            @NonNull Cell next) {
        final Ground beside = map.ground().get(next);
        final float low = beside == null ? -DEEP : top(next, beside);
        if (low < left.y) {
            shapes.quad(
                    new Vector3f(left.x, low, left.z),
                    new Vector3f(right.x, low, right.z),
                    right,
                    left,
                    0,
                    -low);
        }
    }

    private void room(@NonNull Room room) {
        if (room.floor() != null) {
            slab(
                    in(fixed, looks.terrain().getOrDefault(room.floor(), PLAIN)),
                    room.shape(),
                    -SLAB,
                    0);
        }
        if (room.ceiling() != null) {
            final CeilingLook look = looks.ceilings().get(room.ceiling());
            final WallKind kind =
                    room.walls() == null ? null : definitions.walls().get(room.walls());
            if (kind == null) {
                return;
            }
            final SortedMap<String, Shapes> shapes = new TreeMap<>();
            final float height = (float) meters(kind.height());
            slab(
                    in(shapes, look == null ? PLAIN : look.paint()),
                    room.shape(),
                    height,
                    height + SLAB);
            if (look != null && look.beams() != null) {
                beams(in(shapes, look.beams()), room.shape(), height, (float) look.every());
            }
            pieces.add(new Piece(shapes, null, (double) height));
        }
    }

    /** A level piece in the shape of a room, with its edges. */
    private static void slab(@NonNull Shapes shapes, @NonNull Shape shape, float low, float high) {
        for (Point[] part : triangles(shape)) {
            shapes.level(at(part[0], high), at(part[1], high), at(part[2], high), true);
            shapes.level(at(part[0], low), at(part[1], low), at(part[2], low), false);
        }
        final boolean isClockwise = area(shape) > 0;
        for (int i = 0; i < shape.corners().size(); ++i) {
            final Point a = isClockwise ? shape.corner(i + 1) : shape.corner(i);
            final Point b = isClockwise ? shape.corner(i) : shape.corner(i + 1);
            shapes.quad(at(a, low), at(b, low), at(b, high), at(a, high), 0, 0);
        }
    }

    /** Twice how big a shape is, more than 0 if its corners go clockwise as seen from above. */
    private static long area(@NonNull Shape shape) {
        long sum = 0;
        for (int i = 0; i < shape.corners().size(); ++i) {
            final Point a = shape.corner(i);
            final Point b = shape.corner(i + 1);
            sum += (long) a.x() * b.y() - (long) b.x() * a.y();
        }
        return sum;
    }

    /**
     * Cut a shape into triangles, by cutting off one corner after another.
     *
     * @param shape The shape.
     * @return The corners of each triangle.
     */
    static List<Point[]> triangles(@NonNull Shape shape) {
        final List<Point> left = new ArrayList<>(shape.corners());
        final long way = Long.signum(area(shape));
        final List<Point[]> out = new ArrayList<>();
        int i = 0;
        int tries = 0;
        while (left.size() > 3 && tries < left.size()) {
            final Point a = left.get((i + left.size() - 1) % left.size());
            final Point b = left.get(i % left.size());
            final Point c = left.get((i + 1) % left.size());
            final Shape ear = new Shape(List.of(a, b, c));
            final boolean isEar =
                    Long.signum(turn(a, b, c)) == way
                            && left.stream()
                                    .filter(p -> !p.equals(a) && !p.equals(b) && !p.equals(c))
                                    .noneMatch(ear::contains);
            if (isEar) {
                out.add(new Point[] {a, b, c});
                left.remove(i % left.size());
                tries = 0;
            } else {
                tries += 1;
                i += 1;
            }
            i %= left.size();
        }
        out.add(new Point[] {left.get(0), left.get(1), left.get(2)});
        return out;
    }

    private static long turn(@NonNull Point a, @NonNull Point b, @NonNull Point c) {
        return ((long) b.x() - a.x()) * ((long) c.y() - a.y())
                - ((long) b.y() - a.y()) * ((long) c.x() - a.x());
    }

    /** Beams across the shorter side of a room, as long as the room lets them be. */
    private static void beams(
            @NonNull Shapes shapes, @NonNull Shape shape, float height, float every) {
        final Vector3f least = at(shape.least(), 0);
        final Vector3f most = at(shape.most(), 0);
        final boolean isAlongZ = most.x - least.x >= most.z - least.z;
        final float from = isAlongZ ? least.x : least.z;
        final float to = isAlongZ ? most.x : most.z;
        final int count = Math.max(1, Math.round((to - from) / every) - 1);
        final Vector3f along = isAlongZ ? new Vector3f(0, 0, 1) : new Vector3f(1, 0, 0);
        for (int i = 1; i <= count; ++i) {
            final float line = from + (to - from) * i / (count + 1);
            final List<Float> one = crossings(shape, line - BEAM, isAlongZ);
            final List<Float> other = crossings(shape, line + BEAM, isAlongZ);
            if (one.size() != other.size()) {
                // The room's outline turns within the beam
                continue;
            }
            final Vector3f start =
                    isAlongZ ? new Vector3f(line, height, 0) : new Vector3f(0, height, line);
            for (int j = 0; j + 1 < one.size(); j += 2) {
                final float begin = Math.max(one.get(j), other.get(j));
                final float end = Math.min(one.get(j + 1), other.get(j + 1));
                if (end > begin) {
                    shapes.box(start, along, begin, end, -2 * BEAM, 0, BEAM, shapes);
                }
            }
        }
    }

    /** Where a line parallel to an axis crosses the outline of a shape, in order. */
    private static List<Float> crossings(@NonNull Shape shape, float line, boolean isAlongZ) {
        final List<Float> out = new ArrayList<>();
        for (int i = 0; i < shape.corners().size(); ++i) {
            final Vector3f a = at(shape.corner(i), 0);
            final Vector3f b = at(shape.corner(i + 1), 0);
            final float a0 = isAlongZ ? a.x : a.z;
            final float b0 = isAlongZ ? b.x : b.z;
            final float a1 = isAlongZ ? a.z : a.x;
            final float b1 = isAlongZ ? b.z : b.x;
            if (a0 > line != b0 > line) {
                out.add(a1 + (b1 - a1) * (line - a0) / (b0 - a0));
            }
        }
        out.sort(null);
        return out;
    }

    /** An opening in a wall, in meters along it and up from the floor. */
    private record Gap(float from, float to, float low, float high) {}

    private void wall(@NonNull WallLayout.Wall wall) {
        final WallKind kind = definitions.walls().get(wall.kind());
        final WallLook given = looks.walls().get(wall.kind());
        final WallLook look = given == null ? new WallLook(PLAIN, PLAIN, null, 0) : given;
        final float height = (float) meters(kind.height());
        final float half = (float) meters(kind.thick()) / 2;
        final float length = (float) wall.length() / Units.THOUSAND;
        final Vector3f start = at(wall.from(), 0);
        final Vector3f along = at(wall.to(), 0).sub(start).normalize();
        final float before = -reach(wall, wall.from(), half);
        final float after = length + reach(wall, wall.to(), half);
        final List<Gap> gaps = gaps(wall, height);

        final TreeSet<Float> ends = new TreeSet<>(List.of(before, after));
        gaps.forEach(gap -> ends.addAll(List.of(gap.from(), gap.to())));
        final boolean isLow = height <= LOW;
        final SortedMap<String, Shapes> upper = new TreeMap<>();
        Float from = null;
        for (float to : ends) {
            if (from != null) {
                float low = 0;
                final float middle = (from + to) / 2;
                for (Gap gap : gaps) {
                    if (gap.from() < middle && middle < gap.to()) {
                        part(look, upper, isLow, start, along, from, to, low, gap.low(), half);
                        low = gap.high();
                    }
                }
                part(look, upper, isLow, start, along, from, to, low, height, half);
            }
            from = to;
        }
        if (!upper.isEmpty()) {
            pieces.add(new Piece(upper, wall, null));
        }
    }

    /** Add a solid part of a wall, cut in two at the height that always stays. */
    private void part(
            @NonNull WallLook look,
            @NonNull Map<String, Shapes> upper,
            boolean isLow,
            @NonNull Vector3f start,
            @NonNull Vector3f along,
            float from,
            float to,
            float low,
            float high,
            float half) {
        if (high <= low) {
            return;
        }
        final float cut = isLow ? high : Math.min(high, STUB);
        if (cut > low) {
            in(fixed, look.paint())
                    .box(start, along, from, to, low, cut, half, in(fixed, look.cut()));
            if (look.trim() != null && low == 0) {
                final Shapes trim = in(fixed, look.trim());
                final float top = Math.min(cut, (float) look.trimHeight());
                trim.box(start, along, from, to, 0, top, half + TRIM, trim);
            }
        }
        if (high > Math.max(low, cut)) {
            in(upper, look.paint())
                    .box(
                            start,
                            along,
                            from,
                            to,
                            Math.max(low, cut),
                            high,
                            half,
                            in(upper, look.cut()));
        }
    }

    /**
     * The openings in a wall, lowest first. They come from the map rather than from what is known,
     * so that a door that was broken leaves its hole.
     */
    private List<Gap> gaps(@NonNull WallLayout.Wall wall, float height) {
        final List<Gap> out = new ArrayList<>();
        for (MapThing thing : map.things().values()) {
            final Size size = definitions.blueprints().get(thing.blueprint()).size();
            final Point at = thing.place().at();
            if (at == null || !size.isOpening() || !wall.isAt(at)) {
                continue;
            }
            final float middle = (float) (wall.along(at) / Units.THOUSAND);
            final float half = (float) meters(size.width()) / 2;
            final float low = (float) meters(size.up());
            out.add(
                    new Gap(
                            middle - half,
                            middle + half,
                            low,
                            Math.min(height, low + (float) meters(size.height()))));
        }
        out.sort((a, b) -> Float.compare(a.low(), b.low()));
        return out;
    }

    /** How far a wall goes past its end to fill the corner with the ones it meets there. */
    private float reach(@NonNull WallLayout.Wall wall, @NonNull Point end, float half) {
        final Point other = wall.from().equals(end) ? wall.to() : wall.from();
        float most = 0;
        for (WallLayout.Wall next : layout.walls()) {
            if (next.equals(wall) || !next.from().equals(end) && !next.to().equals(end)) {
                continue;
            }
            final Point far = next.from().equals(end) ? next.to() : next.from();
            final Vector3f in = at(end, 0).sub(at(other, 0)).normalize();
            final Vector3f out = at(far, 0).sub(at(end, 0)).normalize();
            final double angle = Math.acos(Math.clamp(in.dot(out), -1, 1));
            most = Math.max(most, (float) Math.min(half, half * Math.tan(angle / 2)));
        }
        return most;
    }
}
