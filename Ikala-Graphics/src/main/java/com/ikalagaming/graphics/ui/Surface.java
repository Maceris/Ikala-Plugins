package com.ikalagaming.graphics.ui;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.IkGuiInternal;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.FocusedFlags;
import com.ikalagaming.graphics.gui.flags.PopupFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.style.ActiveTheme;
import com.ikalagaming.graphics.ui.style.ComputedStyle;
import com.ikalagaming.graphics.ui.style.Style;
import com.ikalagaming.graphics.ui.style.StyleKey;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector2f;

import java.util.List;
import javax.annotation.Nullable;

/**
 * The root of a piece of retained UI, drawn as one IkGui window. Its anchors and sizing place the
 * window on the screen, and its content is laid out inside the window.
 *
 * <p>Create surfaces through {@code GraphicsContext.ui()}, which owns them, so they are removed
 * when the plugin that made them unloads.
 */
public class Surface {

    /**
     * What every surface's IkGui window name starts its ID part with. IkGui makes a window's ID
     * from the part from {@code ###} on, so a panel's title can change without making a new window.
     */
    public static final String WINDOW_ID_PREFIX = "###ui/";

    /**
     * Window flags every surface uses. Surfaces are laid out in the main window, so they don't dock
     * or take part in docking.
     */
    private static final int BASE_FLAGS =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_COLLAPSE
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_SCROLLBAR
                    | WindowFlags.NO_SCROLL_WITH_MOUSE
                    | WindowFlags.NO_DOCKING;

    /**
     * The ID, unique among all surfaces. -- GETTER -- The ID.
     *
     * @return The ID, unique among all surfaces.
     */
    @Getter private final String id;

    /** The theme {@link #surfaceStyle} was computed with, or null. Render thread. */
    private @Nullable ActiveTheme styledBy;

    /** The classes {@link #surfaceStyle} was computed from. Render thread. */
    private @Nullable List<String> styledClasses;

    /** The inline style {@link #surfaceStyle} was computed from. Render thread. */
    private @Nullable Style styledInline;

    /** The surface's own computed style, kept while it stays the same. Render thread. */
    private @Nullable ComputedStyle surfaceStyle;

    /** The window's style pushes, kept while they stay the same. Render thread. */
    @Nullable private IkGuiStyler.Cached surfacePushes;

    /** Scratch for the window padding. Render thread. */
    private final Vector2f paddingScratch = new Vector2f();

    /** The IkGui window name, made once, as it is asked for every frame. */
    private final String windowName;

    /**
     * The root of the content. -- GETTER -- The root of the content.
     *
     * @return The content node.
     */
    @Getter private Node<?> content;

    /** Where the window sits on the screen. */
    private Anchors anchors = Anchors.center();

    /** How the window width is decided. */
    private Sizing width = Sizing.fit();

    /** How the window height is decided. */
    private Sizing height = Sizing.fit();

    /** How the window stacks with other windows. */
    private Layer layer = Layer.NORMAL;

    /** Whether the user can move the window. */
    private boolean movable;

    /** Extra IkGui window flags. */
    private int extraFlags;

    /**
     * Whether the surface gives up focus after a click, so neither it nor a child window like a
     * scroll area keeps the keyboard.
     */
    private boolean dropsFocus;

    /** The style classes, in order; later ones win. */
    private List<String> classes = List.of();

    /** The surface's own style, which wins over its classes. */
    private Style inline = Style.EMPTY;

    /**
     * Whether the surface is drawn. -- GETTER -- Whether the surface is drawn.
     *
     * @return True if it is shown.
     */
    @Getter private volatile boolean visible = true;

    /**
     * Create a surface with an empty column as its content.
     *
     * @param id The ID, unique among all surfaces.
     */
    public Surface(@NonNull String id) {
        this.id = id;
        windowName = windowIdOf(id);
        content = new Column("content");
    }

    /**
     * Replace the root of the content.
     *
     * @param root The new content, which must not have a parent.
     * @return This surface.
     */
    public Surface content(@NonNull Node<?> root) {
        if (root.parent != null) {
            throw new IllegalArgumentException(root + " is already in " + root.parent);
        }
        content = root;
        return this;
    }

    /**
     * Set where the window sits on the screen.
     *
     * @param newAnchors The anchors, relative to the screen.
     * @return This surface.
     */
    public Surface anchors(@NonNull Anchors newAnchors) {
        anchors = newAnchors;
        return this;
    }

    /**
     * Set how the window width is decided. Fractions are of the screen.
     *
     * @param sizing The width.
     * @return This surface.
     */
    public Surface width(@NonNull Sizing sizing) {
        width = sizing;
        return this;
    }

    /**
     * Set how the window height is decided. Fractions are of the screen.
     *
     * @param sizing The height.
     * @return This surface.
     */
    public Surface height(@NonNull Sizing sizing) {
        height = sizing;
        return this;
    }

    /**
     * Set how the window stacks with other windows.
     *
     * @param newLayer The layer.
     * @return This surface.
     */
    public Surface layer(@NonNull Layer newLayer) {
        layer = newLayer;
        return this;
    }

    /**
     * Let the user move the window. It is placed by its anchors once, then stays where the user
     * puts it.
     *
     * @return This surface.
     */
    public Surface movable() {
        movable = true;
        return this;
    }

    /**
     * Set the style classes of the window, replacing any already set. The theme's {@code surface}
     * type style applies first.
     *
     * @param names The class names.
     * @return This surface.
     */
    public Surface classes(@NonNull String... names) {
        classes = List.of(names);
        return this;
    }

    /**
     * Set the window's own style, which wins over its classes.
     *
     * @param style The style.
     * @return This surface.
     */
    public Surface style(@NonNull Style style) {
        inline = style;
        return this;
    }

    /**
     * Make the window see-through and ignore all input, behind everything else. For HUDs.
     *
     * @return This surface.
     */
    public Surface hud() {
        layer = Layer.BACKGROUND;
        extraFlags |= WindowFlags.NO_BACKGROUND | WindowFlags.NO_INPUTS;
        return this;
    }

    /**
     * Whether the surface can take keyboard navigation. A panel that only gets clicked while the
     * game reads the keys, like the debug overlay, says no, so clicking it doesn't make IkGui claim
     * the keyboard.
     *
     * @param keep False to never take keyboard navigation or focus when it appears.
     * @return This surface.
     */
    public Surface keepsKeyboard(boolean keep) {
        dropsFocus = !keep;
        if (keep) {
            extraFlags &= ~(WindowFlags.NO_NAV | WindowFlags.NO_FOCUS_ON_APPEARING);
        } else {
            extraFlags |= WindowFlags.NO_NAV | WindowFlags.NO_FOCUS_ON_APPEARING;
        }
        return this;
    }

    /**
     * Don't draw the window background, while still taking input.
     *
     * @return This surface.
     */
    public Surface transparent() {
        extraFlags |= WindowFlags.NO_BACKGROUND;
        return this;
    }

    /**
     * Show or hide the surface.
     *
     * @param show Whether to draw it.
     */
    void setVisible(boolean show) {
        visible = show;
    }

    /**
     * The IkGui window flags for this surface.
     *
     * @return The flags.
     */
    int windowFlags() {
        int flags = BASE_FLAGS | extraFlags;
        if (!movable) {
            flags |= WindowFlags.NO_MOVE;
        }
        if (layer == Layer.BACKGROUND) {
            flags |= WindowFlags.NO_BRING_TO_FRONT_ON_FOCUS;
        }
        return flags;
    }

    /**
     * The ID part of the IkGui window name of the surface with an ID, which finds its window
     * whatever title it shows.
     *
     * @param id The surface's ID.
     * @return The ID part of its window name.
     */
    public static String windowIdOf(@NonNull String id) {
        return WINDOW_ID_PREFIX + id;
    }

    /**
     * The IkGui window name, which only needs to be unique.
     *
     * @return The window name.
     */
    String windowName() {
        return windowName;
    }

    /**
     * Work out where the window goes on the screen.
     *
     * @param viewport The usable area of the screen.
     * @param context The layout context.
     * @param windowPadding IkGui's padding inside windows, in pixels.
     * @return The window rectangle.
     */
    RectFloat place(
            @NonNull RectFloat viewport, @NonNull LayoutContext context, Vector2f windowPadding) {
        // Every surface is placed every frame, so this works in scratch rather than arrays
        LayoutEngine.fitSize(content, context, contentFit);
        final float fontPixels = context.fontSize() * context.scale();
        placeAxis(
                0,
                viewport.getLeft(),
                viewport.getWidth(),
                windowPadding.x * 2,
                anchors.minX(),
                anchors.maxX(),
                anchors.offsetMinX(),
                anchors.offsetMaxX(),
                width,
                fontPixels,
                context);
        placeAxis(
                1,
                viewport.getTop(),
                viewport.getHeight(),
                windowPadding.y * 2,
                anchors.minY(),
                anchors.maxY(),
                anchors.offsetMinY(),
                anchors.offsetMaxY(),
                height,
                fontPixels,
                context);
        placedRect.set(placed[0], placed[1], placed[0] + placed[2], placed[1] + placed[3]);
        return placedRect;
    }

    /** Where {@link #place} put the window, kept: valid until it places it again. */
    private final RectFloat placedRect = new RectFloat();

    /** Scratch for the content's fitted size. Render thread. */
    private final float[] contentFit = new float[2];

    /** Scratch for the placed start across and down, then size across and down. Render thread. */
    private final float[] placed = new float[4];

    /**
     * Work out where the window starts and how big it is along one axis, into {@link #placed}.
     *
     * @param i 0 across, 1 down.
     * @param origin The usable area's start.
     * @param screen The usable area's size.
     * @param padding Both sides' window padding.
     * @param min The low anchor.
     * @param max The high anchor.
     * @param offsetMin The low edge's offset.
     * @param offsetMax The high edge's offset.
     * @param sizing How it is sized, when its anchors are one point.
     * @param fontPixels The font size in pixels, for ems.
     * @param context The layout context.
     */
    private void placeAxis(
            int i,
            float origin,
            float screen,
            float padding,
            float min,
            float max,
            Length offsetMin,
            Length offsetMax,
            Sizing sizing,
            float fontPixels,
            LayoutContext context) {
        final float low = offsetMin.resolve(screen, context.scale(), fontPixels);
        if (min != max) {
            final float high = offsetMax.resolve(screen, context.scale(), fontPixels);
            placed[i] = origin + min * screen + low;
            placed[2 + i] = Math.max(0, (max - min) * screen + high - low);
            return;
        }
        final float size =
                switch (sizing) {
                    case Sizing.Fixed(var length) ->
                            length.resolve(screen, context.scale(), fontPixels);
                    case Sizing.Fit(var fitMin, var fitMax) ->
                            clamp(contentFit[i] + padding, fitMin, fitMax, screen, context);
                    case Sizing.Grow grow -> clamp(screen, grow.min(), grow.max(), screen, context);
                };
        placed[2 + i] = size;
        placed[i] = origin + min * (screen - size) + low;
    }

    /**
     * Clamp a size.
     *
     * @param value The size.
     * @param min The minimum.
     * @param max The maximum.
     * @param screen The size of the screen on that axis.
     * @param context The layout context.
     * @return The clamped size.
     */
    private static float clamp(
            float value, Length min, Length max, float screen, LayoutContext context) {
        float fontPixels = context.fontSize() * context.scale();
        float low = min.resolve(screen, context.scale(), fontPixels);
        float high =
                max.units() == Float.MAX_VALUE
                        ? Float.MAX_VALUE
                        : max.resolve(screen, context.scale(), fontPixels);
        return Math.clamp(value, low, high);
    }

    /**
     * Extra IkGui window flags set through {@link #hud()}, {@link #transparent()} and the like.
     *
     * @return The flags.
     */
    int extraFlags() {
        return extraFlags;
    }

    /**
     * Set where the next window goes, before it begins.
     *
     * @param window Where the anchors and sizing place it.
     */
    void placeWindow(@NonNull RectFloat window) {
        final Condition condition = movable ? Condition.ONCE : Condition.ALWAYS;
        // Laid out in the main window, so kept there even when dragged past its edge
        IkGui.setNextWindowViewport(IkGui.getMainViewport().id);
        IkGui.setNextWindowPos(window.getLeft(), window.getTop(), condition);
        IkGui.setNextWindowSize(window.getWidth(), window.getHeight(), condition);
    }

    /**
     * Begin the IkGui window.
     *
     * @param frame Details about this frame.
     * @return True if its content should be drawn.
     */
    boolean beginWindow(@NonNull UiFrame frame) {
        return IkGui.begin(windowName(), windowFlags());
    }

    /**
     * Draw the surface as an IkGui window. Render thread only, between IkGui's new frame and
     * render.
     *
     * @param viewport The usable area of the screen.
     * @param frame Details about this frame.
     * @param engine The layout engine.
     */
    void draw(@NonNull RectFloat viewport, @NonNull UiFrame frame, @NonNull LayoutEngine engine) {
        final LayoutContext layoutContext = frame.context();
        final float fontPixels = layoutContext.fontSize() * layoutContext.scale();
        // Kept while what it is computed from is the same, as it is most frames; classes and
        // inline styles are replaced, never changed in place
        if (styledBy != layoutContext.theme()
                || styledClasses != classes
                || styledInline != inline
                || surfaceStyle == null) {
            styledBy = layoutContext.theme();
            styledClasses = classes;
            styledInline = inline;
            surfaceStyle = layoutContext.theme().compute("surface", classes, inline);
        }
        final ComputedStyle style = surfaceStyle;
        final Insets padding = style.insets(StyleKey.PADDING);
        final Vector2f windowPadding =
                padding == null
                        ? paddingScratch.set(IkGui.getStyle().variable.windowPadding)
                        : paddingScratch.set(
                                padding.left().resolve(0, layoutContext.scale(), fontPixels),
                                padding.top().resolve(0, layoutContext.scale(), fontPixels));
        placeWindow(place(viewport, layoutContext, windowPadding));
        // The window reads its colors, borders and padding when it begins
        surfacePushes =
                IkGuiStyler.kept(
                        surfacePushes,
                        IkGuiStyler.Kind.SURFACE,
                        style,
                        padding,
                        layoutContext.scale(),
                        fontPixels);
        final IkGuiStyler.Pushed pushed = IkGuiStyler.push(surfacePushes);
        final boolean open = beginWindow(frame);
        pushed.pop();
        switch (layer) {
            case BACKGROUND ->
                    IkGuiInternal.bringWindowToDisplayBack(IkGuiInternal.getCurrentWindow());
            case OVERLAY ->
                    // Its own lists, like a dropdown's, still open in front of it
                    IkGuiInternal.bringWindowToDisplayFrontUnderPopups(
                            IkGuiInternal.getCurrentWindow());
            case NORMAL -> {}
        }
        if (open) {
            final LayoutContext context = frame.context();
            final Vector2f start = IkGui.getCursorScreenPos();
            final Vector2f available = IkGui.getContentRegionAvailable();
            engine.layout(content, start.x, start.y, available.x, available.y, context);
            // Text that doesn't set its own size follows the UI scale too
            final boolean scaled = context.scale() != 1;
            if (scaled) {
                IkGui.pushFontSize(Math.round(context.fontSize() * context.scale()));
            }
            content.submitTree(frame);
            if (scaled) {
                IkGui.popFont();
            }
            // Child windows don't take the no-nav flags, so give the focus back once a click ends;
            // not while a popup is open, like a combo's list, which losing focus would close
            if (dropsFocus
                    && !IkGui.isAnyItemActive()
                    && !IkGui.isPopupOpen(0, PopupFlags.ANY_POPUP)
                    && IkGui.isWindowFocused(FocusedFlags.ROOT_AND_CHILD_WINDOWS)) {
                IkGui.setWindowFocus(null);
            }
        }
        IkGui.end();
    }
}
