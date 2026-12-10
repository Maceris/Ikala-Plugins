package com.ikalagaming.graphics.vulkan;

/**
 * The sizes of the bloom chain's levels, see {@code bloom.comp} and {@link BloomChain}.
 *
 * <p>Level 0 is half the scene's size, rounded up, and each level after that halves again, rounded
 * up, so every scene pixel is under some texel: {@code size(L) = ceil(size / 2^(L + 1))}. The chain
 * stops at {@link #MAX_LEVELS}, or before a level would be under {@link #MIN_LEVEL_SIZE} texels on
 * its short side.
 */
public final class BloomMath {

    /**
     * The most levels. The widest blur reaches about {@code 2^(MAX_LEVELS + 1)} pixels, a fifth of
     * a 1080 pixel high screen at 7.
     */
    public static final int MAX_LEVELS = 7;

    /** The fewest texels a level has on its short side. */
    public static final int MIN_LEVEL_SIZE = 4;

    /**
     * The size of a level along one axis.
     *
     * @param size The scene's size along that axis, in pixels.
     * @param level The level.
     * @return How many texels the level has along that axis, at least 1.
     */
    public static int levelSize(int size, int level) {
        final int divisor = 1 << (level + 1);
        return Math.max(1, (size + divisor - 1) / divisor);
    }

    /**
     * How many levels a scene of a size gets.
     *
     * @param width The scene's width, in pixels.
     * @param height The scene's height, in pixels.
     * @return The level count, at least 1 for any scene at least a pixel in size, 0 otherwise.
     */
    public static int levelCount(int width, int height) {
        if (width <= 0 || height <= 0) {
            return 0;
        }
        int levels = 1;
        while (levels < MAX_LEVELS
                && Math.min(levelSize(width, levels), levelSize(height, levels))
                        >= MIN_LEVEL_SIZE) {
            ++levels;
        }
        return levels;
    }

    /** Private constructor so this class is not instantiated. */
    private BloomMath() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
