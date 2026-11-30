package com.ikalagaming.graphics.ui;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.GuardedDraw;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.Style;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.automation.UiAutomation;
import com.ikalagaming.graphics.ui.spec.NodeTypes;
import com.ikalagaming.graphics.ui.spec.ObservableList;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.SpecLoader;
import com.ikalagaming.graphics.ui.spec.UiSpec;
import com.ikalagaming.graphics.ui.style.ActiveTheme;
import com.ikalagaming.graphics.ui.style.Theme;
import com.ikalagaming.graphics.ui.style.ThemeLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector2f;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Holds every shown surface and draws them each frame. Surfaces are owned by the graphics context
 * of the plugin that showed them, and are removed when that plugin unloads.
 *
 * <p>The surfaces are only touched on the render thread. Other threads post changes, which run at
 * the start of the next {@link #draw()}.
 */
@Slf4j
public class UiManager {

    /**
     * A shown surface and who owns it.
     *
     * @param owner The context of the plugin that showed it.
     * @param surface The surface.
     */
    private record Entry(@NonNull GraphicsContext owner, @NonNull Surface surface) {}

    /** Shown surfaces by ID, in the order they were added. Render thread only. */
    private final Map<String, Entry> surfaces = new LinkedHashMap<>();

    /** Changes posted from any thread, run at the start of the next frame. */
    private final Queue<Runnable> pending = new ConcurrentLinkedQueue<>();

    /**
     * Actions fired by nodes while drawing, run by {@link #dispatchEvents()}. Render thread only.
     */
    private final List<Runnable> events = new ArrayList<>();

    /**
     * A theme or theme extension and who supplied it.
     *
     * @param owner The context of the plugin that supplied it.
     * @param theme The theme.
     */
    private record OwnedTheme(@NonNull GraphicsContext owner, @NonNull Theme theme) {}

    /** The variant used when the screen is taller than it is wide. */
    public static final String VARIANT_PORTRAIT = "portrait";

    /** The variant used when the screen is small, measured in UI units. */
    public static final String VARIANT_COMPACT = "compact";

    /** Below this many UI units on its shorter side, the screen counts as compact. */
    static final float COMPACT_SIZE = 720;

    /** The theme used when no plugin has chosen one. */
    private final Theme defaultTheme;

    /** The theme a plugin chose to replace the default, or null. Render thread only. */
    private OwnedTheme themeOverride;

    /** Plugins' own tokens and classes, layered on the theme in order. Render thread only. */
    private final List<OwnedTheme> extensions = new ArrayList<>();

    /** Whether the theme or its extensions changed since the active theme was made. */
    private boolean themeChanged = true;

    /** The theme in use, with its variants. Render thread only. */
    private ActiveTheme activeTheme = ActiveTheme.EMPTY;

    /**
     * A tool and the context that registered it.
     *
     * @param owner The registering context.
     * @param tool The tool.
     */
    private record OwnedTool(@NonNull GraphicsContext owner, @NonNull Tool tool) {}

    /** The tools plugins offer, in registration order. Render thread only. */
    private final List<OwnedTool> tools = new ArrayList<>();

    /** The tools, for menus to bind to. */
    private final ObservableList<Tool> toolList = new ObservableList<>();

    /** Node types UI specs can use. Safe from any thread. */
    private final NodeTypes nodeTypes = new NodeTypes();

    /** Open UI specs. Render thread only. */
    private final List<SpecInstance> specs = new ArrayList<>();

    /** When each open spec's files were last changed, for hot reload. Render thread only. */
    private final Map<SpecInstance, Map<Path, Long>> specStamps = new HashMap<>();

    /** Whether open specs are rebuilt when their files change. */
    private volatile boolean hotReload;

    /** When to next check spec files for changes, in nanoseconds. */
    private long nextReloadCheck;

    /** How often spec files are checked for changes, in nanoseconds. */
    private static final long RELOAD_INTERVAL = 1_000_000_000L;

    /** Lays out the surfaces. */
    private final LayoutEngine engine = new LayoutEngine();

    /**
     * Draws one surface, given what to draw with before each run, so drawing every surface each
     * frame makes no lambda. Render thread.
     */
    private static final class SurfaceDraw implements Runnable {
        /** The surface. */
        private Surface surface;

        /** The usable area of the screen. */
        private RectFloat area;

        /** Details about the frame. */
        private UiFrame frame;

        /** The layout engine. */
        private LayoutEngine engine;

        /**
         * Set what to draw, to run next.
         *
         * @param surface The surface.
         * @param area The usable area of the screen.
         * @param frame Details about the frame.
         * @param engine The layout engine.
         * @return This, to run.
         */
        SurfaceDraw of(Surface surface, RectFloat area, UiFrame frame, LayoutEngine engine) {
            this.surface = surface;
            this.area = area;
            this.frame = frame;
            this.engine = engine;
            return this;
        }

        @Override
        public void run() {
            try {
                surface.draw(area, frame, engine);
            } finally {
                // Held only while drawing, so an unloaded plugin's surface isn't kept
                surface = null;
                area = null;
                frame = null;
                engine = null;
            }
        }
    }

    /** Adds an event to run after the frame, kept rather than made each frame. */
    private final java.util.function.Consumer<Runnable> eventAdder = this::addEvent;

    /**
     * The surfaces as an array, in the order added, or null after they change: walked twice a
     * frame, where the map would make an iterator each time. Render thread.
     */
    private Entry[] surfaceArray;

    /** No surfaces. */
    private static final Entry[] NO_SURFACES = {};

    /**
     * The surfaces, copied after they last changed.
     *
     * @return The surfaces in the order added.
     */
    private Entry[] surfaceArray() {
        Entry[] current = surfaceArray;
        if (current == null) {
            current = surfaces.values().toArray(NO_SURFACES);
            surfaceArray = current;
        }
        return current;
    }

    /** The area surfaces are drawn in, set each frame. Render thread. */
    private final RectFloat drawArea = new RectFloat();

    /** The frame details last drawn with, reused while the layout context is the same. */
    private UiFrame lastFrame;

    /**
     * Add an event to run after the frame.
     *
     * @param event The event.
     */
    private void addEvent(Runnable event) {
        events.add(event);
    }

    /** Draws the surfaces, one at a time. */
    private final SurfaceDraw surfaceDraw = new SurfaceDraw();

    /** Drives the UI for tests and scripted checks. */
    private final UiAutomation automation = new UiAutomation(this);

    /** Measures text through IkGui, at any font size. */
    private final LayoutContext.TextMeasurer measurer =
            (text, fontPixels, out) -> {
                IkGui.pushFontSize(Math.max(1, Math.round(fontPixels)));
                Vector2f size = IkGui.calcTextSize(text);
                IkGui.popFont();
                out[0] = size.x;
                out[1] = size.y;
            };

    /** The screen's content scale, from the OS DPI setting. */
    private volatile float contentScale = 1;

    /** The user's UI scale setting. */
    private volatile float uiScale = 1;

    /** The last layout context, reused while nothing changes so layouts stay cached. */
    private LayoutContext lastContext;

    /** Create a manager that styles with the default theme bundled with graphics. */
    public UiManager() {
        this(ThemeLoader.loadDefault());
    }

    /**
     * Create a manager with a particular default theme.
     *
     * @param defaultTheme The theme used when no plugin has chosen one.
     */
    public UiManager(@NonNull Theme defaultTheme) {
        this.defaultTheme = defaultTheme;
    }

    /**
     * Drives the UI like a player would, for tests and scripted checks.
     *
     * @return The automation.
     */
    public UiAutomation getAutomation() {
        return automation;
    }

    /**
     * The theme used when no plugin has chosen one.
     *
     * @return The default theme.
     */
    public Theme getDefaultTheme() {
        return defaultTheme;
    }

    /**
     * Replace the theme, until the plugin that set it unloads or sets another. Render thread only;
     * other threads post this.
     *
     * @param owner The context of the plugin choosing the theme.
     * @param theme The theme, or null to go back to the default.
     */
    public void useTheme(@NonNull GraphicsContext owner, Theme theme) {
        themeOverride = theme == null ? null : new OwnedTheme(owner, theme);
        themeChanged = true;
    }

    /**
     * Add a plugin's own tokens and classes on top of the theme, until the plugin unloads. Render
     * thread only; other threads post this.
     *
     * @param owner The context of the plugin adding them.
     * @param extension A theme holding the tokens and classes.
     */
    public void addStyles(@NonNull GraphicsContext owner, @NonNull Theme extension) {
        extensions.add(new OwnedTheme(owner, extension));
        themeChanged = true;
    }

    /**
     * The theme in use this frame. Render thread only.
     *
     * @return The active theme.
     */
    public ActiveTheme getActiveTheme() {
        return activeTheme;
    }

    /**
     * Work out the theme for this frame, rebuilding it only when something changed.
     *
     * @param variants The variants that apply to the screen.
     * @return The active theme.
     */
    ActiveTheme activeTheme(Set<String> variants) {
        if (themeChanged || !activeTheme.getVariants().equals(variants)) {
            Theme theme = themeOverride != null ? themeOverride.theme() : defaultTheme;
            for (OwnedTheme extension : extensions) {
                theme = theme.with(extension.theme());
            }
            activeTheme = theme.activate(variants);
            themeChanged = false;
        }
        return activeTheme;
    }

    /**
     * The variants that apply to a screen.
     *
     * @param width The usable width, in pixels.
     * @param height The usable height, in pixels.
     * @param scale Pixels per UI unit.
     * @return The variants.
     */
    static Set<String> variantsFor(float width, float height, float scale) {
        // One of four fixed sets, as this is asked every frame
        final boolean portrait = height > width;
        final boolean compact = Math.min(width, height) / scale < COMPACT_SIZE;
        if (portrait) {
            return compact ? PORTRAIT_COMPACT : PORTRAIT;
        }
        return compact ? COMPACT : NO_VARIANTS;
    }

    /** No variants. */
    private static final Set<String> NO_VARIANTS = Set.of();

    /** Only portrait. */
    private static final Set<String> PORTRAIT = Set.of(VARIANT_PORTRAIT);

    /** Only compact. */
    private static final Set<String> COMPACT = Set.of(VARIANT_COMPACT);

    /** Portrait and compact. */
    private static final Set<String> PORTRAIT_COMPACT = Set.of(VARIANT_PORTRAIT, VARIANT_COMPACT);

    /**
     * Run a change on the render thread at the start of the next frame. Safe from any thread.
     *
     * @param change The change to make.
     */
    public void post(@NonNull Runnable change) {
        pending.add(change);
    }

    /**
     * Set the screen's content scale, which comes from the OS DPI setting.
     *
     * @param scale The content scale, where 1 is 96 DPI on Windows.
     */
    public void setContentScale(float scale) {
        contentScale = scale > 0 ? scale : 1;
    }

    /**
     * Set the user's UI scale, which multiplies the content scale.
     *
     * @param scale The UI scale, where 1 is the default size.
     */
    public void setUiScale(float scale) {
        uiScale = scale > 0 ? scale : 1;
    }

    /**
     * The node types UI specs can use.
     *
     * @return The registry.
     */
    public NodeTypes getNodeTypes() {
        return nodeTypes;
    }

    /**
     * Rebuild open specs when their files change, for editing UIs without restarting. Meant for
     * tools like the editor.
     *
     * @param enabled Whether to watch spec files.
     */
    public void setHotReload(boolean enabled) {
        hotReload = enabled;
    }

    /**
     * Show an opened spec. Render thread only; {@link SpecInstance#open} posts this.
     *
     * @param instance The spec instance.
     */
    public void addSpec(@NonNull SpecInstance instance) {
        if (instance.isClosed()) {
            return;
        }
        if (instance.getOwner().isClosed()) {
            instance.detach();
            return;
        }
        specs.add(instance);
        specStamps.put(instance, stamps(instance.getSpec()));
        add(instance.getOwner(), instance.getSurface());
    }

    /**
     * Remove a closed spec and its surface, if the surface is still the one shown. Render thread
     * only.
     *
     * @param instance The spec instance.
     * @param surface The surface it showed.
     */
    public void removeSpec(@NonNull SpecInstance instance, Surface surface) {
        specs.remove(instance);
        specStamps.remove(instance);
        if (surface != null) {
            Entry entry = surfaces.get(surface.getId());
            if (entry != null && entry.surface() == surface) {
                surfaces.remove(surface.getId());
                surfaceArray = null;
            }
        }
    }

    /**
     * Show the rebuilt surface of a reloaded spec in place of its old one. Render thread only.
     *
     * @param instance The spec instance.
     * @param old The surface it showed before.
     * @param next The surface to show now.
     */
    public void addSpecSurface(@NonNull SpecInstance instance, Surface old, @NonNull Surface next) {
        if (old != null && !old.getId().equals(next.getId())) {
            removeSpec(instance, old);
            specs.add(instance);
        }
        add(instance.getOwner(), next);
    }

    /**
     * A surface is no longer shown, so close any spec that showed it.
     *
     * @param surface The surface.
     */
    private void surfaceGone(Surface surface) {
        specs.removeIf(
                spec -> {
                    if (spec.shows(surface)) {
                        spec.detach();
                        specStamps.remove(spec);
                        return true;
                    }
                    return false;
                });
    }

    /**
     * Show a surface. Render thread only; other threads post this.
     *
     * @param owner The context of the plugin showing it.
     * @param surface The surface.
     */
    public void add(@NonNull GraphicsContext owner, @NonNull Surface surface) {
        if (owner.isClosed()) {
            log.debug("Not showing surface {}, {} has unloaded", surface.getId(), owner.getOwner());
            return;
        }
        surface.setVisible(true);
        Entry previous = surfaces.put(surface.getId(), new Entry(owner, surface));
        surfaceArray = null;
        if (previous != null && previous.surface() != surface) {
            surfaceGone(previous.surface());
            if (previous.owner().getOwner().equals(owner.getOwner())) {
                log.debug("Surface {} replaced by {}", surface.getId(), owner.getOwnerKey());
            } else {
                log.warn(
                        "Surface {} from {} replaced one from {}",
                        surface.getId(),
                        owner.getOwner(),
                        previous.owner().getOwner());
            }
        }
    }

    /**
     * Find a shown surface. Render thread only.
     *
     * @param id The surface ID.
     * @return The surface, or null if none with that ID is shown.
     */
    public Surface get(@NonNull String id) {
        Entry entry = surfaces.get(id);
        return entry == null ? null : entry.surface();
    }

    /**
     * Show or hide a surface without removing it. Render thread only.
     *
     * @param owner The context of the plugin asking, which must own the surface.
     * @param id The surface ID.
     * @param show Whether to draw it.
     */
    public void setVisible(@NonNull GraphicsContext owner, @NonNull String id, boolean show) {
        Entry entry = surfaces.get(id);
        if (entry != null && entry.owner() == owner) {
            entry.surface().setVisible(show);
        }
    }

    /**
     * Remove a surface. Render thread only.
     *
     * @param owner The context of the plugin asking, which must own the surface.
     * @param id The surface ID.
     */
    public void remove(@NonNull GraphicsContext owner, @NonNull String id) {
        Entry entry = surfaces.get(id);
        if (entry != null && entry.owner() == owner) {
            surfaces.remove(id);
            surfaceArray = null;
            surfaceGone(entry.surface());
        }
    }

    /**
     * Remove every surface a context owns, at the start of the next frame. Safe from any thread;
     * called when a plugin unloads.
     *
     * @param owner The context whose surfaces should go.
     */
    public void removeAllOwnedBy(@NonNull GraphicsContext owner) {
        // Right away, so no spec opened from now on can use the plugin's node types
        nodeTypes.removeAllOwnedBy(owner);
        post(
                () -> {
                    // Specs the plugin opened, and other plugins' specs built from its node types,
                    // which would otherwise keep its classes alive
                    for (SpecInstance spec : List.copyOf(specs)) {
                        boolean owned = spec.getOwner() == owner;
                        if (owned || spec.usesTypesFrom(owner)) {
                            if (!owned) {
                                log.info(
                                        "Closing UI spec {} from {}, it uses node types from {}",
                                        spec.getSpec().source(),
                                        spec.getOwner().getOwner(),
                                        owner.getOwner());
                            }
                            Surface surface = spec.getSurface();
                            spec.detach();
                            removeSpec(spec, surface);
                        }
                    }
                    automation.cancelAllOwnedBy(owner);
                    if (tools.removeIf(owned -> owned.owner() == owner)) {
                        publishTools();
                    }
                    if (themeOverride != null && themeOverride.owner() == owner) {
                        themeOverride = null;
                        themeChanged = true;
                    }
                    if (extensions.removeIf(extension -> extension.owner() == owner)) {
                        themeChanged = true;
                    }
                    int before = surfaces.size();
                    surfaces.values()
                            .removeIf(
                                    entry -> {
                                        if (entry.owner() == owner) {
                                            surfaceGone(entry.surface());
                                            return true;
                                        }
                                        return false;
                                    });
                    int removed = before - surfaces.size();
                    if (removed > 0) {
                        log.debug("Removed {} surfaces owned by {}", removed, owner.getOwnerKey());
                    }
                });
    }

    /**
     * Offer a tool, replacing any tool with the same ID. Render thread only; {@code UI} posts it.
     *
     * @param owner The registering context, which the tool goes away with.
     * @param tool The tool.
     */
    public void addTool(@NonNull GraphicsContext owner, @NonNull Tool tool) {
        tools.removeIf(owned -> owned.tool().id().equals(tool.id()));
        tools.add(new OwnedTool(owner, tool));
        publishTools();
    }

    /**
     * Withdraw a tool a context registered. Render thread only; {@code UI} posts it.
     *
     * @param owner The registering context.
     * @param id The tool's ID.
     */
    public void removeTool(@NonNull GraphicsContext owner, @NonNull String id) {
        if (tools.removeIf(owned -> owned.owner() == owner && owned.tool().id().equals(id))) {
            publishTools();
        }
    }

    /**
     * The tools plugins offer, for menus to bind to, like an editor's list of tools.
     *
     * @return The tools, updated as plugins register and unload them.
     */
    public ObservableList<Tool> getTools() {
        return toolList;
    }

    /** Tell menus the tools changed. */
    private void publishTools() {
        toolList.set(tools.stream().map(OwnedTool::tool).toList());
    }

    /**
     * How many surfaces are shown or hidden. Render thread only.
     *
     * @return The number of surfaces.
     */
    public int surfaceCount() {
        return surfaces.size();
    }

    /**
     * The surfaces being drawn, in the order they were added. Render thread only.
     *
     * @return The visible surfaces.
     */
    public List<Surface> getShownSurfaces() {
        final List<Surface> shown = new ArrayList<>();
        collectShown(shown);
        return shown;
    }

    /**
     * Put the surfaces being drawn into a list, after clearing it.
     *
     * @param shown Where to put them.
     */
    private void collectShown(List<Surface> shown) {
        shown.clear();
        if (surfaces.isEmpty()) {
            return;
        }
        for (Entry entry : surfaceArray()) {
            if (entry.surface().isVisible()) {
                shown.add(entry.surface());
            }
        }
    }

    /** The surfaces drawn this frame, kept for automation. Render thread. */
    private final List<Surface> shownScratch = new ArrayList<>();

    /** Run posted changes. Render thread only. */
    void runPending() {
        Runnable change;
        while ((change = pending.poll()) != null) {
            try {
                change.run();
            } catch (RuntimeException e) {
                log.warn("A posted UI change failed", e);
            }
        }
    }

    /**
     * Do what {@link #draw()} does for frames that build no GUI: run posted changes and let
     * automation runs advance, so frame waits and captures still finish. Steps that need a surface
     * on screen wait until the GUI is drawn again. Render thread only.
     */
    public void tickWithoutGui() {
        runPending();
        automation.afterDraw(List.of());
    }

    /**
     * Run posted changes, then lay out and submit every visible surface. Render thread only,
     * between IkGui's new frame and render.
     */
    public void draw() {
        runPending();
        drawSurfaces();
        // After submission, so automation sees where everything is this frame
        collectShown(shownScratch);
        automation.afterDraw(shownScratch);
    }

    /**
     * Whether every surface is hidden, so the scene can be seen, as a debugging aid. Their own
     * visibility is kept, and comes back when this is turned off.
     */
    private volatile boolean surfacesHidden;

    /**
     * Hide or show every surface at once, for looking at the scene behind them. Safe from any
     * thread.
     *
     * @param hidden Whether to hide them all.
     */
    public void setSurfacesHidden(boolean hidden) {
        surfacesHidden = hidden;
    }

    /**
     * Whether every surface is hidden.
     *
     * @return True if hidden by {@link #setSurfacesHidden(boolean)}.
     */
    public boolean isSurfacesHidden() {
        return surfacesHidden;
    }

    /** Lay out and submit every visible surface. */
    private void drawSurfaces() {
        if (hotReload) {
            checkSpecFiles();
        }
        final Viewport viewport = IkGui.getMainViewport();
        final float scale = contentScale * uiScale;
        // Kept current even with nothing shown, so a theme change is visible to readers at once
        final ActiveTheme theme =
                activeTheme(variantsFor(viewport.workSize.x, viewport.workSize.y, scale));
        if (surfaces.isEmpty() || surfacesHidden) {
            return;
        }
        final Style style = IkGui.getStyle();
        final LayoutContext context =
                context(
                        scale,
                        // The size fonts are pushed with, not the line height
                        IkGui.getFontSize(),
                        style.variable.framePadding.x,
                        style.variable.framePadding.y,
                        theme);
        final RectFloat area = drawArea;
        area.set(
                viewport.workPosition.x,
                viewport.workPosition.y,
                viewport.workPosition.x + viewport.workSize.x,
                viewport.workPosition.y + viewport.workSize.y);
        // The same frame details while the context stays the same, as they hold nothing else
        UiFrame frame = lastFrame;
        if (frame == null || frame.context() != context) {
            frame = new UiFrame(context, eventAdder, engine);
            lastFrame = frame;
        }
        for (Entry entry : surfaceArray()) {
            final Surface surface = entry.surface();
            if (surface.isVisible()
                    && !GuardedDraw.run(
                            entry.owner().getOwner(),
                            "Surface",
                            surface.getId(),
                            surfaceDraw.of(surface, area, frame, engine))) {
                // A plugin's drawing threw: hidden until it shows the surface again, so the error
                // isn't logged every frame
                surface.setVisible(false);
            }
        }
    }

    /**
     * How many specs are open. Render thread only.
     *
     * @return The number of open specs.
     */
    public int specCount() {
        return specs.size();
    }

    /** Rebuild open specs whose files changed, at most about once a second. */
    private void checkSpecFiles() {
        long now = System.nanoTime();
        if (now < nextReloadCheck) {
            return;
        }
        nextReloadCheck = now + RELOAD_INTERVAL;
        reloadChangedSpecs();
    }

    /** Rebuild open specs whose files changed. Render thread only. */
    public void reloadChangedSpecs() {
        // Checked first without making anything, as this runs every second and mostly finds none
        if (!anySpecChanged()) {
            return;
        }
        for (SpecInstance spec : List.copyOf(specs)) {
            UiSpec current = spec.getSpec();
            if (current.files().isEmpty()) {
                continue;
            }
            Map<Path, Long> latest = stamps(current);
            if (latest.equals(specStamps.get(spec))) {
                continue;
            }
            // Remember the new times either way, so a broken edit is only reported once
            specStamps.put(spec, latest);
            try {
                spec.reload(SpecLoader.load(current.files().getFirst()));
                specStamps.put(spec, stamps(spec.getSpec()));
                log.info("Reloaded UI spec {}", current.source());
            } catch (RuntimeException e) {
                log.warn("Could not reload UI spec {}: {}", current.source(), e.getMessage());
            }
        }
    }

    /**
     * When each of a spec's files was last changed.
     *
     * @param spec The spec.
     * @return Modification times by file, with -1 for a file that can't be read.
     */
    private Map<Path, Long> stamps(UiSpec spec) {
        Map<Path, Long> stamps = new HashMap<>();
        for (Path file : spec.files()) {
            stamps.put(file, modified(file));
        }
        return stamps;
    }

    /**
     * Whether any open spec's files changed since they were last read, found without making any
     * objects once each file has been seen.
     *
     * @return True if one did.
     */
    private boolean anySpecChanged() {
        for (int i = 0; i < specs.size(); ++i) {
            final SpecInstance spec = specs.get(i);
            final List<Path> files = spec.getSpec().files();
            final Map<Path, Long> known = specStamps.get(spec);
            if (known == null) {
                if (!files.isEmpty()) {
                    return true;
                }
                continue;
            }
            for (int f = 0; f < files.size(); ++f) {
                final Path file = files.get(f);
                final Long stamp = known.get(file);
                if (stamp == null || stamp != modified(file)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * When a file was last changed, through a kept {@link java.io.File}, which asks without making
     * objects as {@link Files#getLastModifiedTime} would.
     *
     * @param file The file.
     * @return The time in milliseconds, or -1 if it can't be read.
     */
    private long modified(Path file) {
        java.io.File asFile = specFiles.get(file);
        if (asFile == null) {
            asFile = file.toFile();
            specFiles.put(file, asFile);
        }
        final long time = asFile.lastModified();
        return time == 0 ? -1 : time;
    }

    /** Spec files as {@link java.io.File}s, kept for asking when they changed. Render thread. */
    private final Map<Path, java.io.File> specFiles = new HashMap<>();

    /**
     * Run the actions nodes fired while drawing, such as button clicks. Render thread only, outside
     * rendering, so actions can do things like load models.
     */
    public void dispatchEvents() {
        if (!events.isEmpty()) {
            List<Runnable> fired = new ArrayList<>(events);
            events.clear();
            for (Runnable action : fired) {
                try {
                    action.run();
                } catch (RuntimeException e) {
                    log.warn("A UI action failed", e);
                }
            }
        }
        // Automation runs finish after the actions their clicks fired
        automation.afterEvents();
    }

    /**
     * The layout context for this frame, reusing the last one if nothing changed, so that layouts
     * stay cached.
     *
     * @param scale Pixels per UI unit.
     * @param fontSize The default font size.
     * @param framePaddingX The frame padding, horizontally.
     * @param framePaddingY The frame padding, vertically.
     * @param theme The active theme.
     * @return The layout context.
     */
    private LayoutContext context(
            float scale,
            float fontSize,
            float framePaddingX,
            float framePaddingY,
            ActiveTheme theme) {
        // Compared field by field, so a frame like the last makes no context
        final LayoutContext last = lastContext;
        if (last != null
                && Float.compare(last.scale(), scale) == 0
                && Float.compare(last.fontSize(), fontSize) == 0
                && Float.compare(last.framePaddingX(), framePaddingX) == 0
                && Float.compare(last.framePaddingY(), framePaddingY) == 0
                && java.util.Objects.equals(last.text(), measurer)
                && java.util.Objects.equals(last.theme(), theme)) {
            return last;
        }
        lastContext =
                new LayoutContext(scale, fontSize, framePaddingX, framePaddingY, measurer, theme);
        return lastContext;
    }
}
