package com.ikalagaming.converter.noise;

/**
 * The hashing every generated texture and model is built on: a seed and a lattice point give the
 * same bits on every run and machine. Changing these changes every texture and field, so they don't
 * change.
 */
public final class Hash {
    /** Not made. */
    private Hash() {}

    /**
     * Mix bits thoroughly (SplitMix64's finalizer).
     *
     * @param value The bits.
     * @return Mixed bits.
     */
    public static long mix(long value) {
        long z = value + 0x9e3779b97f4a7c15L;
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    /**
     * Bits as a number from 0 up to 1.
     *
     * @param bits The bits.
     * @return The top 24 bits as a fraction, 0 to just under 1.
     */
    public static float unit(long bits) {
        return (bits >>> 40) / (float) (1L << 24);
    }
}
