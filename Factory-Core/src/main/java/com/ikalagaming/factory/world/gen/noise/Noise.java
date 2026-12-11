package com.ikalagaming.factory.world.gen.noise;

import com.ikalagaming.factory.world.gen.density.Interval;

import java.util.List;

/**
 * A deterministic noise field. Channels are in [-1, 1] unless {@link #range(int)} says otherwise,
 * like the distances subdivision noise gives. Subdivision noise gives several channels; simplex has
 * one, {@value #VALUE_CHANNEL}.
 */
public interface Noise {
    /** The channel every noise has. */
    String VALUE_CHANNEL = "value";

    /**
     * The noise at a point.
     *
     * @param channel Which channel, an index into {@link #channels()}.
     * @param x The x coordinate, in blocks.
     * @param y The y coordinate, in blocks. Ignored by 2D noise.
     * @param z The z coordinate, in blocks.
     * @return The value, from -1 to 1.
     */
    double sample(int channel, double x, double y, double z);

    /**
     * The values a channel can take anywhere.
     *
     * @param channel Which channel, an index into {@link #channels()}.
     * @return The range; from -1 to 1 unless the noise says otherwise.
     */
    default Interval range(int channel) {
        return Interval.UNIT;
    }

    /**
     * Whether the noise ignores y.
     *
     * @return True for 2D noise.
     */
    boolean is2D();

    /**
     * The channels it gives.
     *
     * @return The channel names.
     */
    List<String> channels();
}
