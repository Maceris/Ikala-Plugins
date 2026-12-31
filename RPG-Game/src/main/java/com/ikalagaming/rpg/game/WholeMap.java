package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/** Shows a map the way its file has it to someone who knows all of it, without any server. */
final class WholeMap {

    /** Whoever looks. */
    private static final String PLAYER = "you";

    /**
     * Tell about a map.
     *
     * @param packs The packs.
     * @param map The map's ID.
     * @param hear Told what the server would say to someone in the middle of its smallest area.
     */
    static void tell(
            @NonNull LoadedPacks packs, @NonNull String map, @NonNull Consumer<ToClient> hear) {
        final KnownWorld world = KnownWorld.ofMap(packs, map, start(packs.maps().get(map)));
        final ThingId self = world.self();
        if (self == null) {
            throw new IllegalStateException("The packs have nobody who could look");
        }
        hear.accept(new ToClient.Welcome(PLAYER, PLAYER));
        hear.accept(new ToClient.Seen(world.known().stream().map(world::view).toList()));
        hear.accept(
                new ToClient.Situation(
                        true,
                        false,
                        List.of(
                                new ToClient.Member(
                                        self,
                                        PLAYER,
                                        ToClient.Mode.REAL_TIME,
                                        0,
                                        0,
                                        0,
                                        0,
                                        false,
                                        false,
                                        0))));
    }

    private static Point start(@NonNull GameMap map) {
        return map.areas().values().stream()
                // The biggest are whole rooms, with furniture in the middle
                .sorted(Comparator.comparingLong(WholeMap::extent))
                .map(WholeMap::middle)
                .filter(map::hasFloor)
                .findFirst()
                .orElse(Point.ZERO);
    }

    private static long extent(@NonNull Shape shape) {
        final Point least = shape.least();
        final Point most = shape.most();
        return ((long) most.x() - least.x()) * ((long) most.y() - least.y());
    }

    private static Point middle(@NonNull Shape shape) {
        final Point least = shape.least();
        final Point most = shape.most();
        return new Point((least.x() + most.x()) / 2, (least.y() + most.y()) / 2);
    }

    private WholeMap() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
