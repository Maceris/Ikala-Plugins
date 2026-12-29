package com.ikalagaming.rpg.client.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.WallKind;
import com.ikalagaming.rpg.look.CeilingLook;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.look.WallLook;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.map.Place;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Room;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.pack.PackFile;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;

/** Tests building rooms. */
class RoomShapesTest {

    private static final float NEAR = 1e-3f;
    private static final String FLOOR = "floor";
    private static final String PLASTER = "plaster";
    private static final String CUT = "cut";
    private static final String BEAM = "beam";

    private static <T> SortedMap<String, T> only(String id, T value) {
        return new TreeMap<>(Map.of(id, value));
    }

    private static Blueprint opening(String id, int width, int height, int up) {
        return new Blueprint(
                id,
                null,
                false,
                null,
                new TreeSet<>(),
                new Size(width, 0, 0, height, up),
                false,
                List.of(),
                new TreeMap<>());
    }

    private static final Definitions DEFINITIONS =
            new Definitions(
                    Definitions.NONE.tags(),
                    Definitions.NONE.materials(),
                    Definitions.NONE.states(),
                    Definitions.NONE.terrain(),
                    Definitions.NONE.ceilings(),
                    only("wall", new WallKind("wall", null, 2600, 200)),
                    new TreeMap<>(
                            Map.of(
                                    "door", opening("door", 1200, 2100, 0),
                                    "window", opening("window", 1000, 1000, 900))),
                    null);

    private static final Looks LOOKS =
            new Looks(
                    new TreeMap<>(),
                    only("boards", FLOOR),
                    new TreeMap<>(),
                    only("wall", new WallLook(PLASTER, CUT, null, 0)),
                    only("beams", new CeilingLook(FLOOR, BEAM, 2)),
                    new TreeMap<>());

    private static Room room(String id, int... corners) {
        final List<Point> points = new java.util.ArrayList<>();
        for (int i = 0; i < corners.length; i += 2) {
            points.add(new Point(corners[i] * 1000, corners[i + 1] * 1000));
        }
        return new Room(id, new Shape(points), "boards", "wall", "beams");
    }

    private static MapThing in(String id, int x, int y) {
        return new MapThing(id, id, new Place(new Point(x, y), 0, 0, null, null), List.of());
    }

    private static GameMap map(Map<Cell, Ground> ground, List<MapThing> things, Room... rooms) {
        final Map<String, Room> all = new java.util.LinkedHashMap<>();
        for (Room room : rooms) {
            all.put(room.id(), room);
        }
        final Map<String, MapThing> named = new java.util.LinkedHashMap<>();
        things.forEach(thing -> named.put(thing.id(), thing));
        return new GameMap(
                "map",
                new PackFile("pack", Path.of("map"), "map"),
                all,
                Map.of(),
                new TreeMap<>(ground),
                Map.of(),
                named,
                Map.of(),
                Map.of());
    }

    /** How big all triangles that face a way are together, checking they are sound. */
    private static double area(List<Piece> pieces, String paint, Vector3f way) {
        double sum = 0;
        for (Piece piece : pieces) {
            final Shapes shapes = piece.shapes().get(paint);
            if (shapes == null) {
                continue;
            }
            final float[] corners = shapes.corners();
            final int[] indices = shapes.indices();
            for (int i = 0; i < indices.length; i += 3) {
                final Vector3f a = corner(corners, indices[i], 0);
                final Vector3f turn =
                        corner(corners, indices[i + 1], 0)
                                .sub(a)
                                .cross(corner(corners, indices[i + 2], 0).sub(a));
                final Vector3f normal = corner(corners, indices[i], 3);
                assertEquals(1, normal.length(), NEAR);
                assertTrue(turn.dot(normal) >= 0, "A triangle faces away from its normal");
                if (normal.dot(way) > 0.99f) {
                    sum += turn.length() / 2;
                }
            }
        }
        return sum;
    }

    private static Vector3f corner(float[] corners, int index, int offset) {
        final int at = index * Shapes.CORNER + offset;
        return new Vector3f(corners[at], corners[at + 1], corners[at + 2]);
    }

    private static List<Piece> build(GameMap map) {
        return RoomShapes.of(DEFINITIONS, LOOKS, map, room -> true);
    }

    @Test
    void floorsFillAnyShape() {
        final Vector3f up = new Vector3f(0, 1, 0);
        // An L, once each way round. The ceiling has a top as well
        assertEquals(
                2 * 12,
                area(
                        build(
                                map(
                                        Map.of(),
                                        List.of(),
                                        room("l", 0, 0, 4, 0, 4, 2, 2, 2, 2, 4, 0, 4))),
                        FLOOR,
                        up),
                NEAR);
        assertEquals(
                2 * 12,
                area(
                        build(
                                map(
                                        Map.of(),
                                        List.of(),
                                        room("l", 0, 4, 2, 4, 2, 2, 4, 2, 4, 0, 0, 0))),
                        FLOOR,
                        up),
                NEAR);
    }

    @Test
    void wallsHaveHolesForOpenings() {
        final Room room = room("room", 0, 0, 6, 0, 6, 4, 0, 4);
        final Vector3f north = new Vector3f(0, 0, -1);
        final double whole = area(build(map(Map.of(), List.of(), room)), PLASTER, north);
        final GameMap holes =
                map(Map.of(), List.of(in("door", 2000, 4000), in("window", 4500, 4000)), room);
        assertEquals(whole - 1.2 * 2.1 - 1.0 * 1.0, area(build(holes), PLASTER, north), NEAR);
    }

    @Test
    void wallsMeetAtCorners() {
        final List<Piece> pieces =
                build(map(Map.of(), List.of(), room("room", 0, 0, 6, 0, 6, 4, 0, 4)));
        float least = 0;
        for (Piece piece : pieces) {
            final Shapes walls = piece.shapes().get(PLASTER);
            for (int i = 0; walls != null && i < walls.corners().length; i += Shapes.CORNER) {
                least = Math.min(least, walls.corners()[i]);
            }
        }
        assertEquals(-0.1f, least, NEAR);
    }

    @Test
    void onlyKnownRoomsAreBuilt() {
        final GameMap map =
                map(
                        Map.of(),
                        List.of(),
                        room("first", 0, 0, 4, 0, 4, 4, 0, 4),
                        room("second", 4, 0, 6, 0, 6, 4, 4, 4));
        final Vector3f up = new Vector3f(0, 1, 0);
        final List<Piece> second =
                RoomShapes.of(DEFINITIONS, LOOKS, map, room -> "second".equals(room));
        assertEquals(2 * 8, area(second, FLOOR, up), NEAR);
        // The wall between them belongs to the first, but closes the second as well
        assertEquals(4, second.stream().filter(piece -> piece.wall() != null).count());
        assertTrue(
                RoomShapes.of(DEFINITIONS, LOOKS, map, room -> false).stream()
                        .allMatch(piece -> piece.shapes().isEmpty()));
    }

    @Test
    void groundClosesItsSteps() {
        final GameMap map =
                map(
                        Map.of(
                                new Cell(0, 0), new Ground("boards", 0),
                                new Cell(1, 0), new Ground("boards", 500)),
                        List.of());
        // The step faces west, and so does the edge of the first cell
        assertEquals(0.5 + 0.395, area(build(map), FLOOR, new Vector3f(-1, 0, 0)), NEAR);
    }

    @Test
    void onlyWhatIsInTheWayHides() {
        final List<Piece> pieces =
                build(map(Map.of(), List.of(), room("room", 0, 0, 6, 0, 6, 4, 0, 4)));
        final Vector3d focus = new Vector3d(3, 0.9, 2);
        final Vector3d south = new Vector3d(3, 8, 12);
        final List<Piece> hidden =
                pieces.stream().filter(piece -> piece.isInTheWay(south, focus)).toList();
        assertEquals(2, hidden.size());
        assertTrue(hidden.stream().anyMatch(piece -> piece.ceiling() != null));
        assertTrue(
                hidden.stream()
                        .filter(piece -> piece.wall() != null)
                        .allMatch(piece -> piece.wall().from().y() == 4000));
        final Vector3d inside = new Vector3d(3, 2, 3.5);
        assertFalse(pieces.stream().anyMatch(piece -> piece.isInTheWay(inside, focus)));
        // Someone in a doorway would be hidden by the wall around it, though not next to it
        assertEquals(
                1,
                pieces.stream()
                        .filter(piece -> piece.wall() != null)
                        .filter(
                                piece ->
                                        piece.isInTheWay(
                                                new Vector3d(3, 2, -5), new Vector3d(6, 0, 2.1)))
                        .filter(piece -> piece.wall().from().x() == piece.wall().to().x())
                        .count());
        assertFalse(
                pieces.stream()
                        .anyMatch(piece -> piece.isInTheWay(inside, new Vector3d(5.6, 0, 2))));
        // What always stays is the part that shows the room's shape
        assertTrue(
                pieces.stream()
                        .filter(piece -> piece.wall() == null && piece.ceiling() == null)
                        .allMatch(piece -> piece.shapes().containsKey(PLASTER)));
    }
}
