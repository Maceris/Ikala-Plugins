package com.ikalagaming.graphics;

import com.ikalagaming.graphics.input.InputAction;
import com.ikalagaming.graphics.input.KeyBinding;
import com.ikalagaming.graphics.overlay.DebugSection;
import com.ikalagaming.graphics.scene.debug.DebugLabel;
import com.ikalagaming.graphics.scene.debug.DebugShape;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.graphics.vulkan.VulkanInstance;
import com.ikalagaming.plugins.Plugin;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * A plugin's view of the graphics system. Everything created through a context is owned by it, and
 * is released when its plugin is unloaded. Get one from {@link GraphicsManager#forPlugin(String)}.
 *
 * <p>A context belongs to one loaded instance of a plugin. Once that instance is unloaded the
 * context is closed, and using it throws {@link IllegalStateException}. A reloaded plugin gets a
 * new context, even if the unload is still being processed, so its resources are never released
 * along with the old ones.
 */
@Slf4j
public final class GraphicsContext {

    /** Counts contexts, to give each one a unique owner key. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    /**
     * The name of the plugin this context belongs to.
     *
     * @return The plugin name.
     */
    @Getter private final String owner;

    /**
     * The key resources created through this context are tracked under. Unique to this context, so
     * a reloaded plugin's resources are tracked separately from the old instance's.
     *
     * @return The owner key.
     */
    @Getter private final String ownerKey;

    /**
     * The loaded plugin instance this context belongs to. Weak, so that the context never keeps an
     * unloaded plugin's classes alive. Holds null if the plugin wasn't loaded when the context was
     * created.
     */
    private final WeakReference<Plugin> plugin;

    /** Texture loading and releasing for this context. */
    private final Textures textures;

    /** Mesh registering and releasing for this context. */
    private final Meshes meshes;

    /** Placing models in the scene for this context. */
    private final Instances instances;

    /** Preview views for this context. */
    private final Previews previews;

    /** Places point lights and spotlights for this plugin. */
    private final Lights lights;

    /** The medium volumes API for this plugin. */
    private final Media media;

    /** The particles API for this plugin. */
    private final Particles particles;

    /** The water API for this plugin. */
    private final Water water;

    /** The sections API for this plugin. */
    private final Sections sections;

    /** The soft surfaces API for this plugin. */
    private final Surfaces surfaces;

    /** The level of detail API. */
    private final Lods lods;

    /** The skins API, see {@link #skins()}. */
    private final Skins skins;

    /** Debug shape drawing for this context. */
    private final DebugDraw debug;

    /** Retained UI for this context. */
    private final UI ui;

    /** What runs every frame, see {@link #addFrameTask}. */
    private final List<Runnable> frameTasks = new CopyOnWriteArrayList<>();

    /** What runs after every reading of the keys, see {@link #addInputTask}. */
    private final List<Runnable> inputTasks = new CopyOnWriteArrayList<>();

    /** Whether the plugin was unloaded. */
    private volatile boolean closed;

    /**
     * Create a context for a plugin.
     *
     * @param owner The plugin name.
     * @param plugin The loaded plugin instance, or null if it isn't loaded.
     */
    GraphicsContext(@NonNull String owner, @Nullable Plugin plugin) {
        this.owner = owner;
        ownerKey = owner + "#" + NEXT_ID.incrementAndGet();
        this.plugin = new WeakReference<>(plugin);
        textures = new Textures(this);
        meshes = new Meshes(this);
        instances = new Instances(this);
        previews = new Previews(this);
        lights = new Lights(this);
        media = new Media(this);
        particles = new Particles(this);
        water = new Water(this);
        sections = new Sections(this);
        surfaces = new Surfaces(this);
        lods = new Lods(this);
        skins = new Skins(this);
        debug = new DebugDraw(this);
        ui = new UI(this, GraphicsManager::getUiManager);
        closed = false;
    }

    /**
     * Load and release textures owned by this plugin.
     *
     * @return The textures API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Textures textures() {
        checkOpen();
        return textures;
    }

    /**
     * Register and release meshes owned by this plugin.
     *
     * @return The meshes API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Meshes meshes() {
        checkOpen();
        return meshes;
    }

    /**
     * Place models in the scene, owned by this plugin.
     *
     * @return The instances API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Instances instances() {
        checkOpen();
        return instances;
    }

    /**
     * Make preview views, small scenes drawn into their own textures, owned by this plugin.
     *
     * @return The previews API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Previews previews() {
        checkOpen();
        return previews;
    }

    /**
     * Place point lights and spotlights in the scene, owned by this plugin.
     *
     * @return The lights API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Lights lights() {
        checkOpen();
        return lights;
    }

    /**
     * Place medium volumes, like smoke, fog banks and steam, in the scene, owned by this plugin.
     *
     * @return The media API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Media media() {
        checkOpen();
        return media;
    }

    /**
     * Place particle emitters, like smoke, sparks and dust, in the scene, owned by this plugin.
     *
     * @return The particles API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Particles particles() {
        checkOpen();
        return particles;
    }

    /**
     * Place water, as height-field tiles of a surface and what the water holds, owned by this
     * plugin.
     *
     * @return The water API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Water water() {
        checkOpen();
        return water;
    }

    /**
     * Bake sections of terrain from many placements, owned by this plugin.
     *
     * @return The sections API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Sections sections() {
        checkOpen();
        return sections;
    }

    /**
     * Press prints into soft surfaces near the camera, and set how fast they fill back in.
     *
     * @return The surfaces API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Surfaces surfaces() {
        checkOpen();
        return surfaces;
    }

    /**
     * Draw level of detail worlds, owned by this plugin.
     *
     * @return The level of detail API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Lods lods() {
        checkOpen();
        return lods;
    }

    /**
     * Register skinned meshes and place posed instances of them, like characters, owned by this
     * plugin.
     *
     * @return The skins API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public Skins skins() {
        checkOpen();
        return skins;
    }

    /**
     * How long each part of a frame took over the last {@link FrameTimings#WINDOW} frames, as
     * Graphics Debug shows them, for measuring. Safe from any thread.
     *
     * @return The GPU total, CPU and frame interval first, then each GPU stage, in milliseconds;
     *     none if the renderer isn't running.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public List<FrameTimings.Timing> frameTimings() {
        checkOpen();
        VulkanInstance renderer = GraphicsManager.getRenderInstance();
        if (renderer == null || renderer.getState().frameTimings == null) {
            return List.of();
        }
        return renderer.getState().frameTimings.snapshot();
    }

    /**
     * Draw wireframe shapes into the scene for debugging, owned by this plugin.
     *
     * @return The debug drawing API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public DebugDraw debug() {
        checkOpen();
        return debug;
    }

    /**
     * Build and show retained UI owned by this plugin.
     *
     * @return The UI API for this plugin.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public UI ui() {
        checkOpen();
        return ui;
    }

    /**
     * Run a change on the render thread, unless the plugin has unloaded by then, see {@link
     * UI#postIfOpen}. It is here too, as {@link #ui()} can't be asked for once the plugin unloaded.
     *
     * @param change The change.
     */
    public void postIfOpen(@NonNull Runnable change) {
        ui.postIfOpen(change);
    }

    /**
     * Hand every debug shape this context wants drawn in a view this frame to a consumer. Render
     * thread only.
     *
     * @param viewID The view being drawn, 0 for the world.
     * @param consumer Receives each shape.
     */
    void collectDebugShapes(int viewID, @NonNull Consumer<DebugShape> consumer) {
        if (!closed) {
            debug.collect(viewID, consumer);
        }
    }

    /**
     * Hand every debug label this context wants drawn this frame to a consumer. Render thread only.
     *
     * @param consumer Receives each label.
     */
    void collectDebugLabels(@NonNull Consumer<DebugLabel> consumer) {
        if (!closed) {
            debug.collectLabels(consumer);
        }
    }

    /**
     * Add a section to the debug overlay, or get the one this plugin already added with that ID. It
     * goes when the plugin unloads.
     *
     * @param id The section's ID, unique in the overlay.
     * @param title Its heading.
     * @param order Where it goes; lower comes first. The Graphics plugin's own sections are at 900
     *     and up.
     * @param open Whether it starts expanded.
     * @return The section, to fill in.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public DebugSection debugSection(
            @NonNull String id, @NonNull String title, int order, boolean open) {
        checkOpen();
        return GraphicsManager.getDebugOverlay().section(ownerKey, id, title, order, open);
    }

    /**
     * Register something players do with a key, so they can rebind it on the Controls screen. Ask
     * {@link GraphicsManager#getControls()} whether it is held or pressed. Removed when the plugin
     * unloads; the player's binding for it is kept.
     *
     * @param action The action.
     * @throws IllegalStateException If the plugin was unloaded.
     * @throws IllegalArgumentException If another plugin registered the same ID.
     */
    public void registerAction(@NonNull InputAction action) {
        checkOpen();
        GraphicsManager.getControls().register(ownerKey, action);
    }

    /**
     * Have another plugin's action start on another key, such as when a game needs that key itself.
     * Undone when this plugin unloads.
     *
     * @param id The action's ID.
     * @param binding The key.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public void moveDefaultKey(@NonNull String id, @NonNull KeyBinding binding) {
        checkOpen();
        GraphicsManager.getControls().moveDefault(ownerKey, id, binding);
    }

    /**
     * Run something on the render thread every frame, before the frame is built, whether or not the
     * GUI is drawn: per-frame work that belongs to no window, like keeping a shown character in
     * step with an editor's state. Removed when the plugin unloads.
     *
     * @param task The task, run until removed.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public void addFrameTask(@NonNull Runnable task) {
        checkOpen();
        frameTasks.add(task);
    }

    /**
     * Stop running a frame task. Nothing happens if it isn't running.
     *
     * @param task The task.
     */
    public void removeFrameTask(@NonNull Runnable task) {
        frameTasks.remove(task);
    }

    /**
     * Run something on the render thread each time the keys were read, which can be more often than
     * frames are drawn. Only here is every press seen, as {@link
     * com.ikalagaming.graphics.input.Controls#wasPressed} is over by the next reading. Removed when
     * the plugin unloads.
     *
     * @param task The task, run until removed.
     * @throws IllegalStateException If the plugin was unloaded.
     */
    public void addInputTask(@NonNull Runnable task) {
        checkOpen();
        inputTasks.add(task);
    }

    /**
     * Stop running an input task. Nothing happens if it isn't running.
     *
     * @param task The task.
     */
    public void removeInputTask(@NonNull Runnable task) {
        inputTasks.remove(task);
    }

    /** Run the frame tasks. */
    void runFrameTasks() {
        run(frameTasks);
    }

    /** Run the input tasks. */
    void runInputTasks() {
        run(inputTasks);
    }

    /** Run tasks, each on its own, so one failing doesn't stop the rest. */
    private void run(@NonNull List<Runnable> tasks) {
        // Most frames have none, so no iterator is made for them
        if (closed || tasks.isEmpty()) {
            return;
        }
        for (Runnable task : tasks) {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("A task of {} failed", ownerKey, e);
            }
        }
    }

    /**
     * Whether the plugin was unloaded, which makes the context unusable.
     *
     * @return True if the context is closed.
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Whether this context belongs to a specific loaded instance of its plugin.
     *
     * @param instance The plugin instance that is loaded now, or null if none is.
     * @return True if the context was created for that instance.
     */
    boolean belongsTo(@Nullable Plugin instance) {
        return plugin.get() == instance;
    }

    /** Mark the context as unusable, because the plugin was unloaded. */
    void close() {
        closed = true;
        debug.release();
    }

    /**
     * Make sure the context can still be used.
     *
     * @throws IllegalStateException If the plugin was unloaded.
     */
    void checkOpen() {
        if (closed) {
            throw new IllegalStateException(
                    "The graphics context for " + owner + " was closed when it unloaded");
        }
    }
}
