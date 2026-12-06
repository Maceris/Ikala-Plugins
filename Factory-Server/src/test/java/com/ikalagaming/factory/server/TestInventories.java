package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.inventory.MergedInventory;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.ServerFixtures.Recorder;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.world.gen.SpawnFinder;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

/** Tests for players' inventories and hotbars on the server. */
class TestInventories {
    /** Where the world saves players' files. */
    @TempDir Path saveFolder;

    /** Who declares the nodes in these tests. */
    private static final String OWNER = "TestInventories";

    /** An item. */
    private static final String STONE = "test:stone";

    /** Another item. */
    private static final String DIRT = "test:dirt";

    /** Declare the permission nodes. */
    @BeforeAll
    static void declare() throws Exception {
        ServerFixtures.declarePermissions(OWNER);
    }

    /** Forget the nodes. */
    @AfterAll
    static void forget() {
        ServerFixtures.forgetPermissions(OWNER);
    }

    /**
     * The client gets the whole inventory on joining, then only changes; creative takes need
     * creative mode; hotbars take only items that exist; everything is saved.
     */
    @Test
    void testInventory() throws Exception {
        final SpawnFinder.Spawn spawn = new SpawnFinder.Spawn(0, 64, 0, false);
        try (ServerWorld world =
                new ServerWorld(saveFolder, "world", TestServerWorld.emptyWorld(), spawn, 1, 0)) {
            final ServerWorld.Access memory = world.getAccess();
            world.setAccess(
                    new ServerWorld.Access(
                            memory.host(),
                            memory.accounts(),
                            memory.registration(),
                            true,
                            memory.permissions()));
            world.setItems(List.of(STONE, DIRT));
            final Accounts.Account account =
                    world.getAccess()
                            .accounts()
                            .register(
                                    "Owner",
                                    new byte[] {1},
                                    Accounts.Role.OWNER,
                                    false,
                                    Clock.systemUTC());
            Recorder client = new Recorder();
            final ServerPlayer player = join(world, account, client);
            final InventoryUpdate first = updates(client).getFirst();
            assertTrue(first.isWhole());
            assertTrue(first.getItems().isEmpty());
            assertEquals(Hotbars.TOTAL, first.getHotbars().size());

            // Giving sends just the change, once
            run(world, () -> world.chat(player, "/give stone 64"));
            assertEquals("Gave Owner 64 of test:stone.", client.last().plain());
            InventoryUpdate change = updates(client).getLast();
            assertFalse(change.isWhole());
            assertEquals(List.of(STONE), change.getItems());
            assertEquals(List.of(64L), change.getCounts());
            assertTrue(change.getHotbars().isEmpty());
            final int sent = updates(client).size();
            world.frame();
            assertEquals(sent, updates(client).size(), "Nothing changed, nothing sent");
            run(world, () -> world.chat(player, "/give nothing"));
            assertEquals("There's no item named nothing.", client.last().plain());

            // The creative menu only works in creative mode
            final long[] result = new long[1];
            run(world, () -> result[0] = world.creativeItems(player, DIRT, 10));
            assertEquals(0, result[0], "Refused in survival");
            run(world, () -> world.setGameMode(player, GameMode.CREATIVE));
            run(world, () -> result[0] = world.creativeItems(player, DIRT, 10));
            assertEquals(10, result[0]);
            run(world, () -> result[0] = world.creativeItems(player, STONE, -100));
            assertEquals(-64, result[0], "Destroys only what is held");
            run(world, () -> result[0] = world.creativeItems(player, "test:missing", 1));
            assertEquals(0, result[0]);
            run(world, () -> result[0] = world.creativeItems(player, DIRT, Long.MAX_VALUE));
            assertEquals(MergedInventory.MAX_COUNT - 10, result[0], "Capped");
            change = updates(client).getLast();
            assertEquals(List.of(DIRT), change.getItems());
            assertEquals(List.of(MergedInventory.MAX_COUNT), change.getCounts());

            // Hotbar slots refer to any item that exists, held or not
            final boolean[] set = new boolean[1];
            run(world, () -> set[0] = world.setHotbarSlot(player, 5, STONE));
            assertTrue(set[0]);
            assertEquals(STONE, updates(client).getLast().getHotbars().get(5));
            run(world, () -> set[0] = world.setHotbarSlot(player, 6, "test:missing"));
            assertFalse(set[0]);
            run(world, () -> set[0] = world.setHotbarSlot(player, Hotbars.TOTAL, STONE));
            assertFalse(set[0]);

            // Leaving saves it, and joining again sends it whole
            run(world, () -> world.leave(player));
            client = new Recorder();
            join(world, account, client);
            final InventoryUpdate again = updates(client).getFirst();
            assertTrue(again.isWhole());
            assertEquals(List.of(DIRT), again.getItems());
            assertEquals(List.of(MergedInventory.MAX_COUNT), again.getCounts());
            assertEquals(STONE, again.getHotbars().get(5));
        }
    }

    /**
     * Join a player and run a frame.
     *
     * @param world The world.
     * @param account Their account.
     * @param client Their client.
     * @return The player.
     */
    private static ServerPlayer join(ServerWorld world, Accounts.Account account, Recorder client) {
        final ServerPlayer[] joined = new ServerPlayer[1];
        run(world, () -> joined[0] = world.join(account, client));
        return joined[0];
    }

    /**
     * The inventory updates a client got, in order.
     *
     * @param client The client.
     * @return The updates.
     */
    private static List<InventoryUpdate> updates(Recorder client) {
        return client.sent.stream()
                .filter(InventoryUpdate.class::isInstance)
                .map(InventoryUpdate.class::cast)
                .toList();
    }

    /**
     * Run something on the tick thread and wait for it.
     *
     * @param world The world.
     * @param task The work.
     */
    private static void run(ServerWorld world, Runnable task) {
        world.post(task);
        world.frame();
    }
}
