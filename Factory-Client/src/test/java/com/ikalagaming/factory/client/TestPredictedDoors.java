package com.ikalagaming.factory.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.auth.LotomationKeys;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.ChunkData;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkCodec;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.RelativeFace;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for doors placed, opened and closed ahead of the server. */
class TestPredictedDoors {

    /** The ground and the wall. */
    private static final String STONE = "t:stone";

    /** A door. */
    private static final String DOOR = "t:door";

    /** A closed door's panel, facing north. */
    private static final BlockShape PANEL = BlockShape.of(0, 0, 13, 16, 16, 16);

    /** Where the known hosts file would go. */
    @TempDir Path folder;

    /**
     * Placing a door shows both halves at once; the place button on it opens both halves at once;
     * and the server answering without either puts everything back.
     */
    @Test
    void testPredictDoor() {
        final StateTable states =
                StateTable.of(
                        Map.of(
                                STONE,
                                new BlockDefinition("t", "stone", null, List.of()),
                                DOOR,
                                new BlockDefinition(
                                        "t",
                                        "door",
                                        null,
                                        List.of(),
                                        PANEL,
                                        Medium.AIR,
                                        BreakRule.DEFAULT,
                                        new BlockDefinition.States(
                                                new StateList(
                                                        List.of(
                                                                OrientKind.KEY_FACING,
                                                                OrientKind.KEY_HALF,
                                                                OrientKind.KEY_HINGE,
                                                                OrientKind.KEY_OPEN),
                                                        List.of(
                                                                OrientKind.SIDES,
                                                                OrientKind.DOOR_HALVES,
                                                                OrientKind.HINGES,
                                                                OrientKind.OPEN_VALUES)),
                                                OrientKind.DOOR,
                                                Map.of(
                                                        OrientKind.LEFT,
                                                        PANEL,
                                                        OrientKind.RIGHT,
                                                        PANEL,
                                                        OrientKind.UPPER,
                                                        PANEL),
                                                PlaceKind.DOOR),
                                        null,
                                        0,
                                        1 << RelativeFace.DOWN.face())));
        final ClientSession session =
                new ClientSession(
                        Runnable::run,
                        new Identity(LotomationKeys.GAME, new byte[Identity.SECRET_BYTES]),
                        new KnownHosts(folder.resolve(KnownHosts.FILE)),
                        joined -> {},
                        reason -> {});
        session.useRules(
                BlockShapes.of(states),
                new Placing(Set.of(DOOR), Set.of(), states),
                new Hardness(Map.of(), Set.of()));
        // A floor at y 0, a wall at z 5 in front of the player's eyes, and a step under the door
        final Chunk chunk = new Chunk(World.AIR, "t:plain");
        for (int x = 0; x < World.CHUNK_SIZE; ++x) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                chunk.setBlock(x, 0, z, new Block(STONE, null));
            }
        }
        chunk.setBlock(8, 2, 5, new Block(STONE, null));
        chunk.setBlock(8, 1, 6, new Block(STONE, null));
        session.handle(new ChunkData(0, 0, 0, ChunkCodec.encode(chunk)));
        session.handle(new Joined("p", 8.5, 1, 8.5, 0, 0, 4, 2, 100, 0, 1));
        final List<String> hotbars = new ArrayList<>(Collections.nCopies(Hotbars.TOTAL, ""));
        hotbars.set(0, DOOR);
        session.getInventory().apply(InventoryUpdate.of(true, Map.of(DOOR, 5L), hotbars));
        final Prediction prediction = session.getPrediction();
        final PlayerInput place = new PlayerInput(PlayerInput.PLACE, 0, 0, 0);

        long frame = prediction.step(place);
        assertEquals(new Placing.Target(8, 2, 6), session.predictPlace(frame, place));
        assertEquals(
                states.block(DOOR, "facing=north,half=lower,hinge=left"),
                session.getWorld().block(8, 2, 6));
        assertEquals(
                states.block(DOOR, "facing=north,half=upper,hinge=left"),
                session.getWorld().block(8, 3, 6));
        assertEquals(2, session.waitingBlockChanges());

        // On the door, with an empty slot selected: open, both halves
        final PlayerInput use = new PlayerInput(PlayerInput.PLACE, 0, 0, 1);
        frame = prediction.step(use);
        assertNotNull(session.predictPlace(frame, use));
        final Placing rules = new Placing(Set.of(DOOR), Set.of(), states);
        assertTrue(rules.getDoors().isOpen(session.getWorld().block(8, 2, 6)));
        assertTrue(rules.getDoors().isOpen(session.getWorld().block(8, 3, 6)));

        // The server refused both: everything goes back
        session.handle(new BlockActionsAnswered(frame));
        assertEquals(World.AIR_NAME, session.getWorld().blockName(8, 2, 6));
        assertEquals(World.AIR_NAME, session.getWorld().blockName(8, 3, 6));
        assertEquals(0, session.waitingBlockChanges());
    }
}
