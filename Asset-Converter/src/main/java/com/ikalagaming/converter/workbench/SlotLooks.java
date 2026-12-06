package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.texgraph.Baker;
import com.ikalagaming.converter.texgraph.Evaluator;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureLibraries;
import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.TextureFilter;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.Textures;
import com.ikalagaming.graphics.graph.Material;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.lwjgl.system.MemoryUtil;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import javax.annotation.Nullable;

/**
 * What the model graph's 3D preview shows each slot with: a texture graph, whose first face's maps
 * are made in memory, or a material file. Texture graphs are made again in the background when
 * their file changes, and their pixels go into the same textures, so the preview changes without
 * the mesh being built again. Picks are file names relative to the model graph's file.
 */
@Slf4j
final class SlotLooks {
    /** How often picked files are checked for changes. */
    private static final long CHECK_NANOS = 1_000_000_000L;

    /** Uploads the maps. */
    private final Uploads textures;

    /** The time in nanoseconds. */
    private final LongSupplier clock;

    /** Where texture graphs are made. */
    private final Executor background;

    /** Each slot's pick, by slot name, relative to the graph's file. */
    private final Map<String, String> picks = new LinkedHashMap<>();

    /** Each texture graph slot's maps, by slot name. */
    private final Map<String, Maps> maps = new HashMap<>();

    /** Maps made in the background, to upload on the render thread. */
    private final Queue<Made> made = new ConcurrentLinkedQueue<>();

    /** Each picked file's change time when it was last read. */
    private final Map<Path, Long> modified = new HashMap<>();

    /** Texture graphs being made, so one isn't made twice at once. */
    private final Map<Path, Boolean> making = new ConcurrentHashMap<>();

    /** When files were last checked. */
    private long checked;

    /** Whether to check the files at the next update, whenever they were last checked. */
    private boolean checkNow = true;

    /** The last problem, for the properties panel. */
    private String problem = "";

    /**
     * A slot's maps on the GPU.
     *
     * @param color Base color, sRGB, or null.
     * @param normal The normal map, or null.
     * @param orm Occlusion, roughness and metallic, or null.
     */
    private record Maps(
            @Nullable TextureHandle color,
            @Nullable TextureHandle normal,
            @Nullable TextureHandle orm) {}

    /**
     * Maps a texture graph made.
     *
     * @param slot The slot.
     * @param file The texture graph.
     * @param maps Its maps, or null if it failed.
     * @param problem What went wrong, or empty.
     */
    private record Made(
            String slot, Path file, @Nullable Baker.Maps maps, @NonNull String problem) {}

    /** What the looks need of the GPU's textures, so tests can stand in for it. */
    interface Uploads {
        /**
         * Make a texture.
         *
         * @param pixels Its pixels, RGBA, rows from the top; copied before this returns.
         * @param format Its format.
         * @param width Its width.
         * @param height Its height.
         * @return The texture.
         */
        TextureHandle load(ByteBuffer pixels, Format format, int width, int height);

        /**
         * Replace a texture's pixels.
         *
         * @param texture The texture.
         * @param pixels Its new pixels, copied before this returns.
         */
        void update(TextureHandle texture, ByteBuffer pixels);

        /**
         * Whether a texture is still loaded.
         *
         * @param texture The texture.
         * @return True if it is.
         */
        boolean isValid(TextureHandle texture);

        /**
         * Release a texture.
         *
         * @param texture The texture, or null for none.
         */
        void release(@Nullable TextureHandle texture);

        /**
         * The GPU's textures, repeating and sampled as pixels, as block textures are.
         *
         * @param textures The textures.
         * @return Uploads into them.
         */
        static Uploads of(@NonNull Textures textures) {
            return new Uploads() {
                @Override
                public TextureHandle load(ByteBuffer pixels, Format format, int width, int height) {
                    return textures.load(
                            pixels,
                            format,
                            width,
                            height,
                            TextureWrap.REPEAT,
                            TextureFilter.PIXELS);
                }

                @Override
                public void update(TextureHandle texture, ByteBuffer pixels) {
                    textures.update(texture, pixels, 0, 0, texture.width(), texture.height());
                }

                @Override
                public boolean isValid(TextureHandle texture) {
                    return textures.isValid(texture);
                }

                @Override
                public void release(@Nullable TextureHandle texture) {
                    textures.release(texture);
                }
            };
        }
    }

    /**
     * Make the looks.
     *
     * @param textures Uploads the maps.
     * @param background Where texture graphs are made.
     */
    SlotLooks(@NonNull Textures textures, @NonNull Executor background) {
        this(Uploads.of(textures), background, System::nanoTime);
    }

    /**
     * Make the looks.
     *
     * @param textures Uploads the maps.
     * @param background Where texture graphs are made.
     * @param clock The time in nanoseconds.
     */
    SlotLooks(
            @NonNull Uploads textures, @NonNull Executor background, @NonNull LongSupplier clock) {
        this.textures = textures;
        this.background = background;
        this.clock = clock;
    }

    /**
     * Each slot's pick.
     *
     * @return The picks by slot name, relative to the graph's file.
     */
    Map<String, String> picks() {
        return Collections.unmodifiableMap(picks);
    }

    /**
     * The last problem making a slot's look.
     *
     * @return It, or empty.
     */
    String problem() {
        return problem;
    }

    /**
     * Pick what a slot shows.
     *
     * @param slot The slot.
     * @param file A texture graph or material, relative to the graph's file, or null for none.
     */
    void pick(@NonNull String slot, @Nullable String file) {
        if (file == null || file.isBlank()) {
            picks.remove(slot);
        } else {
            picks.put(slot, file.strip());
        }
        release(maps.remove(slot));
        modified.clear();
        checkNow = true;
    }

    /**
     * Pick every slot's look at once, as when a graph is opened.
     *
     * @param all The picks, by slot name.
     */
    void pickAll(@NonNull Map<String, String> all) {
        picks.clear();
        picks.putAll(all);
        for (Maps old : maps.values()) {
            release(old);
        }
        maps.clear();
        modified.clear();
        checkNow = true;
    }

    /**
     * Check the picked texture graphs for changes once a second, making changed ones again in the
     * background, and upload what is made. Render thread.
     *
     * @param folder The graph file's folder, or null for a graph not saved yet.
     * @return True if a slot has new textures, so the looks must be put on again; changed pixels in
     *     the same textures show by themselves.
     */
    boolean update(@Nullable Path folder) {
        boolean wearAgain = false;
        for (Made done = made.poll(); done != null; done = made.poll()) {
            making.remove(done.file());
            if (!done.problem().isEmpty()) {
                problem = done.slot() + ": " + done.problem();
            }
            if (!done.file().equals(resolve(folder, picks.get(done.slot())))) {
                // Picked again while it was being made
                continue;
            }
            final Maps old = maps.get(done.slot());
            final Maps updated = upload(old, done.maps());
            maps.put(done.slot(), updated);
            wearAgain |= !updated.equals(old);
        }
        final long now = clock.getAsLong();
        if (folder == null || !checkNow && now - checked < CHECK_NANOS) {
            return wearAgain;
        }
        checked = now;
        checkNow = false;
        for (Map.Entry<String, String> pick : picks.entrySet()) {
            final Path file = resolve(folder, pick.getValue());
            if (file == null || !file.getFileName().toString().endsWith(TextureGraph.SUFFIX)) {
                continue;
            }
            final long time;
            try {
                time = Files.getLastModifiedTime(file).toMillis();
            } catch (IOException e) {
                problem = pick.getKey() + ": can't read " + pick.getValue();
                continue;
            }
            final Long before = modified.put(file, time);
            if ((before == null || before != time) && making.putIfAbsent(file, true) == null) {
                final String slot = pick.getKey();
                background.execute(() -> made.add(make(slot, file)));
            }
        }
        return wearAgain;
    }

    /**
     * Put each slot's look on the 3D view's meshes of that slot. Render thread, with the model's
     * scene shown.
     *
     * @param view The 3D view.
     * @param folder The graph file's folder, or null for a graph not saved yet.
     */
    void wear(@NonNull SceneView view, @Nullable Path folder) {
        for (Map.Entry<String, String> pick : picks.entrySet()) {
            final Path file = resolve(folder, pick.getValue());
            if (file == null) {
                continue;
            }
            if (file.getFileName().toString().endsWith(TextureGraph.SUFFIX)) {
                final Maps shown = maps.get(pick.getKey());
                if (shown == null) {
                    continue;
                }
                final Material material = new Material();
                material.getBaseColor().set(1, 1, 1, 1);
                material.setTexture(shown.color());
                material.setNormalMap(shown.normal());
                material.setOcclusionRoughnessMetal(shown.orm());
                material.setPackedOcclusion(shown.orm() != null);
                view.wearOnMesh(pick.getKey(), material);
            } else {
                final Material material = view.openMaterial(file);
                if (material == null) {
                    problem = pick.getKey() + ": can't open " + pick.getValue();
                } else {
                    view.wearOnMesh(pick.getKey(), material);
                }
            }
        }
    }

    /**
     * A pick as a file.
     *
     * @param folder The graph file's folder.
     * @param pick The pick, relative to it.
     * @return The file, or null with no folder or pick.
     */
    private static @Nullable Path resolve(@Nullable Path folder, @Nullable String pick) {
        return folder == null || pick == null ? null : folder.resolve(pick).normalize();
    }

    /**
     * Make a texture graph's maps. Background thread.
     *
     * @param slot The slot.
     * @param file The texture graph.
     * @return The maps, or the problem.
     */
    private static Made make(String slot, Path file) {
        try {
            final TextureGraph graph = new TextureGraph(TextureLibraries.standard());
            final List<String> problems =
                    new ArrayList<>(
                            graph.read(
                                    Files.readString(file, StandardCharsets.UTF_8),
                                    file.getParent()));
            final Baker.Maps maps =
                    Baker.maps(
                            graph,
                            new Evaluator(graph.getLibrary()),
                            file.getParent(),
                            null,
                            problems);
            return new Made(slot, file, maps, maps == null ? String.join("; ", problems) : "");
        } catch (IOException | RuntimeException e) {
            log.warn("Could not make the maps of {}", file, e);
            return new Made(slot, file, null, e.getMessage() == null ? "failed" : e.getMessage());
        }
    }

    /**
     * Upload the first face's tile of each map, into the textures a slot had where the size fits.
     *
     * @param old The slot's textures, or null.
     * @param maps The maps, or null for none.
     * @return The textures.
     */
    private Maps upload(@Nullable Maps old, @Nullable Baker.Maps maps) {
        if (maps == null) {
            release(old);
            return new Maps(null, null, null);
        }
        final int left = maps.tiles().getFirst() * maps.tileWidth();
        final int width = maps.tileWidth();
        return new Maps(
                upload(old == null ? null : old.color(), maps.color(), left, width, true),
                upload(old == null ? null : old.normal(), maps.normal(), left, width, false),
                upload(old == null ? null : old.orm(), maps.orm(), left, width, false));
    }

    /**
     * Upload one tile of a map, into the texture it had if the size still fits.
     *
     * @param old The texture it had, or null.
     * @param image The map, or null for none.
     * @param left The tile's left edge.
     * @param width The tile's width.
     * @param srgb Whether it holds sRGB colors.
     * @return The texture, or null if there is no map.
     */
    private @Nullable TextureHandle upload(
            @Nullable TextureHandle old,
            @Nullable BufferedImage image,
            int left,
            int width,
            boolean srgb) {
        if (image == null) {
            textures.release(old);
            return null;
        }
        final int height = image.getHeight();
        // Freed here: loading and updating copy the pixels before they return
        final ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4);
        try {
            for (int y = 0; y < height; ++y) {
                for (int x = 0; x < width; ++x) {
                    final int argb = image.getRGB(left + x, y);
                    pixels.put((byte) (argb >> 16))
                            .put((byte) (argb >> 8))
                            .put((byte) argb)
                            .put((byte) (argb >>> 24));
                }
            }
            pixels.flip();
            final Format format = srgb ? Format.R8G8B8A8_SRGB : Format.R8G8B8A8_UNORM;
            if (old != null
                    && textures.isValid(old)
                    && old.width() == width
                    && old.height() == height
                    && old.format() == format) {
                textures.update(old, pixels);
                return old;
            }
            textures.release(old);
            return textures.load(pixels, format, width, height);
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    /**
     * Release a slot's textures.
     *
     * @param old The textures, or null.
     */
    private void release(@Nullable Maps old) {
        if (old != null) {
            textures.release(old.color());
            textures.release(old.normal());
            textures.release(old.orm());
        }
    }

    /** Release every slot's textures. */
    void close() {
        for (Maps old : maps.values()) {
            release(old);
        }
        maps.clear();
    }
}
