package com.ikalagaming.rpg.map;

import com.ikalagaming.rpg.pack.PackFile;

import lombok.NonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * A map as its file describes it. Everything is by its ID on the map, in the file's order.
 *
 * @param id The map's ID.
 * @param file Its file.
 * @param rooms Its rooms.
 * @param fences Walls that aren't around rooms.
 * @param ground The ground, where there is any.
 * @param areas Parts of the map with a name, every room included.
 * @param things What is on it, openings included.
 * @param links Ways to other maps.
 * @param anchors Ways that lead nowhere yet.
 */
public record GameMap(
        @NonNull String id,
        @NonNull PackFile file,
        @NonNull Map<String, Room> rooms,
        @NonNull Map<String, Fence> fences,
        @NonNull SortedMap<Cell, Ground> ground,
        @NonNull Map<String, Shape> areas,
        @NonNull Map<String, MapThing> things,
        @NonNull Map<String, MapLink> links,
        @NonNull Map<String, MapLink> anchors) {

    /** Makes the collections unchangeable. */
    public GameMap {
        rooms = Collections.unmodifiableMap(new LinkedHashMap<>(rooms));
        fences = Collections.unmodifiableMap(new LinkedHashMap<>(fences));
        ground = Collections.unmodifiableSortedMap(new TreeMap<>(ground));
        areas = Collections.unmodifiableMap(new LinkedHashMap<>(areas));
        things = Collections.unmodifiableMap(new LinkedHashMap<>(things));
        links = Collections.unmodifiableMap(new LinkedHashMap<>(links));
        anchors = Collections.unmodifiableMap(new LinkedHashMap<>(anchors));
    }

    /**
     * This map with more ways to other maps.
     *
     * @param more The links to add.
     * @return The map.
     */
    public GameMap with(@NonNull Map<String, MapLink> more) {
        final Map<String, MapLink> all = new LinkedHashMap<>(links);
        all.putAll(more);
        return new GameMap(id, file, rooms, fences, ground, areas, things, all, anchors);
    }

    /**
     * The first room with a floor at a place, whose floor hides the ground under it.
     *
     * @param point The place.
     * @return The room, or empty if there is none.
     */
    public Optional<Room> roomAt(@NonNull Point point) {
        return rooms.values().stream()
                .filter(room -> room.floor() != null && room.shape().contains(point))
                .findFirst();
    }

    /**
     * Whether there is anything to stand on at a place.
     *
     * @param point The place.
     * @return True if there is a floor or ground.
     */
    public boolean hasFloor(@NonNull Point point) {
        return ground.containsKey(Cell.at(point)) || roomAt(point).isPresent();
    }

    /**
     * How high the floor is at a place.
     *
     * @param point The place.
     * @return The height, which is 0 in rooms and where there is nothing.
     */
    public int floorHeight(@NonNull Point point) {
        final Ground cell = ground.get(Cell.at(point));
        return cell == null || roomAt(point).isPresent() ? 0 : cell.height();
    }
}
