package com.ikalagaming.graphics.benchmark;

import com.ikalagaming.graphics.GraphicsContext;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

/**
 * Snow building up, from the {@code .snowRise=after,blend,steps} option: that many seconds after
 * every section is resident, the gate's surfaces grow that many steps deeper, one by default, and
 * every section with them is baked again, their tops easing to the new height over the blend time,
 * in seconds.
 */
@Slf4j
final class GateSnowRise {

    /** The gate's graphics. */
    private final GraphicsContext graphics;

    /** The run's options. */
    private final GateOptions options;

    /** The run's sections and surfaces. */
    private final GateWorld world;

    /** When every section was resident, from {@link System#nanoTime()}, 0 before. */
    private long start;

    /** Whether the snow rose already. */
    private boolean risen;

    /**
     * Watch for the time to raise the snow.
     *
     * @param graphics The gate's graphics.
     * @param options The run's options.
     * @param world The run's sections and surfaces.
     */
    GateSnowRise(
            @NonNull GraphicsContext graphics,
            @NonNull GateOptions options,
            @NonNull GateWorld world) {
        this.graphics = graphics;
        this.options = options;
        this.world = world;
    }

    /**
     * Raise the snow once its time comes, if the option asks for it. Render thread.
     *
     * @param resident Whether every section has a bake drawn, so a rise eases from what is shown
     *     rather than coming in already risen.
     */
    void step(boolean resident) {
        final String value = options.get("snowRise");
        final GateSurfaces surfaces = world.getSurfaces();
        if (value == null || risen || surfaces == null || !resident) {
            return;
        }
        final long now = System.nanoTime();
        if (start == 0) {
            start = now;
        }
        final String[] parts = value.split(",");
        final double after = Double.parseDouble(parts[0].trim());
        if ((now - start) / 1e9 < after) {
            return;
        }
        risen = true;
        final float blend = parts.length > 1 ? Float.parseFloat(parts[1].trim()) : 0;
        graphics.surfaces().setBlendTime(surfaces.material(), blend);
        surfaces.raise(parts.length > 2 ? Integer.parseInt(parts[2].trim()) : 1);
        final int count = world.rebakeSurfaces();
        log.info(
                "Gate benchmark raised the snow to {} m, baking {} sections again, easing over {} s",
                surfaces.depthMeters(),
                count,
                blend);
    }
}
