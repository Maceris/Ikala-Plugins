package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Tests that what each client was told of item entities and creatures adds up to what is in the
 * chunks it has.
 */
class TestEntityUpdates {

    /** Where the world saves. */
    @TempDir Path saveFolder;

    /** An item. */
    private static final String APPLE = "test:apple";

    /** A small creature. */
    private static final CreatureKind RAT =
            new CreatureKind(
                    "test:rat",
                    new MovementProfile("test:critter", SizeClass.SMALL, 2, 3, 0.5, 1, 2, 4, 500),
                    Meters.body(0.4, 0.3, 0.2),
                    0x806040);

    /** The most frames the test runs: enough for chunks left behind to unload. */
    private static final int FRAMES = 6000;

    /** What a client knows, put together from what it was sent. */
    private static final class Mirror {
        /** What it is sent. */
        private final Recorder client = new Recorder();

        /** Each item it knows, by entity: its name, count and place. */
        private final Map<Long, String> items = new TreeMap<>();

        /** Each creature it knows, by entity: its kind, place and yaw. */
        private final Map<Long, String> creatures = new TreeMap<>();

        /** Each known item's or creature's name, by entity. */
        private final Map<Long, String> names = new TreeMap<>();

        /** Take in what was sent since the last time. */
        private void update() {
            for (Object request : client.sent) {
                if (request instanceof ItemUpdates sent) {
                    for (int i = 0; i < sent.getIds().size(); ++i) {
                        items.put(
                                sent.getIds().get(i),
                                name(sent.getIds().get(i), sent.getItems().get(i))
                                        + " "
                                        + sent.getCounts().get(i)
                                        + place(sent.getPositions(), i));
                    }
                    forget(sent.getGone(), items);
                } else if (request instanceof CreatureUpdates sent) {
                    for (int i = 0; i < sent.getIds().size(); ++i) {
                        creatures.put(
                                sent.getIds().get(i),
                                name(sent.getIds().get(i), sent.getKinds().get(i))
                                        + " "
                                        + sent.getYaws().get(i)
                                        + place(sent.getPositions(), i));
                    }
                    forget(sent.getGone(), creatures);
                }
            }
            client.sent.clear();
        }

        /**
         * An entity's name, which is only sent the first time.
         *
         * @param entity The entity.
         * @param sent The name sent, or empty.
         * @return The name.
         */
        private String name(long entity, String sent) {
            if (sent.isEmpty()) {
                assertNotNull(names.get(entity), "Never told what " + entity + " is");
            } else {
                assertNull(names.put(entity, sent), "Told twice what " + entity + " is");
            }
            return names.get(entity);
        }

        /**
         * Forget entities that went.
         *
         * @param gone The entities.
         * @param known Where they were.
         */
        private void forget(List<Long> gone, Map<Long, String> known) {
            for (long entity : gone) {
                assertNotNull(known.remove(entity), "Never knew " + entity);
                names.remove(entity);
            }
        }

        /**
         * One of an update's places.
         *
         * @param positions Every x, y and z.
         * @param index Which.
         * @return It, as text.
         */
        private static String place(List<Long> positions, int index) {
            return at(
                    positions.get(3 * index),
                    positions.get(3 * index + 1),
                    positions.get(3 * index + 2));
        }
    }

    /**
     * A place as text.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The text.
     */
    private static String at(long x, long y, long z) {
        return " at " + x + " " + y + " " + z;
    }

    /**
     * Three players move about a world where items are dropped, picked up and left behind in chunks
     * that unload, and creatures walk; after every frame each knows just what is in its chunks.
     */
    @Test
    void testClientsKnowWhatIsInTheirChunks() throws Exception {
        final Random random = new Random(11);
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, true);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
            world.setItems(List.of(APPLE));
            world.creatures().setKinds(List.of(RAT));
            world.setViewRadius(2, 1);
            final List<Mirror> mirrors = new ArrayList<>();
            final List<ServerPlayer> players = new ArrayList<>();
            for (int i = 0; i < 3; ++i) {
                final Mirror mirror = new Mirror();
                final ServerPlayer player = world.join("Player " + i, mirror.client);
                world.setGameMode(player, i == 0 ? GameMode.SURVIVAL : GameMode.SPECTATOR);
                mirrors.add(mirror);
                players.add(player);
            }
            TestServerWorld.awaitSpawnChunks(world, players.getFirst());
            mirrors.forEach(Mirror::update);
            for (int i = 0; i < 4; ++i) {
                final long rat = world.creatures().add(RAT, 2 * i - 3, 64, 2, 0);
                final int yaw = 9000 * i;
                world.creatures()
                        .steer(
                                rat,
                                (frame, movement, find) ->
                                        new PlayerInput(PlayerInput.FORWARD, yaw, 0));
            }
            int most = 0;
            int unloadedTogether = 0;
            int chunksBefore = 0;
            for (int frame = 0; frame < FRAMES && unloadedTogether < 2; ++frame) {
                if (frame < 1500 && frame % 10 == 0) {
                    world.itemEntities()
                            .drop(APPLE, random.nextInt(-40, 40), 66, random.nextInt(-40, 40));
                }
                if (frame < 1500 && frame % 40 == 0) {
                    final int who = random.nextInt(1, 3);
                    world.teleport(
                            players.get(who), random.nextInt(-60, 60), 66, random.nextInt(-60, 60));
                } else if (frame == 1500) {
                    // Everyone leaves the items behind
                    for (ServerPlayer player : players) {
                        world.setGameMode(player, GameMode.SPECTATOR);
                        world.teleport(player, 2000, 66, 2000);
                    }
                }
                world.frame();
                final WorldItems.LyingItems lying = world.itemEntities().lying();
                for (int i = 0; i < mirrors.size(); ++i) {
                    final Set<ChunkPos> sent = players.get(i).sent;
                    mirrors.get(i).update();
                    assertEquals(items(lying, sent), mirrors.get(i).items, "frame " + frame);
                    assertEquals(
                            creatures(world, sent), mirrors.get(i).creatures, "frame " + frame);
                    most = Math.max(most, mirrors.get(i).items.size());
                }
                unloadedTogether = Math.max(unloadedTogether, chunksBefore - lying.chunks().size());
                chunksBefore = lying.chunks().size();
            }
            assertTrue(most > 10, "Only knew " + most + " items at most");
            assertTrue(unloadedTogether >= 2, "No two chunks with items unloaded together");
        }
    }

    /**
     * What a client with some chunks should know of the items.
     *
     * @param lying Every item entity.
     * @param sent The client's chunks.
     * @return The items in them, as {@link Mirror} has them.
     */
    private static Map<Long, String> items(WorldItems.LyingItems lying, Set<ChunkPos> sent) {
        final Map<Long, String> items = new TreeMap<>();
        for (WorldItems.Lying item : lying.items()) {
            if (sent.contains(chunk(item.body().x(), item.body().y(), item.body().z()))) {
                items.put(
                        item.entity(),
                        item.item().item()
                                + " "
                                + item.item().count()
                                + at(item.body().x(), item.body().y(), item.body().z()));
            }
        }
        return items;
    }

    /**
     * What a client with some chunks should know of the creatures.
     *
     * @param world The world.
     * @param sent The client's chunks.
     * @return The creatures in them, as {@link Mirror} has them.
     */
    private static Map<Long, String> creatures(ServerWorld world, Set<ChunkPos> sent) {
        final Map<Long, String> creatures = new TreeMap<>();
        for (long entity : world.creatures().entities()) {
            final Movement movement = world.creatures().movement(entity);
            if (sent.contains(chunk(movement.x(), movement.y(), movement.z()))) {
                creatures.put(
                        entity,
                        world.creatures().get(entity).kind()
                                + " "
                                + movement.yaw()
                                + at(movement.x(), movement.y(), movement.z()));
            }
        }
        return creatures;
    }

    /**
     * The chunk a place is in.
     *
     * @param x Its x, in fixed point.
     * @param y Its y.
     * @param z Its z.
     * @return The chunk.
     */
    private static ChunkPos chunk(long x, long y, long z) {
        return ChunkPos.containing(Fixed.block(x), Fixed.block(y), Fixed.block(z));
    }
}
