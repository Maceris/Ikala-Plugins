package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.inventory.MergedInventory;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.server.ServerFixtures.Member;
import com.ikalagaming.factory.server.ServerFixtures.Session;
import com.ikalagaming.factory.sim.GameMode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

/** Tests for players' inventories and hotbars on the server. */
@ExtendWith(ServerFixtures.PermissionNodes.class)
class TestInventories {
    /** Where the world saves players' files. */
    @TempDir Path saveFolder;

    /** An item. */
    private static final String STONE = "test:stone";

    /** Another item. */
    private static final String DIRT = "test:dirt";

    /**
     * The client gets the whole inventory on joining, then only changes; creative takes need
     * creative mode; hotbars take only items that exist; everything is saved.
     */
    @Test
    void testInventory() {
        try (Session session = Session.inAir(saveFolder)) {
            final ServerWorld world = session.world;
            final ServerWorld.Access memory = world.getAccess();
            world.setAccess(
                    new ServerWorld.Access(
                            memory.host(),
                            memory.accounts(),
                            memory.registration(),
                            true,
                            memory.permissions()));
            world.setItems(List.of(STONE, DIRT));
            final Member owner = session.joinOwner();
            final ServerPlayer player = owner.player();
            final InventoryUpdate first = owner.client().all(InventoryUpdate.class).getFirst();
            assertTrue(first.isWhole());
            assertTrue(first.getItems().isEmpty());
            assertEquals(Hotbars.TOTAL, first.getHotbars().size());

            // Giving sends just the change, once
            assertEquals("Gave Owner 64 of test:stone.", owner.say("/give stone 64"));
            InventoryUpdate change = owner.client().newest(InventoryUpdate.class);
            assertFalse(change.isWhole());
            assertEquals(List.of(STONE), change.getItems());
            assertEquals(List.of(64L), change.getCounts());
            assertTrue(change.getHotbars().isEmpty());
            final long sent = owner.client().count(InventoryUpdate.class);
            world.frame();
            assertEquals(
                    sent,
                    owner.client().count(InventoryUpdate.class),
                    "Nothing changed, nothing sent");
            assertEquals("There's no item named nothing.", owner.say("/give nothing"));

            // The creative menu only works in creative mode
            assertEquals(
                    0,
                    session.ask(() -> world.creativeItems(player, DIRT, 10)),
                    "Refused in survival");
            owner.setGameMode(GameMode.CREATIVE);
            assertEquals(10, session.ask(() -> world.creativeItems(player, DIRT, 10)));
            assertEquals(
                    -64,
                    session.ask(() -> world.creativeItems(player, STONE, -100)),
                    "Destroys only what is held");
            assertEquals(0, session.ask(() -> world.creativeItems(player, "test:missing", 1)));
            assertEquals(
                    MergedInventory.MAX_COUNT - 10,
                    session.ask(() -> world.creativeItems(player, DIRT, Long.MAX_VALUE)),
                    "Capped");
            change = owner.client().newest(InventoryUpdate.class);
            assertEquals(List.of(DIRT), change.getItems());
            assertEquals(List.of(MergedInventory.MAX_COUNT), change.getCounts());

            // Hotbar slots refer to any item that exists, held or not
            assertTrue(session.ask(() -> world.setHotbarSlot(player, 5, STONE)));
            assertEquals(STONE, owner.client().newest(InventoryUpdate.class).getHotbars().get(5));
            assertFalse(session.ask(() -> world.setHotbarSlot(player, 6, "test:missing")));
            assertFalse(session.ask(() -> world.setHotbarSlot(player, Hotbars.TOTAL, STONE)));

            // Leaving saves it, and joining again sends it whole
            session.run(() -> world.leave(player));
            final InventoryUpdate again =
                    session.join(owner.account()).client().all(InventoryUpdate.class).getFirst();
            assertTrue(again.isWhole());
            assertEquals(List.of(DIRT), again.getItems());
            assertEquals(List.of(MergedInventory.MAX_COUNT), again.getCounts());
            assertEquals(STONE, again.getHotbars().get(5));
        }
    }
}
