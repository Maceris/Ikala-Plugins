package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

import java.util.List;

/**
 * Where snow lies and how it builds up, shared by the server, which owns the levels, and clients,
 * which draw them (see the Snow design doc).
 *
 * <p>Snow lies in a position as a fill, around whatever block is there, on top of the block below
 * it. Falling snow passes through air and through blocks nothing collides with, like grass tufts
 * and torches, and stops at the first block with any collision. If that block's top face is solid,
 * the snow lies in the position above it, else it doesn't lie at all; fluids catch none. A position
 * holds snow only if the sky is open above it.
 *
 * <p>The server only knows the chunks near players, so the sky counts as open over a column of
 * positions if the highest loaded chunk above it is open all the way through there. A mountain
 * taller than the chunks loaded above a player gets no new snow until the player climbs it.
 */
public final class SnowCover {

    /** How deep snow lies once it has settled, in 1/16 m steps: half a meter. */
    public static final int NATURAL_DEPTH = 8;

    /** A position falling snow passes through, and may lie in. */
    static final byte PASSES = 0;

    /** A position that stops falling snow without holding any. */
    static final byte STOPS = 1;

    /** A position that stops falling snow and holds it on its top. */
    static final byte HOLDS = 2;

    /** Not made. */
    private SnowCover() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * How a block meets falling snow.
     *
     * @param shapes Every block's shape.
     * @param block The block.
     * @return {@link #PASSES}, {@link #STOPS} or {@link #HOLDS}.
     */
    static byte classify(@NonNull BlockShapes shapes, @NonNull Block block) {
        if (shapes.fluid(block)) {
            return STOPS;
        }
        final BlockShape shape = shapes.shape(block);
        if (shape.kind() == BlockShape.Kind.OPEN) {
            return PASSES;
        }
        return (shape.solidFaces() & (1 << Aim.UP)) != 0 ? HOLDS : STOPS;
    }

    /**
     * Whether a block holds snow on its top.
     *
     * @param shapes Every block's shape.
     * @param block The block.
     * @return True if its top face is solid and it isn't a fluid.
     */
    public static boolean holds(@NonNull BlockShapes shapes, @NonNull Block block) {
        return classify(shapes, block) == HOLDS;
    }

    /**
     * Whether snow can lie in a block's position: the block lets falling snow through.
     *
     * @param shapes Every block's shape.
     * @param block The block.
     * @return True for air and blocks nothing collides with, fluids aside.
     */
    public static boolean liesIn(@NonNull BlockShapes shapes, @NonNull Block block) {
        return classify(shapes, block) == PASSES;
    }

    /**
     * How each of a chunk's palette entries meets falling snow.
     *
     * @param shapes Every block's shape.
     * @param chunk The chunk.
     * @return One class per palette index.
     */
    private static byte[] classes(@NonNull BlockShapes shapes, @NonNull Chunk chunk) {
        final List<Block> palette = chunk.paletteBlocks();
        final byte[] classes = new byte[palette.size()];
        for (int i = 0; i < classes.length; ++i) {
            classes[i] = classify(shapes, palette.get(i));
        }
        return classes;
    }

    /**
     * Where snow can lie in a stack of loaded chunks, one above the other.
     *
     * @param shapes Every block's shape.
     * @param stack The chunks from the highest loaded down, with no gaps.
     * @return For each chunk of the stack, in order, whether snow can lie in each of its positions,
     *     in layout order.
     */
    public static boolean[][] lying(@NonNull BlockShapes shapes, @NonNull List<Chunk> stack) {
        final int size = World.CHUNK_SIZE;
        final boolean[][] lying = new boolean[stack.size()][];
        final byte[][] classes = new byte[stack.size()][];
        for (int i = 0; i < stack.size(); ++i) {
            lying[i] = new boolean[World.CHUNK_VOLUME];
            classes[i] = classes(shapes, stack.get(i));
        }
        if (stack.isEmpty()) {
            return lying;
        }
        for (int z = 0; z < size; ++z) {
            for (int x = 0; x < size; ++x) {
                column(stack, classes, lying, x, z);
            }
        }
        return lying;
    }

    /**
     * Find where snow lies in one column of positions through a stack.
     *
     * @param stack The chunks, highest first.
     * @param classes Each chunk's palette classes.
     * @param lying Where to mark it.
     * @param x The column's x within the chunks.
     * @param z The column's z within the chunks.
     */
    private static void column(
            @NonNull List<Chunk> stack, byte[][] classes, boolean[][] lying, int x, int z) {
        final int top = World.CHUNK_SIZE - 1;
        // The highest chunk must be open all the way through, for the sky to count as open
        final Chunk highest = stack.getFirst();
        for (int y = top; y >= 0; --y) {
            if (classes[0][highest.paletteIndex(x, y, z)] != PASSES) {
                return;
            }
        }
        for (int i = 1; i < stack.size(); ++i) {
            final Chunk chunk = stack.get(i);
            for (int y = top; y >= 0; --y) {
                final byte kind = classes[i][chunk.paletteIndex(x, y, z)];
                if (kind == PASSES) {
                    continue;
                }
                if (kind == HOLDS) {
                    // The position above, in this chunk or the one over it
                    if (y < top) {
                        lying[i][Chunk.index(x, y + 1, z)] = true;
                    } else {
                        lying[i - 1][Chunk.index(x, 0, z)] = true;
                    }
                }
                return;
            }
        }
    }

    /**
     * Whether a chunk of a stack can have its snow worked out for the first time: its sky is known,
     * because there is a loaded chunk above it, or it is the highest and open all through.
     *
     * @param shapes Every block's shape.
     * @param stack The chunks, highest first.
     * @param index The chunk's place in the stack.
     * @return True if its snow can settle.
     */
    public static boolean canSettle(
            @NonNull BlockShapes shapes, @NonNull List<Chunk> stack, int index) {
        return index > 0 || allPass(shapes, stack.getFirst());
    }

    /**
     * Whether every position of a chunk lets snow through.
     *
     * @param shapes Every block's shape.
     * @param chunk The chunk.
     * @return True if snow falls through all of it.
     */
    private static boolean allPass(@NonNull BlockShapes shapes, @NonNull Chunk chunk) {
        final byte[] classes = classes(shapes, chunk);
        boolean anyStops = false;
        for (byte kind : classes) {
            anyStops |= kind != PASSES;
        }
        if (!anyStops) {
            return true;
        }
        final int size = World.CHUNK_SIZE;
        for (int y = 0; y < size; ++y) {
            for (int z = 0; z < size; ++z) {
                for (int x = 0; x < size; ++x) {
                    if (classes[chunk.paletteIndex(x, y, z)] != PASSES) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * A chunk's snow after one look at it: snow where it can't lie goes; then, where it snows, a
     * chunk whose snow was never worked out settles to {@link #NATURAL_DEPTH} if {@code settle},
     * and snow rises a step if {@code rise}, up to that depth.
     *
     * @param chunk The chunk, not changed.
     * @param lying Where snow can lie in it, from {@link #lying}.
     * @param climates Where snow falls.
     * @param settle Whether its snow may be worked out for the first time.
     * @param rise Whether snow is falling, to rise a step.
     * @return The new levels, or null if they wouldn't change.
     */
    public static byte[] updated(
            @NonNull Chunk chunk,
            boolean @NonNull [] lying,
            Weather.@NonNull Climates climates,
            boolean settle,
            boolean rise) {
        final boolean fresh = !chunk.hasSnowLevels();
        if (fresh && !settle && !rise) {
            return null;
        }
        final byte[] levels = fresh ? new byte[World.CHUNK_VOLUME] : chunk.snowLevels();
        boolean changed = fresh && settle;
        final int size = World.CHUNK_SIZE;
        for (int y = 0; y < size; ++y) {
            for (int z = 0; z < size; ++z) {
                for (int x = 0; x < size; ++x) {
                    final int index = Chunk.index(x, y, z);
                    final int level = levels[index];
                    if (!lying[index]) {
                        if (level != 0) {
                            levels[index] = 0;
                            changed = true;
                        }
                        continue;
                    }
                    if (climates.in(chunk.getBiome(x, y, z)) != Weather.Falling.SNOW) {
                        continue;
                    }
                    int wanted = level;
                    if (fresh && settle) {
                        wanted = NATURAL_DEPTH;
                    } else if (rise && level < NATURAL_DEPTH) {
                        wanted = level + 1;
                    }
                    if (wanted != level) {
                        levels[index] = (byte) wanted;
                        changed = true;
                    }
                }
            }
        }
        return changed ? levels : null;
    }
}
