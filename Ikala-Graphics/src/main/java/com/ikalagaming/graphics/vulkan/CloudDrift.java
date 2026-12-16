package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.scene.Clouds;

import org.joml.Vector2d;
import org.joml.Vector2dc;

/**
 * How far the clouds have drifted with their wind, added up frame by frame rather than worked out
 * as wind times time, so a wind that changes moves them on from where they are instead of jumping
 * them to where that wind would have taken them all along. Wrapped to the noises' period. Render
 * thread only.
 */
public final class CloudDrift {

    /** Nanoseconds a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /**
     * The longest step added at once, in seconds, so a pause doesn't fling the clouds across the
     * sky.
     */
    private static final double MAX_STEP_SECONDS = 0.25;

    /** The drift along x and z so far, in meters. */
    private static final Vector2d DRIFT = new Vector2d();

    /** When the drift was last added to, or 0 before the first time. */
    private static long driftedAt;

    /** Not made. */
    private CloudDrift() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * The drift now, adding the wind's since the last call.
     *
     * @param clouds The clouds, or null for none, which don't drift.
     * @return The drift along x and z, in meters; don't change or keep it.
     */
    public static Vector2dc now(Clouds clouds) {
        return advance(clouds, System.nanoTime());
    }

    /**
     * The drift at a time, adding the wind's since the last call.
     *
     * @param clouds The clouds, or null for none.
     * @param nanos The time, from {@link System#nanoTime()}.
     * @return The drift along x and z, in meters; don't change or keep it.
     */
    static Vector2dc advance(Clouds clouds, long nanos) {
        if (driftedAt != 0 && clouds != null) {
            final double seconds =
                    Math.clamp((nanos - driftedAt) / NANOS_PER_SECOND, 0, MAX_STEP_SECONDS);
            DRIFT.set(
                    CloudMath.wrap(DRIFT.x + clouds.windX() * seconds),
                    CloudMath.wrap(DRIFT.y + clouds.windZ() * seconds));
        }
        driftedAt = nanos;
        return DRIFT;
    }
}
