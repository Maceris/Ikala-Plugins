package com.ikalagaming.factory.render;

import com.ikalagaming.factory.client.ClientWorld;
import com.ikalagaming.factory.render.looks.BlockLook;
import com.ikalagaming.factory.render.looks.BlockLooks;
import com.ikalagaming.factory.sim.Orientation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.graphics.EffectHandle;
import com.ikalagaming.graphics.EmitterHandle;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.LightHandle;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Lights and particle effects of blocks whose looks give them, like fire: a point light for each of
 * the nearest {@value #MAX_LIGHTS} within {@value #LIGHT_DISTANCE} m of the camera, flickering as
 * its look says, and emitters for the nearest {@value #MAX_EMITTERS} effects within {@value
 * #EFFECT_DISTANCE} m, so a village of torches doesn't fill the scene with particles. Which are
 * shown is chosen again a few times a second. Main thread only.
 */
@Slf4j
public final class BlockEffects implements ClientWorld.Listener, AutoCloseable {

    /** The most block lights shown at once. */
    public static final int MAX_LIGHTS = 256;

    /** How far from the camera block lights are shown, in meters. */
    public static final double LIGHT_DISTANCE = 48;

    /** The most block particle emitters shown at once. */
    public static final int MAX_EMITTERS = 32;

    /** How far from the camera block particle effects are shown, in meters. */
    public static final double EFFECT_DISTANCE = 24;

    /**
     * How often the shown lights and effects are chosen again, in nanoseconds: 4 times a second.
     */
    private static final long CHOOSE_NANOS = 250_000_000L;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /** The plugin's graphics. */
    private final GraphicsContext graphics;

    /** The blocks' looks, for their effect files. */
    private final BlockLooks looks;

    /** Where the lights and effects are. */
    private final EffectSources sources;

    /** The lights shown, by source. */
    private final Map<EffectSources.Source, LightHandle> lights = new HashMap<>();

    /** The sources whose lights flicker, among {@link #lights}, to walk every frame. */
    private final List<EffectSources.Source> flickering = new ArrayList<>();

    /** Those sources' lights, in the same order. */
    private final List<LightHandle> flickeringLights = new ArrayList<>();

    /** The emitters shown, by source. */
    private final Map<EffectSources.Source, EmitterHandle> emitters = new HashMap<>();

    /** Loaded effects by name; empty for ones that couldn't be loaded. */
    private final Map<String, Optional<EffectHandle>> effects = new HashMap<>();

    /** Whether chunks changed since the lights and effects were last chosen. */
    private boolean changed;

    /** When the lights and effects were last chosen, or 0 for never. */
    private long chosenAt;

    /**
     * Block effects.
     *
     * @param graphics The plugin's graphics.
     * @param looks The blocks' looks.
     * @param states The block states, which say how each block is turned.
     */
    public BlockEffects(
            @NonNull GraphicsContext graphics,
            @NonNull BlockLooks looks,
            @NonNull StateTable states) {
        this.graphics = graphics;
        this.looks = looks;
        sources =
                new EffectSources(
                        new EffectSources.Looks() {
                            /** Each block's look with effects, or empty. */
                            private final Map<String, Optional<BlockLook>> found = new HashMap<>();

                            @Override
                            public BlockLook look(@NonNull Block block) {
                                return found.computeIfAbsent(
                                                block.getName(),
                                                name ->
                                                        looks.look(name)
                                                                .filter(BlockLook::hasEffects))
                                        .orElse(null);
                            }

                            @Override
                            public Orientation orientation(@NonNull Block block) {
                                final int id = states.id(block);
                                return id == StateTable.UNKNOWN
                                        ? Orientation.IDENTITY
                                        : states.orientation(id);
                            }

                            @Override
                            public String form(@NonNull Block block) {
                                final int id = states.id(block);
                                return id == StateTable.UNKNOWN ? null : states.form(id);
                            }
                        });
    }

    @Override
    public void chunkAdded(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        sources.chunkAdded(pos, chunk);
        changed = true;
    }

    @Override
    public void chunkRemoved(@NonNull ChunkPos pos) {
        sources.chunkRemoved(pos);
        changed = true;
    }

    /**
     * Choose again which lights and effects are shown, when it is time or the blocks changed, and
     * flicker the lights.
     *
     * @param camera Where the camera is.
     * @param nanos The time, from {@link System#nanoTime()}.
     */
    public void update(@NonNull Vector3dc camera, long nanos) {
        if (graphics.isClosed()) {
            return;
        }
        if (changed || chosenAt == 0 || nanos - chosenAt >= CHOOSE_NANOS) {
            choose(camera);
            changed = false;
            chosenAt = nanos;
        }
        final double seconds = nanos / NANOS_PER_SECOND;
        for (int i = 0; i < flickering.size(); ++i) {
            final EffectSources.Source source = flickering.get(i);
            final BlockLook.Light light = source.light();
            graphics.lights()
                    .setIntensity(
                            flickeringLights.get(i),
                            (float)
                                    (light.intensity()
                                            * EffectSources.flicker(
                                                    seconds, source.seed(), light.flicker())));
        }
    }

    /**
     * Show the nearest lights and effects, removing those no longer among them.
     *
     * @param camera Where the camera is.
     */
    private void choose(@NonNull Vector3dc camera) {
        final List<EffectSources.Source> nearLights =
                EffectSources.nearest(
                        sources.all(),
                        true,
                        camera.x(),
                        camera.y(),
                        camera.z(),
                        LIGHT_DISTANCE,
                        MAX_LIGHTS);
        final Set<EffectSources.Source> keepLights = new HashSet<>(nearLights);
        lights.entrySet()
                .removeIf(
                        entry -> {
                            if (keepLights.contains(entry.getKey())) {
                                return false;
                            }
                            graphics.lights().remove(entry.getValue());
                            return true;
                        });
        flickering.clear();
        flickeringLights.clear();
        for (EffectSources.Source source : nearLights) {
            final LightHandle light = lights.computeIfAbsent(source, this::place);
            if (source.light().flicker() > 0) {
                flickering.add(source);
                flickeringLights.add(light);
            }
        }

        final List<EffectSources.Source> nearEffects =
                EffectSources.nearest(
                        sources.all(),
                        false,
                        camera.x(),
                        camera.y(),
                        camera.z(),
                        EFFECT_DISTANCE,
                        MAX_EMITTERS);
        final Set<EffectSources.Source> keepEffects = new HashSet<>(nearEffects);
        emitters.entrySet()
                .removeIf(
                        entry -> {
                            if (keepEffects.contains(entry.getKey())) {
                                return false;
                            }
                            graphics.particles().stop(entry.getValue());
                            return true;
                        });
        for (EffectSources.Source source : nearEffects) {
            if (!emitters.containsKey(source)) {
                final EffectHandle effect = effect(source.effect().effect());
                final EmitterHandle emitter =
                        effect == null
                                ? null
                                : graphics.particles()
                                        .spawn(
                                                effect,
                                                new Vector3d(
                                                        source.worldX(),
                                                        source.worldY(),
                                                        source.worldZ()));
                // Kept even when null, so a missing effect isn't tried every time
                emitters.put(source, emitter);
            }
        }
    }

    /**
     * Place a source's light.
     *
     * @param source The source.
     * @return The light's handle.
     */
    private LightHandle place(@NonNull EffectSources.Source source) {
        final BlockLook.Light light = source.light();
        return graphics.lights()
                .point(
                        new Vector3d(source.worldX(), source.worldY(), source.worldZ()),
                        new Vector3f(
                                (float) light.red(), (float) light.green(), (float) light.blue()),
                        (float) light.intensity(),
                        light.range() > 0 ? (float) light.range() : Float.NaN);
    }

    /**
     * An effect, loaded the first time it is asked for.
     *
     * @param name The effect's name.
     * @return The effect, or null if it is missing or can't be loaded, which is logged once.
     */
    private EffectHandle effect(@NonNull String name) {
        return effects.computeIfAbsent(name, this::loadEffect).orElse(null);
    }

    /**
     * Load an effect's file.
     *
     * @param name The effect's name.
     * @return The effect, or empty.
     */
    private Optional<EffectHandle> loadEffect(@NonNull String name) {
        final Optional<Path> file = looks.effectFile(name);
        if (file.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(graphics.particles().loadEffect(file.get()));
        } catch (RuntimeException e) {
            log.warn("Couldn't load the particle effect {}", file.get(), e);
            return Optional.empty();
        }
    }

    /**
     * How many block lights are shown.
     *
     * @return The count.
     */
    public int lightCount() {
        return lights.size();
    }

    /**
     * How many block particle emitters are shown.
     *
     * @return The count, leaving out effects that couldn't be loaded.
     */
    public int emitterCount() {
        return (int) emitters.values().stream().filter(Objects::nonNull).count();
    }

    /** Remove every light and emitter, and unload the effects. */
    @Override
    public void close() {
        if (!graphics.isClosed()) {
            lights.values().forEach(graphics.lights()::remove);
            emitters.values().forEach(graphics.particles()::stop);
            effects.values().forEach(found -> found.ifPresent(graphics.particles()::unloadEffect));
        }
        lights.clear();
        flickering.clear();
        flickeringLights.clear();
        emitters.clear();
        effects.clear();
    }
}
