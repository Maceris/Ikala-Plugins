package com.ikalagaming.factory.render;

import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.graphics.EmitterHandle;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.scene.Clouds;
import com.ikalagaming.graphics.scene.ParticleEffect;
import com.ikalagaming.graphics.scene.ParticleSamples;
import com.ikalagaming.graphics.scene.Scene;

import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.function.Supplier;

/**
 * Shows the world's weather (see {@link Weather}): clouds under the physical sky by the cover and
 * the wind, rain or snow falling around the camera by what falls where it is, the sea's waves by
 * the wind and a storm's swell, and how fast footprints in snow fill in. Main thread only.
 *
 * <p>Light is left to the renderer, which is physically based: clouds shade the sun and the sky by
 * themselves, so an overcast day is dimmer and a storm darker without any change here.
 */
public final class WeatherLook implements AutoCloseable {

    /** How much faster clouds drift than the wind near the ground: winds aloft are stronger. */
    static final float CLOUD_WIND = 2;

    /** How much lower rain clouds' bases are than fair weather clouds', in meters. */
    static final float RAIN_BASE_DROP = 600;

    /** How much taller a storm's clouds grow, in meters. */
    static final float STORM_GROWTH = 2500;

    /** How much denser a storm's clouds are, as a share of fair weather clouds' density. */
    static final float STORM_DENSITY = 0.6f;

    /** Steps the cloud cover is set in, so the sky's light isn't captured again every frame. */
    static final float COVER_STEPS = 64;

    /** Meters the clouds' heights are set in. */
    static final float HEIGHT_STEP = 50;

    /** Falling rain and snow is left out below this, from 0 to 1. */
    static final float LEAST_FALLING = 0.02f;

    /** Steps the falling's strength is set in, so its effect isn't made again every frame. */
    static final float FALLING_STEPS = 16;

    /** How much of the wind falling rain takes sideways. */
    static final float RAIN_DRIFT = 0.5f;

    /** How fast rain falls, in meters a second, for tilting it by the wind. */
    static final float RAIN_SPEED = 9;

    /** Where the falling's box is centered, from the camera, in meters: a little above it. */
    private static final Vector3d FALLING_OFFSET = new Vector3d(0, 2, 0);

    /** The highest swell a storm raises on the open sea, in meters. */
    static final float STORM_SWELL = 4;

    /** A calm swell's period, in seconds. */
    static final float SWELL_PERIOD = 9;

    /** How much longer a storm's swell's period is, in seconds. */
    static final float STORM_PERIOD = 5;

    /** How fast footprints in snow fill in when no snow falls, in meters a second. */
    static final float CALM_REFILL = 0.0003f;

    /** How much faster they fill in the heaviest snow, in meters a second. */
    static final float SNOWFALL_REFILL = 0.012f;

    /** How long snow takes to rise to a new level, in seconds. */
    static final float SNOW_BLEND_SECONDS = 30;

    /** The plugin's graphics. */
    private final GraphicsContext graphics;

    /** The scene. */
    private final Scene scene;

    /** The water, whose sea state the weather sets; or null. */
    private final WaterRenderer water;

    /** The snow's material, made when first needed. */
    private final Supplier<Material> snowMaterial;

    /** The clouds the scene had before. */
    private final Clouds previousClouds;

    /** The clouds set last. */
    private Clouds clouds;

    /** What falls now, and how hard, as set last. */
    private Weather.Falling falling = Weather.Falling.NONE;

    /** The strength and wind the falling's effect was made for, in steps. */
    private int fallingKey = Integer.MIN_VALUE;

    /** What falls around the camera, or null. */
    private EmitterHandle emitter;

    /** The refill rate set last, or NaN before the first. */
    private float refill = Float.NaN;

    /**
     * Show the weather in a scene.
     *
     * @param graphics The plugin's graphics.
     * @param scene The scene.
     * @param water The water, or null.
     * @param snowMaterial The snow's material.
     */
    public WeatherLook(
            @NonNull GraphicsContext graphics,
            @NonNull Scene scene,
            WaterRenderer water,
            @NonNull Supplier<Material> snowMaterial) {
        this.graphics = graphics;
        this.scene = scene;
        this.water = water;
        this.snowMaterial = snowMaterial;
        previousClouds = scene.getClouds();
    }

    /**
     * Show the weather at a time.
     *
     * @param conditions The weather.
     * @param here What falls where the camera is.
     */
    public void update(Weather.@NonNull Conditions conditions, Weather.@NonNull Falling here) {
        updateClouds(conditions);
        updateFalling(conditions, here);
        if (water != null) {
            water.setSea(sea(conditions));
        }
        updateRefill(conditions, here);
    }

    /**
     * The clouds for the weather.
     *
     * @param conditions The weather.
     * @return The clouds.
     */
    static Clouds clouds(Weather.@NonNull Conditions conditions) {
        final float cover = Math.round(conditions.cover() * COVER_STEPS) / COVER_STEPS;
        final float bottom =
                stepped(Clouds.DEFAULT_BOTTOM - RAIN_BASE_DROP * conditions.precipitation());
        final float top = stepped(Clouds.DEFAULT_TOP + STORM_GROWTH * conditions.storm());
        final float density = Clouds.DEFAULT_DENSITY * (1 + STORM_DENSITY * conditions.storm());
        return new Clouds(
                cover,
                bottom,
                top,
                density,
                conditions.windX() * CLOUD_WIND,
                conditions.windZ() * CLOUD_WIND);
    }

    /**
     * A height in whole steps of {@link #HEIGHT_STEP}.
     *
     * @param meters The height.
     * @return It in steps.
     */
    private static float stepped(float meters) {
        return Math.round(meters / HEIGHT_STEP) * HEIGHT_STEP;
    }

    /**
     * Set the clouds, when they changed.
     *
     * @param conditions The weather.
     */
    private void updateClouds(Weather.@NonNull Conditions conditions) {
        final Clouds next = clouds(conditions);
        if (!next.equals(clouds)) {
            clouds = next;
            scene.setClouds(next);
        }
    }

    /**
     * The sea state for the weather: the wind over every water, and a storm's swell on the open
     * sea.
     *
     * @param conditions The weather.
     * @return The sea state.
     */
    static WaterRenderer.Sea sea(Weather.@NonNull Conditions conditions) {
        return new WaterRenderer.Sea(
                conditions.windSpeed(),
                conditions.windDirection(),
                STORM_SWELL * conditions.storm(),
                SWELL_PERIOD + STORM_PERIOD * conditions.storm());
    }

    /**
     * Make it rain or snow around the camera, as hard as the weather says, or stop.
     *
     * @param conditions The weather.
     * @param here What falls where the camera is.
     */
    private void updateFalling(
            Weather.@NonNull Conditions conditions, Weather.@NonNull Falling here) {
        final float strength = conditions.precipitation();
        final Weather.Falling wanted = strength < LEAST_FALLING ? Weather.Falling.NONE : here;
        final int steps = Math.round(strength * FALLING_STEPS);
        final int key =
                31 * (31 * steps + Math.round(conditions.windX())) + Math.round(conditions.windZ());
        if (wanted == falling && (wanted == Weather.Falling.NONE || key == fallingKey)) {
            return;
        }
        if (graphics.isClosed()) {
            return;
        }
        final ParticleEffect effect = fallingEffect(wanted, steps / FALLING_STEPS, conditions);
        if (effect == null) {
            stopFalling();
        } else if (emitter != null && wanted == falling && graphics.particles().isValid(emitter)) {
            graphics.particles().setEffect(emitter, effect);
        } else {
            stopFalling();
            emitter = graphics.particles().spawn(effect, FALLING_OFFSET);
        }
        falling = wanted;
        fallingKey = key;
    }

    /**
     * The effect of rain or snow falling around the camera.
     *
     * @param kind What falls.
     * @param strength How hard, 0 to 1.
     * @param conditions The weather, for its wind.
     * @return The effect, or null for none.
     */
    static ParticleEffect fallingEffect(
            Weather.@NonNull Falling kind, float strength, Weather.@NonNull Conditions conditions) {
        return switch (kind) {
            case NONE -> null;
            case RAIN -> {
                // Drops fall at their own speed, blown aside by the wind
                final Vector3f slant =
                        new Vector3f(
                                        conditions.windX() * RAIN_DRIFT,
                                        -RAIN_SPEED,
                                        conditions.windZ() * RAIN_DRIFT)
                                .normalize();
                yield ParticleSamples.RAIN.toBuilder()
                        .rate(ParticleSamples.RAIN.getRate() * strength)
                        .direction(slant)
                        .build();
            }
            case SNOW -> {
                // Flakes drift with the air: with a drag of 1, they move as fast as it does
                final ParticleEffect snow = ParticleSamples.SNOW;
                final Vector3f drift =
                        new Vector3f(
                                conditions.windX() * snow.getDrag(),
                                snow.getAcceleration().y(),
                                conditions.windZ() * snow.getDrag());
                yield snow.toBuilder().rate(snow.getRate() * strength).acceleration(drift).build();
            }
        };
    }

    /** Stop what falls around the camera. */
    private void stopFalling() {
        if (emitter != null && !graphics.isClosed()) {
            graphics.particles().stop(emitter);
        }
        emitter = null;
    }

    /**
     * Set how fast footprints in snow fill in: quickly while snow falls here, slowly when calm.
     *
     * @param conditions The weather.
     * @param here What falls where the camera is.
     */
    private void updateRefill(
            Weather.@NonNull Conditions conditions, Weather.@NonNull Falling here) {
        final float snowing = here == Weather.Falling.SNOW ? conditions.precipitation() : 0;
        final float rate = Math.round((CALM_REFILL + SNOWFALL_REFILL * snowing) * 1e5f) / 1e5f;
        if (rate == refill || graphics.isClosed()) {
            return;
        }
        final Material snow = snowMaterial.get();
        if (Float.isNaN(refill)) {
            graphics.surfaces().setBlendTime(snow, SNOW_BLEND_SECONDS);
        }
        graphics.surfaces().setRefillRate(snow, rate);
        refill = rate;
    }

    /** Stop the weather and put the scene's clouds back. */
    @Override
    public void close() {
        stopFalling();
        scene.setClouds(previousClouds);
        clouds = null;
        falling = Weather.Falling.NONE;
        fallingKey = Integer.MIN_VALUE;
    }
}
