package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.auth.Identity;
import com.ikalagaming.factory.auth.KnownHosts;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.ChunkData;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkCodec;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for blocks placed ahead of the server, and {@link PredictedBlocks}. */
class TestPredictedBlocks {

    /** The ground and the wall. */
    private static final String STONE = "t:stone";

    /** What is placed. */
    private static final String DIRT = "t:dirt";

    /** Dirt, as a block. */
    private static final Block DIRT_BLOCK = new Block(DIRT, null);

    /** Where the known hosts file would go. */
    @TempDir Path folder;

    /** Changes settle once answered for, or once too old, with the server's last word. */
    @Test
    void testSettling() {
        final PredictedBlocks predicted = new PredictedBlocks();
        predicted.predicted(1, 2, 3, 10, World.AIR);
        predicted.predicted(4, 5, 6, 12, World.AIR);
        predicted.serverChanged(1, 2, 3, DIRT_BLOCK);
        predicted.serverChanged(7, 7, 7, DIRT_BLOCK);
        assertEquals(List.of(), predicted.answered(9));
        assertEquals(
                List.of(new PredictedBlocks.Settled(1, 2, 3, DIRT_BLOCK)), predicted.answered(11));
        // Changed again before the answer: still what the server had at first
        predicted.predicted(4, 5, 6, 20, DIRT_BLOCK);
        assertEquals(List.of(), predicted.answered(12));
        assertEquals(
                List.of(new PredictedBlocks.Settled(4, 5, 6, World.AIR)), predicted.expire(21));
        assertEquals(0, predicted.size());
    }

    /**
     * Placing shows at once, goes back when the server answers without it, stays when the server
     * sent it, needs an item in survival, and goes back if no answer ever comes.
     */
    @Test
    void testPredictPlace() throws Exception {
        final ClientSession session =
                new ClientSession(
                        Runnable::run,
                        new Identity(new byte[Identity.SECRET_BYTES]),
                        new KnownHosts(folder.resolve(KnownHosts.FILE)),
                        joined -> {},
                        reason -> {});
        session.useRules(
                BlockShapes.of(Map.of(STONE, BlockShape.FULL, DIRT, BlockShape.FULL)),
                new Placing(Set.of(DIRT), Set.of()),
                new Hardness(Map.of(), Set.of()));
        // A floor at y 0, and a wall at z 5 in front of the player's eyes
        final Chunk chunk = new Chunk(World.AIR, "t:plain");
        for (int x = 0; x < World.CHUNK_SIZE; ++x) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                chunk.setBlock(x, 0, z, new Block(STONE, null));
            }
        }
        chunk.setBlock(8, 2, 5, new Block(STONE, null));
        session.handle(new ChunkData(0, 0, 0, ChunkCodec.encode(chunk)));
        session.handle(new Joined("p", 8.5, 1, 8.5, 0, 0, 4, 2, 100, 0, 1));
        final List<String> hotbars = new ArrayList<>(Collections.nCopies(Hotbars.TOTAL, ""));
        hotbars.set(0, DIRT);
        session.getInventory().apply(InventoryUpdate.of(true, Map.of(DIRT, 5L), hotbars));
        final Prediction prediction = session.getPrediction();
        final PlayerInput place = new PlayerInput(PlayerInput.PLACE, 0, 0, 0);
        final PlayerInput nothing = new PlayerInput(0, 0, 0, 0);

        // Refused: back to air once answered
        long frame = prediction.step(place);
        assertEquals(new Placing.Target(8, 2, 6), session.predictPlace(frame, place));
        assertEquals(DIRT, session.getWorld().blockName(8, 2, 6));
        assertEquals(1, session.waitingBlockChanges());
        session.handle(new BlockActionsAnswered(frame));
        assertEquals(World.AIR_NAME, session.getWorld().blockName(8, 2, 6));
        assertEquals(0, session.waitingBlockChanges());

        // Accepted: the server's change came first, so it stays
        frame = prediction.step(place);
        session.predictPlace(frame, place);
        final BlockChanges accepted = new BlockChanges(frame);
        accepted.add(8, 2, 6, DIRT);
        session.handle(accepted);
        session.handle(new BlockActionsAnswered(frame));
        assertEquals(DIRT, session.getWorld().blockName(8, 2, 6));
        assertEquals(6, session.aimed().z(), "Aims at the placed block");

        // An empty slot, or none held in survival, places nothing
        frame = prediction.step(new PlayerInput(PlayerInput.PLACE, 0, 0, 1));
        assertEquals(
                null, session.predictPlace(frame, new PlayerInput(PlayerInput.PLACE, 0, 0, 1)));
        session.getInventory().apply(InventoryUpdate.of(false, Map.of(DIRT, 0L), List.of()));
        frame = prediction.step(place);
        assertEquals(null, session.predictPlace(frame, place));
        session.getInventory().apply(InventoryUpdate.of(false, Map.of(DIRT, 1L), List.of()));

        // No answer ever comes: back to air once too old to wait for
        frame = prediction.step(place);
        assertEquals(new Placing.Target(8, 2, 7), session.predictPlace(frame, place));
        for (int i = 0; i < Prediction.RING; ++i) {
            final long next = prediction.step(nothing);
            session.predictPlace(next, nothing);
        }
        assertEquals(DIRT, session.getWorld().blockName(8, 2, 7), "Still waiting");
        final long last = prediction.step(nothing);
        session.predictPlace(last, nothing);
        assertEquals(World.AIR_NAME, session.getWorld().blockName(8, 2, 7));
        assertTrue(session.waitingBlockChanges() == 0);
    }

    /**
     * Holding use breaks the aimed block once its time is up, shows at once, and comes back if the
     * server answers without breaking it.
     */
    @Test
    void testPredictBreak() throws Exception {
        final ClientSession session =
                new ClientSession(
                        Runnable::run,
                        new Identity(new byte[Identity.SECRET_BYTES]),
                        new KnownHosts(folder.resolve(KnownHosts.FILE)),
                        joined -> {},
                        reason -> {});
        // 160 ms by hand: ten frames
        session.useRules(
                BlockShapes.of(Map.of(STONE, BlockShape.FULL, DIRT, BlockShape.FULL)),
                new Placing(Set.of(DIRT), Set.of()),
                new Hardness(Map.of(STONE, new BreakRule(BreakRule.BREAK, 0, 32)), Set.of()));
        final Chunk chunk = new Chunk(World.AIR, "t:plain");
        for (int x = 0; x < World.CHUNK_SIZE; ++x) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                chunk.setBlock(x, 0, z, new Block(STONE, null));
            }
        }
        chunk.setBlock(8, 2, 5, new Block(STONE, null));
        session.handle(new ChunkData(0, 0, 0, ChunkCodec.encode(chunk)));
        session.handle(new Joined("p", 8.5, 1, 8.5, 0, 0, 4, 2, 100, 0, 1));
        final Prediction prediction = session.getPrediction();
        final PlayerInput use = new PlayerInput(PlayerInput.USE, 0, 0, 0);

        long frame = 0;
        for (int i = 0; i < 9; ++i) {
            frame = prediction.step(use);
            assertFalse(session.predictBreak(frame));
        }
        assertEquals(9, session.breaking().stage(10));
        frame = prediction.step(use);
        assertTrue(session.predictBreak(frame));
        assertEquals(World.AIR_NAME, session.getWorld().blockName(8, 2, 5));
        assertEquals(1, session.waitingBlockChanges());
        // The server didn't break it
        session.handle(new BlockActionsAnswered(frame));
        assertEquals(STONE, session.getWorld().blockName(8, 2, 5));
        assertEquals(0, session.waitingBlockChanges());
    }

    /** Holding place places at once, then every repeat; a quick second press waits. */
    @Test
    void testPresses() {
        final PlacePresses presses = new PlacePresses();
        assertTrue(presses.press(true, 50));
        int count = 1;
        for (long frame = 51; frame < 50 + 3 * Placing.REPEAT_FRAMES; ++frame) {
            count += presses.press(true, frame) ? 1 : 0;
        }
        assertEquals(3, count);
        assertEquals(false, presses.press(false, 200));
        assertTrue(presses.press(true, 201));
        assertEquals(false, presses.press(true, 202), "Too soon");
    }
}
