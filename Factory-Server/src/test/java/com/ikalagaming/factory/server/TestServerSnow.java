package com.ikalagaming.factory.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.SnowCover;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Tests for snow building up on the server. */
class TestServerSnow {

    private static final Block STONE = new Block("t:stone", null);

    private static final BlockShapes SHAPES = BlockShapes.of(Map.of("t:stone", BlockShape.FULL));

    private static final Weather.Climates COLD = new Weather.Climates(Set.of("t:cold"), Set.of());

    /** A world of loaded chunks: ground at y 0 with open chunks above, in one column. */
    private final Map<ChunkPos, Chunk> chunks = new HashMap<>();

    /** Changes made, and whether each was to be saved. */
    private final Map<ChunkPos, Boolean> saved = new HashMap<>();

    private TestServerSnow() {
        final Chunk ground = new Chunk(World.AIR, "t:cold");
        for (int z = 0; z < World.CHUNK_SIZE; ++z) {
            for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                ground.setBlock(x, 0, z, STONE);
            }
        }
        chunks.put(new ChunkPos(0, 0, 0), ground);
        chunks.put(new ChunkPos(0, 1, 0), new Chunk(World.AIR, "t:cold"));
    }

    private void upkeep(ServerSnow snow) {
        snow.upkeep(
                Set.copyOf(chunks.keySet()),
                pos -> Optional.ofNullable(chunks.get(pos)),
                COLD,
                (pos, levels, save) -> {
                    final Chunk copy = chunks.get(pos).copy();
                    copy.setSnowLevels(levels);
                    chunks.put(pos, copy);
                    saved.merge(pos, save, Boolean::logicalOr);
                });
    }

    private int level() {
        return chunks.get(new ChunkPos(0, 0, 0)).getSnow(4, 1, 4);
    }

    @Test
    void testStepsOwedBySnowfall() {
        final ServerSnow snow = new ServerSnow(SHAPES);
        for (int i = 0; i < ServerSnow.TICKS_PER_STEP - 1; ++i) {
            snow.tick(1);
        }
        assertEquals(0, snow.stepsOwed());
        snow.tick(1);
        assertEquals(1, snow.stepsOwed());
        for (int i = 0; i < 2 * ServerSnow.TICKS_PER_STEP; ++i) {
            snow.tick(0.5f);
        }
        assertEquals(2, snow.stepsOwed());
    }

    @Test
    void testSettlesThenRises() {
        final ServerSnow snow = new ServerSnow(SHAPES);
        upkeep(snow);
        assertEquals(SnowCover.NATURAL_DEPTH, level());
        // Settling alone isn't saved
        assertFalse(saved.get(new ChunkPos(0, 0, 0)));
        // Snow trodden lower rises again a step a sweep while snow falls
        final Chunk trodden = chunks.get(new ChunkPos(0, 0, 0)).copy();
        trodden.setSnow(4, 1, 4, 2);
        chunks.put(new ChunkPos(0, 0, 0), trodden);
        upkeep(snow);
        assertEquals(2, level());
        for (int i = 0; i < ServerSnow.TICKS_PER_STEP; ++i) {
            snow.tick(1);
        }
        upkeep(snow);
        assertEquals(3, level());
        assertTrue(saved.get(new ChunkPos(0, 0, 0)));
        assertEquals(0, snow.stepsOwed());
    }

    @Test
    void testSnowUnderANewBlockGoes() {
        // Open sky over the chunk the roof goes in, so the sky over the roof is known
        chunks.put(new ChunkPos(0, 2, 0), new Chunk(World.AIR, "t:cold"));
        final ServerSnow snow = new ServerSnow(SHAPES);
        upkeep(snow);
        final Chunk roofed = chunks.get(new ChunkPos(0, 1, 0)).copy();
        roofed.setBlock(4, 5, 4, STONE);
        chunks.put(new ChunkPos(0, 1, 0), roofed);
        upkeep(snow);
        assertEquals(0, level());
        // The chunk already settled, so the new roof gathers snow only as it falls
        assertEquals(0, chunks.get(new ChunkPos(0, 1, 0)).getSnow(4, 6, 4));
        for (int i = 0; i < ServerSnow.TICKS_PER_STEP; ++i) {
            snow.tick(1);
        }
        upkeep(snow);
        assertEquals(1, chunks.get(new ChunkPos(0, 1, 0)).getSnow(4, 6, 4));
    }
}
