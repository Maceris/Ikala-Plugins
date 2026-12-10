package com.ikalagaming.factory.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.render.looks.BlockLook;
import com.ikalagaming.factory.sim.Orientation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.World;

import lombok.NonNull;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for {@link EffectSources} and the light and effects of {@link BlockLook}. */
class TestEffectSources {

    /** A fire-like look: a light and two effects. */
    private static final String FIRE_LOOK =
            "{model:\"test:block/fire\", light:{color:[D;1.0, 0.5, 0.25], intensity:100.0F,"
                    + " range:12.0F, flicker:0.3F, at:[I;8, 6, 8]},"
                    + " effects:[N;{effect:\"test:flames\", at:[I;8, 2, 8]},"
                    + " {effect:\"test:smoke\"}]}";

    /** The fire block. */
    private static final Block FIRE = new Block("test:fire", null);

    /** A block with no effects. */
    private static final Block STONE = new Block("test:stone", null);

    /**
     * Looks where only {@link #FIRE} has effects, turned as given.
     *
     * @param turn How every block is turned.
     * @return The looks.
     */
    private static EffectSources.Looks looks(Orientation turn) {
        final BlockLook fire = BlockLook.parse(FIRE_LOOK).orElseThrow();
        return new EffectSources.Looks() {
            @Override
            public BlockLook look(@NonNull Block block) {
                return FIRE.equals(block) ? fire : null;
            }

            @Override
            public Orientation orientation(@NonNull Block block) {
                return turn;
            }
        };
    }

    /** A look's light and effects read with their defaults. */
    @Test
    void testParse() {
        final BlockLook look = BlockLook.parse(FIRE_LOOK).orElseThrow();
        assertTrue(look.hasEffects());
        final BlockLook.Light light = look.light();
        assertNotNull(light);
        assertEquals(0.5, light.green(), 1e-6);
        assertEquals(100, light.intensity(), 1e-6);
        assertEquals(12, light.range(), 1e-6);
        assertEquals(0.3, light.flicker(), 1e-6);
        assertEquals(new BlockLook.Point(8, 6, 8), light.at());
        assertEquals(2, look.effects().size());
        assertEquals("test:flames", look.effects().get(0).effect());
        assertEquals(new BlockLook.Point(8, 2, 8), look.effects().get(0).at());
        // Left out, an effect comes from the middle of the cell
        assertEquals(new BlockLook.Point(8, 8, 8), look.effects().get(1).at());

        final BlockLook plain = BlockLook.parse("{model:\"test:block/cube\"}").orElseThrow();
        assertNull(plain.light());
        assertTrue(plain.effects().isEmpty());
        // A light with no intensity gives none
        assertNull(BlockLook.parse("{light:{range:4.0F}}").orElseThrow().light());
    }

    /** A chunk's sources are found where its blocks are, and go when the chunk or block does. */
    @Test
    void testChunk() {
        final EffectSources sources = new EffectSources(looks(Orientation.IDENTITY));
        final Chunk chunk = new Chunk(World.AIR, "test:plains");
        chunk.setBlock(1, 2, 3, FIRE);
        chunk.setBlock(4, 4, 4, STONE);
        final ChunkPos pos = new ChunkPos(1, 0, -1);
        sources.chunkAdded(pos, chunk);
        final List<EffectSources.Source> found = sources.all().iterator().next();
        assertEquals(3, found.size());
        final EffectSources.Source light = found.getFirst();
        assertNotNull(light.light());
        assertEquals(17 + 0.5, light.worldX(), 1e-9);
        assertEquals(2 + 6 / 16.0, light.worldY(), 1e-9);
        assertEquals(-16 + 3 + 0.5, light.worldZ(), 1e-9);

        // Changed again without the fire, the chunk has none
        chunk.setBlock(1, 2, 3, World.AIR);
        sources.chunkAdded(pos, chunk);
        assertTrue(sources.all().isEmpty());

        chunk.setBlock(1, 2, 3, FIRE);
        sources.chunkAdded(pos, chunk);
        sources.chunkRemoved(pos);
        assertTrue(sources.all().isEmpty());
    }

    /** A place in the cell turns with the block about the cell's middle. */
    @Test
    void testTurned() {
        final BlockLook.Point north = new BlockLook.Point(8, 8, 2);
        final double[] same = EffectSources.inWorld(north, Orientation.IDENTITY, 0, 0, 0);
        assertEquals(0.5, same[0], 1e-9);
        assertEquals(2 / 16.0, same[2], 1e-9);
        // A half turn about up puts it against the south side
        final double[] half = EffectSources.inWorld(north, Orientation.aboutUp(2), 0, 0, 0);
        assertEquals(0.5, half[0], 1e-9);
        assertEquals(0.5, half[1], 1e-9);
        assertEquals(14 / 16.0, half[2], 1e-9);
    }

    /**
     * Only the nearest sources of the kind asked for within the distance are kept, nearest first.
     */
    @Test
    void testNearest() {
        final EffectSources sources = new EffectSources(looks(Orientation.IDENTITY));
        final Chunk chunk = new Chunk(World.AIR, "test:plains");
        for (int x = 0; x < World.CHUNK_SIZE; ++x) {
            chunk.setBlock(x, 0, 0, FIRE);
        }
        sources.chunkAdded(new ChunkPos(0, 0, 0), chunk);
        final List<EffectSources.Source> lights =
                EffectSources.nearest(sources.all(), true, 0, 0, 0, 100, 4);
        assertEquals(4, lights.size());
        for (int i = 0; i < lights.size(); ++i) {
            assertNotNull(lights.get(i).light());
            assertEquals(i, lights.get(i).x());
        }
        final List<EffectSources.Source> effects =
                EffectSources.nearest(sources.all(), false, 0, 0, 0, 100, 1000);
        assertEquals(2 * World.CHUNK_SIZE, effects.size());
        assertTrue(effects.stream().allMatch(source -> source.effect() != null));
        // Within 3 m of the first: the fires at x 0, 1 and 2
        assertEquals(3, EffectSources.nearest(sources.all(), true, 0, 0, 0, 3, 100).size());
    }

    /** A form with its own light and effects shows them in place of the look's. */
    @Test
    void testFormLight() {
        final BlockLook torch =
                BlockLook.parse(
                                "{model:\"test:block/floor\", forms:{floor:{model:\"test:block/floor\"},"
                                        + " wall:{model:\"test:block/wall\", light:{intensity:30.0F,"
                                        + " at:[I;8, 13, 5]}, effects:[N;]}},"
                                        + " light:{intensity:30.0F, at:[I;8, 13, 8]},"
                                        + " effects:[N;{effect:\"test:smoke\"}]}")
                        .orElseThrow();
        assertEquals(new BlockLook.Point(8, 13, 8), torch.lightOf(OrientKind.FLOOR).at());
        assertEquals(new BlockLook.Point(8, 13, 5), torch.lightOf(OrientKind.WALL).at());
        assertEquals(1, torch.effectsOf(OrientKind.FLOOR).size());
        assertTrue(torch.effectsOf(OrientKind.WALL).isEmpty());

        final Block wall = new Block("test:torch", null);
        final EffectSources sources =
                new EffectSources(
                        new EffectSources.Looks() {
                            @Override
                            public BlockLook look(@NonNull Block block) {
                                return wall.equals(block) ? torch : null;
                            }

                            @Override
                            public Orientation orientation(@NonNull Block block) {
                                return Orientation.aboutUp(1);
                            }

                            @Override
                            public String form(@NonNull Block block) {
                                return OrientKind.WALL;
                            }
                        });
        final Chunk chunk = new Chunk(World.AIR, "test:plains");
        chunk.setBlock(0, 0, 0, wall);
        sources.chunkAdded(new ChunkPos(0, 0, 0), chunk);
        final List<EffectSources.Source> found = sources.all().iterator().next();
        assertEquals(1, found.size());
        // Turned a quarter to face east, the flame 3/16 m in from the wall is 3/16 m west of the
        // cell's east side
        assertEquals(1 - 5 / 16.0, found.getFirst().worldX(), 1e-9);
        assertEquals(0.5, found.getFirst().worldZ(), 1e-9);
    }

    /** A flicker stays between the dimmest it may be and full, and differs from place to place. */
    @Test
    void testFlicker() {
        assertEquals(1, EffectSources.flicker(1.5, 7, 0), 0);
        double lowest = 1;
        double highest = 0;
        boolean differs = false;
        for (int i = 0; i < 1000; ++i) {
            final double seconds = i * 0.013;
            final double share = EffectSources.flicker(seconds, 7, 0.3);
            assertTrue(share >= 0.7 - 1e-9 && share <= 1 + 1e-9, "flicker " + share);
            lowest = Math.min(lowest, share);
            highest = Math.max(highest, share);
            differs |= Math.abs(share - EffectSources.flicker(seconds, 8, 0.3)) > 1e-3;
        }
        assertTrue(highest - lowest > 0.15, "flickers by " + (highest - lowest));
        assertTrue(differs);
    }
}
