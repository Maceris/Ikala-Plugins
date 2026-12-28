package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Room;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The areas of maps and the ways between them, as things that a name can mean. They are written
 * like the IDs of things, with a sign in front that those in files can't have.
 */
public final class Places {

    /** What goes before the name of an area. */
    private static final char AREA = '@';

    /** What goes before the ID of a link. */
    private static final char WAY = '>';

    /**
     * An area as something to talk about.
     *
     * @param map The map's ID.
     * @param area The area's name.
     * @return What stands for it.
     */
    public static ThingId area(@NonNull String map, @NonNull String area) {
        return new ThingId(map, AREA + area);
    }

    static ThingId way(@NonNull String map, @NonNull String link) {
        return new ThingId(map, WAY + link);
    }

    /**
     * Whether something stands for an area.
     *
     * @param thing What.
     * @return True if so.
     */
    public static boolean isArea(@NonNull ThingId thing) {
        return thing.id().charAt(0) == AREA;
    }

    static boolean isWay(@NonNull ThingId thing) {
        return thing.id().charAt(0) == WAY;
    }

    /**
     * Whether something stands for an area or a way.
     *
     * @param thing What.
     * @return False for a thing.
     */
    public static boolean isPlace(@NonNull ThingId thing) {
        return isArea(thing) || isWay(thing);
    }

    /**
     * What a place is called in its map's file.
     *
     * @param place The place.
     * @return The name of the area, or the ID of the link.
     */
    static String name(@NonNull ThingId place) {
        return place.id().substring(1);
    }

    /**
     * The area of a place.
     *
     * @param packs The packs.
     * @param place The place.
     * @return The area, which for a way is where it starts.
     */
    static ThingId areaOf(@NonNull LoadedPacks packs, @NonNull ThingId place) {
        return isArea(place)
                ? place
                : area(place.map(), packs.maps().get(place.map()).links().get(name(place)).area());
    }

    static Shape shape(@NonNull LoadedPacks packs, @NonNull ThingId place) {
        return packs.maps().get(place.map()).areas().get(name(areaOf(packs, place)));
    }

    /**
     * The ways that start in some areas.
     *
     * @param packs The packs.
     * @param areas The areas.
     * @return The ways that lead somewhere.
     */
    static List<ThingId> ways(@NonNull LoadedPacks packs, @NonNull Collection<ThingId> areas) {
        final List<ThingId> out = new ArrayList<>();
        for (ThingId area : areas) {
            for (MapLink link : packs.maps().get(area.map()).links().values()) {
                if (link.area().equals(name(area))) {
                    out.add(way(area.map(), link.id()));
                }
            }
        }
        return out;
    }

    /**
     * Whether a point is in an area, or in the one that a way starts in.
     *
     * @param packs The packs.
     * @param place The place.
     * @param at The point, on the same map.
     * @return True if so.
     */
    public static boolean contains(
            @NonNull LoadedPacks packs, @NonNull ThingId place, @NonNull Point at) {
        return shape(packs, place).contains(at);
    }

    static Point middle(@NonNull Shape shape) {
        final Point least = shape.least();
        final Point most = shape.most();
        return new Point(
                (int) (((long) least.x() + most.x()) / 2),
                (int) (((long) least.y() + most.y()) / 2));
    }

    /**
     * Every area of a map.
     *
     * @param packs The packs.
     * @param map The map's ID.
     * @return The areas.
     */
    public static List<ThingId> all(@NonNull LoadedPacks packs, @NonNull String map) {
        return packs.maps().get(map).areas().keySet().stream()
                .map(area -> area(map, area))
                .toList();
    }

    /**
     * The areas of a map someone knows, going by what they have seen on it. A room is known once
     * they were in it or saw something in there, and so is every area in a known room or outside. A
     * door is part of the wall, so it tells nothing about the room behind it.
     *
     * @param packs The packs.
     * @param map The map's ID.
     * @param known What they know about each thing.
     * @return The areas.
     */
    public static Set<ThingId> seen(
            @NonNull LoadedPacks packs, @NonNull String map, @NonNull Collection<ThingView> known) {
        final GameMap here = packs.maps().get(map);
        final List<Point> seen =
                known.stream()
                        .filter(view -> view.at().map().equals(map))
                        .filter(view -> !isOpening(packs.blueprint(view.blueprint()).size()))
                        .map(view -> view.at().at())
                        .toList();
        final Set<ThingId> out = new LinkedHashSet<>();
        if (seen.isEmpty()) {
            return out;
        }
        here.areas()
                .forEach(
                        (id, shape) -> {
                            final Point middle = middle(shape);
                            final List<Room> around =
                                    here.rooms().values().stream()
                                            .filter(room -> room.shape().contains(middle))
                                            .toList();
                            if (around.isEmpty()
                                    || around.stream()
                                            .anyMatch(
                                                    room ->
                                                            seen.stream()
                                                                    .anyMatch(
                                                                            room.shape()
                                                                                    ::contains))) {
                                out.add(area(map, id));
                            }
                        });
        return out;
    }

    private static boolean isOpening(Size size) {
        return size != null && size.isOpening();
    }

    private Places() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
