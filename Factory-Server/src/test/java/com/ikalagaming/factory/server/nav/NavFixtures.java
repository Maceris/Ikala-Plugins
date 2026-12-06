package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.World;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Test worlds drawn as text, and the test blocks they use; nothing from the game's content.
 *
 * <p>A world file has a line {@code y N} before each layer, then one row of characters per z from
 * 0, one character per x from 0. {@code #} lines before the first layer are comments. Cells not
 * drawn are air.
 */
final class NavFixtures {

    /** Stone, full. */
    static final Block STONE = new Block("t:stone", null);

    /** A slab on the bottom half. */
    static final Block SLAB = new Block("t:slab", null);

    /** A slab on the top half. */
    static final Block UPPER_SLAB = new Block("t:upper_slab", null);

    /** A block from 7/16 up to the top: a ceiling 1/16 lower than an upper slab. */
    static final Block LOW_CEILING = new Block("t:low_ceiling", null);

    /** Water. */
    static final Block WATER = new Block("t:water", null);

    /** A cobweb. */
    static final Block COBWEB = new Block("t:cobweb", null);

    /** The name of stairs, which face some way. */
    static final String STAIRS = "t:stairs";

    /** Stairs as they face north: a slab and the north half of the top. */
    static final BlockShape STAIRS_SHAPE = BlockShape.of(0, 0, 0, 16, 8, 16, 0, 8, 0, 16, 16, 8);

    /** The test blocks' cells. */
    static final NavBlocks BLOCKS =
            NavBlocks.of(
                    Map.of(
                            STONE.getName(),
                            BlockShape.FULL,
                            SLAB.getName(),
                            BlockShape.of(0, 0, 0, 16, 8, 16),
                            UPPER_SLAB.getName(),
                            BlockShape.of(0, 8, 0, 16, 16, 16),
                            LOW_CEILING.getName(),
                            BlockShape.of(0, 7, 0, 16, 16, 16),
                            WATER.getName(),
                            BlockShape.EMPTY,
                            COBWEB.getName(),
                            BlockShape.EMPTY,
                            STAIRS,
                            STAIRS_SHAPE),
                    Map.of(WATER.getName(), Medium.FLUID, COBWEB.getName(), Medium.THICK));

    /** Every test block, for random worlds. */
    static final List<Block> ALL =
            List.of(
                    World.AIR,
                    STONE,
                    SLAB,
                    UPPER_SLAB,
                    LOW_CEILING,
                    WATER,
                    COBWEB,
                    stairs("north"),
                    stairs("east"),
                    stairs("south"),
                    stairs("west"));

    /** Not made. */
    private NavFixtures() {}

    /**
     * Stairs facing a way.
     *
     * @param facing The facing.
     * @return The block.
     */
    static Block stairs(String facing) {
        final Node state = new Node();
        state.add(BlockShapes.KEY_FACING, facing);
        return new Block(STAIRS, state);
    }

    /**
     * The block a character draws.
     *
     * @param c The character.
     * @return The block.
     */
    private static Block block(char c) {
        return switch (c) {
            case '.' -> World.AIR;
            case '#' -> STONE;
            case '_' -> SLAB;
            case '^' -> UPPER_SLAB;
            case 'v' -> LOW_CEILING;
            case '~' -> WATER;
            case '*' -> COBWEB;
            case 'n' -> stairs("north");
            case 'e' -> stairs("east");
            case 's' -> stairs("south");
            case 'w' -> stairs("west");
            default -> throw new IllegalArgumentException("No block is drawn as " + c);
        };
    }

    /**
     * A chunk of air.
     *
     * @return The chunk.
     */
    static Chunk air() {
        return new Chunk(World.AIR, "t:plain");
    }

    /**
     * Read a drawn world into the chunk at the origin and its 26 neighbors, all air but what is
     * drawn.
     *
     * @param name The file's name in the test resources' {@code nav} folder.
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> world(String name) {
        final Map<ChunkPos, Chunk> chunks = new HashMap<>();
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    chunks.put(new ChunkPos(dx, dy, dz), air());
                }
            }
        }
        try (InputStream in = NavFixtures.class.getResourceAsStream("/nav/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("No fixture " + name);
            }
            final BufferedReader reader =
                    new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            Integer y = null;
            int z = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("y ")) {
                    y = Integer.parseInt(line.substring(2).trim());
                    z = 0;
                    continue;
                }
                if (y == null || line.isBlank()) {
                    continue;
                }
                for (int x = 0; x < line.length(); ++x) {
                    set(chunks, x, y, z, block(line.charAt(x)));
                }
                ++z;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return chunks;
    }

    /**
     * Set a block in a set of chunks.
     *
     * @param chunks The chunks.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param block The block.
     */
    static void set(Map<ChunkPos, Chunk> chunks, int x, int y, int z, Block block) {
        chunks.get(ChunkPos.containing(x, y, z))
                .setBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE),
                        block);
    }

    /**
     * Build the origin chunk's summary.
     *
     * @param chunks The chunks.
     * @return The summary.
     */
    static NavChunk build(Map<ChunkPos, Chunk> chunks) {
        return NavBuilder.build(new ChunkPos(0, 0, 0), 1, chunks::get, BLOCKS);
    }

    /**
     * A view of the origin chunk's summary alone: every other chunk is solid to it.
     *
     * @param chunks The chunks.
     * @return The view.
     */
    static NavView view(Map<ChunkPos, Chunk> chunks) {
        final NavChunk origin = build(chunks);
        return new NavView(pos -> pos.equals(origin.pos()) ? origin : null);
    }
}
