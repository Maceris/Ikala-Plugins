package com.ikalagaming.rpg.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tests where walls stand when rooms share them. */
class WallLayoutTest {

    private static WallLayout layout(Room... rooms) {
        final Map<String, Room> all = new LinkedHashMap<>();
        for (Room room : rooms) {
            all.put(room.id(), room);
        }
        return WallLayout.of(all, Map.of());
    }

    private static Room box(String id, String walls, int left, int top, int right, int bottom) {
        return new Room(
                id,
                Shape.box(
                        new Point(left * 1000, top * 1000), new Point(right * 1000, bottom * 1000)),
                "floor",
                walls,
                null);
    }

    private static double length(WallLayout layout) {
        return layout.walls().stream().mapToDouble(WallLayout.Wall::length).sum() / 1000;
    }

    /** Rooms side by side have one wall between them. */
    @Test
    void touchingRoomsShareAWall() {
        final WallLayout layout =
                layout(box("one", "a", 0, 0, 10, 10), box("two", "a", 10, 0, 20, 10));
        assertEquals(70, length(layout), 1e-9);
        assertEquals(List.of(), layout.clashes());
        assertEquals(2, layout.edgesAt(new Point(10_000, 5000)).size());
    }

    /** Only the part that is shared goes, from the middle too, and the first room's kind stays. */
    @Test
    void theFirstRoomsWallStays() {
        final WallLayout layout =
                layout(box("small", "a", 10, 4, 14, 6), box("big", "b", 0, 0, 10, 10));
        assertEquals(12 + 38, length(layout), 1e-9);
        assertEquals(List.of(new WallLayout.Clash("big", "b", "small", "a")), layout.clashes());
        assertEquals(5, layout.walls().stream().filter(wall -> "big".equals(wall.owner())).count());
    }

    /** Rooms that only touch at a corner, and walls that cross, share nothing. */
    @Test
    void cornersAreNotShared() {
        assertEquals(
                80,
                length(layout(box("one", "a", 0, 0, 10, 10), box("two", "b", 10, 10, 20, 20))),
                1e-9);
    }

    /** Slanted walls are shared too, and points almost on them count. */
    @Test
    void slantedWallsAreShared() {
        final Point top = new Point(0, 0);
        final Point bottom = new Point(3000, 1000);
        final WallLayout layout =
                layout(
                        new Room(
                                "left",
                                new Shape(List.of(top, bottom, new Point(0, 1000))),
                                null,
                                "a",
                                null),
                        new Room(
                                "right",
                                new Shape(List.of(top, new Point(3000, 0), bottom)),
                                null,
                                "a",
                                null));
        assertEquals(5, layout.walls().size());
        assertEquals(2, layout.edgesAt(new Point(1000, 333)).size());
        assertEquals(0, layout.edgesAt(new Point(1000, 300)).size());
    }

    /** Rooms without walls leave their neighbors' walls alone. */
    @Test
    void roomsWithoutWallsHaveNone() {
        final WallLayout layout =
                layout(box("porch", null, 0, 0, 10, 10), box("room", "a", 10, 0, 20, 10));
        assertEquals(40, length(layout), 1e-9);
        assertTrue(layout.walls().stream().allMatch(wall -> "room".equals(wall.owner())));
        assertFalse(layout.edgesAt(new Point(10_000, 5000)).isEmpty());
    }
}
