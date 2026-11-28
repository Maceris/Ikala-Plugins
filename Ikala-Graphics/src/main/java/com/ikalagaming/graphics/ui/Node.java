package com.ikalagaming.graphics.ui;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.style.ActiveTheme;
import com.ikalagaming.graphics.ui.style.ComputedStyle;
import com.ikalagaming.graphics.ui.style.Style;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A piece of retained UI. Nodes form a tree inside a {@link Surface}; the layout engine gives each
 * one a rectangle, and then each is submitted to IkGui at that rectangle.
 *
 * <p>Build trees on any thread while they aren't shown. Once a surface is shown, change its nodes
 * only on the render thread, for example through {@code UI.post}.
 *
 * <p>The setters return the node itself, so they chain: {@code new Button("OK").width(...)}.
 *
 * @param <S> The node's own type, so chained setters keep it.
 */
public abstract class Node<S extends Node<S>> {
    /**
     * The ID, unique among its siblings, which IkGui IDs and later lookups are built from. --
     * GETTER -- The ID, unique among its siblings.
     *
     * @return The ID.
     */
    @Getter private final String id;

    /**
     * The parent, or null for the root of a surface. -- GETTER -- The parent node.
     *
     * @return The parent, or null for the root of a surface.
     */
    @Getter Node<?> parent;

    /** Children, only used by containers. */
    final List<Node<?>> children = new ArrayList<>();

    /** How the width is decided. */
    Sizing width = Sizing.fit();

    /** How the height is decided. */
    Sizing height = Sizing.fit();

    /** Space between the edges and the content, or null to use the style's. */
    Insets padding;

    /** The style classes, in order; later ones win. */
    List<String> classes = List.of();

    /** The node's own style, which wins over its classes. */
    Style inline = Style.EMPTY;

    /**
     * The style computed by the last layout, for drawing.
     *
     * @return The computed style.
     */
    @Getter ComputedStyle style = ComputedStyle.EMPTY;

    /** The padding the last layout used: the node's own, the style's, or the default. */
    Insets resolvedPadding = Insets.NONE;

    /** The theme {@link #style} was computed with, or null before the first layout. */
    ActiveTheme styledBy;

    /** The classes {@link #style} was computed from. */
    List<String> styledClasses;

    /** The inline style {@link #style} was computed from. */
    Style styledInline;

    /** The type name {@link #style} was computed for. */
    String styledType;

    /** The IkGui style pushes last worked out for drawing this node, see {@link IkGuiStyler}. */
    IkGuiStyler.Cached stylePushes;

    /** Whether this node sets its own font size, rather than using its parent's. */
    boolean ownFont;

    /** Where the node sits when its parent is an {@link Overlay}. */
    Anchors anchors = Anchors.topLeft();

    /** Where the node sits when its parent is a {@link Canvas}, in UI units. */
    float positionX;

    /** Where the node sits when its parent is a {@link Canvas}, in UI units. */
    float positionY;

    /** The font size in UI units, or null to use the style's or the parent's. */
    Float fontSize;

    /**
     * Hidden nodes take no space and are not submitted. -- GETTER -- Whether the node is shown.
     *
     * @return True if the node takes part in layout and is drawn.
     */
    @Getter boolean visible = true;

    /** Whether the node or something below it changed since the last layout. */
    boolean dirty = true;

    /** The font size in pixels, from the last layout. */
    float fontPixels;

    /** Pixels per UI unit, from the last layout, which includes a canvas's zoom. */
    float scale = 1;

    /** The content size from the fit passes, including padding, in pixels. */
    final float[] fit = new float[2];

    /** The final size, in pixels. */
    final float[] size = new float[2];

    /** Where the node ended up, in screen pixels. */
    final RectFloat rect = new RectFloat();

    /** The IkGui frame the node was last submitted in, or -1 if never. */
    private int submittedFrame = -1;

    /** Whether any of the node's rectangle could be seen when it was last submitted. */
    private boolean submittedVisible;

    /** The IkGui item ID the node last submitted, or 0 if it submits no item. */
    private int itemID;

    /** The tooltip, context menu and drag and drop, or null for none. */
    private NodeBehaviors behaviors;

    /**
     * Create a node.
     *
     * @param id The ID, which must be unique among its siblings.
     */
    protected Node(@NonNull String id) {
        this.id = id;
    }

    /**
     * This node, as its own type.
     *
     * @return This node.
     */
    @SuppressWarnings("unchecked")
    protected final S self() {
        return (S) this;
    }

    /**
     * Where the node was placed by the last layout, in screen pixels. Read only on the render
     * thread.
     *
     * @return A copy of the rectangle.
     */
    public RectFloat getRect() {
        return new RectFloat(rect);
    }

    /**
     * The children, in order.
     *
     * @return The children, which can't be modified through this list.
     */
    public List<Node<?>> getChildren() {
        return Collections.unmodifiableList(children);
    }

    /**
     * The nodes below this one that exist right now: its children, plus nodes it makes itself, like
     * the cells a virtual grid has made. Render thread only.
     *
     * @return The nodes, which can't be modified through this list.
     */
    public List<Node<?>> getContentNodes() {
        return getChildren();
    }

    /**
     * The text the node shows, for finding it by text. Render thread only.
     *
     * @return The text, or null if the node shows none of its own.
     */
    public String getText() {
        return null;
    }

    /**
     * Whether the node was submitted this frame with some of it inside its window's view, so it is
     * on screen. Render thread only.
     *
     * @return True if the node can be seen this frame.
     */
    public boolean isShown() {
        return submittedVisible && submittedFrame == IkGui.getFrameCount();
    }

    /**
     * The IkGui item the node submitted, for checking what the mouse is over. Render thread only.
     *
     * @return The item ID, or 0 if the node submits no item.
     */
    public int getItemID() {
        return itemID;
    }

    /**
     * Remember the IkGui item this node just submitted.
     *
     * @param id The item ID.
     */
    protected final void recordItem(int id) {
        itemID = id;
    }

    /**
     * Scroll this node's view so that a node below it can be seen, if this node scrolls. Render
     * thread only; the view moves on the next frame.
     *
     * @param target The node to bring into view.
     * @return True if this node scrolls and will scroll to it.
     */
    public boolean scrollIntoView(@NonNull Node<?> target) {
        return false;
    }

    /**
     * Set how the width is decided.
     *
     * @param sizing The width.
     * @return This node.
     */
    public S width(@NonNull Sizing sizing) {
        width = sizing;
        markDirty();
        return self();
    }

    /**
     * Set how the height is decided.
     *
     * @param sizing The height.
     * @return This node.
     */
    public S height(@NonNull Sizing sizing) {
        height = sizing;
        markDirty();
        return self();
    }

    /**
     * Set the space between the edges and the content.
     *
     * @param insets The padding.
     * @return This node.
     */
    public S padding(@NonNull Insets insets) {
        padding = insets;
        markDirty();
        return self();
    }

    /**
     * Set the style classes, replacing any already set. Classes come from the theme; later ones win
     * over earlier ones.
     *
     * @param names The class names.
     * @return This node.
     */
    public S classes(@NonNull String... names) {
        classes = List.of(names);
        markDirty();
        return self();
    }

    /**
     * The style classes, in order.
     *
     * @return The class names.
     */
    public List<String> getClasses() {
        return classes;
    }

    /**
     * Set the node's own style, which wins over its classes and type defaults. Explicit setters
     * like {@link #padding(Insets)} still win over it.
     *
     * @param newStyle The style.
     * @return This node.
     */
    public S style(@NonNull Style newStyle) {
        inline = newStyle;
        markDirty();
        return self();
    }

    /**
     * The name of this kind of node in themes, such as {@code button}. Theme type defaults are
     * looked up by it.
     *
     * @return The type name.
     */
    public String styleType() {
        return "node";
    }

    /**
     * The padding to use when neither the node nor its style sets any.
     *
     * @param context The layout context.
     * @return The default padding.
     */
    protected Insets defaultPadding(@NonNull LayoutContext context) {
        return Insets.NONE;
    }

    /**
     * The padding the last layout used.
     *
     * @return The padding.
     */
    public Insets getResolvedPadding() {
        return resolvedPadding;
    }

    /**
     * Pixels per UI unit in the last layout: the UI scale, times the zoom of any canvas the node is
     * on. For drawing code that sizes things in UI units.
     *
     * @return The scale.
     */
    public float getScale() {
        return scale;
    }

    /**
     * The font size the last layout used, in pixels.
     *
     * @return The font size.
     */
    public float getFontPixels() {
        return fontPixels;
    }

    /**
     * Set where the node sits when its parent is an {@link Overlay}.
     *
     * @param newAnchors The anchors.
     * @return This node.
     */
    public S anchors(@NonNull Anchors newAnchors) {
        anchors = newAnchors;
        markDirty();
        return self();
    }

    /**
     * Set where the node sits when its parent is a {@link Canvas}: its top left, in the canvas's UI
     * units, before zooming. Other parents ignore it.
     *
     * @param x The left edge.
     * @param y The top edge.
     * @return This node.
     */
    public S position(float x, float y) {
        positionX = x;
        positionY = y;
        markDirty();
        return self();
    }

    /**
     * Where the node sits when its parent is a canvas, horizontally.
     *
     * @return The left edge, in UI units.
     */
    public float getPositionX() {
        return positionX;
    }

    /**
     * Where the node sits when its parent is a canvas, vertically.
     *
     * @return The top edge, in UI units.
     */
    public float getPositionY() {
        return positionY;
    }

    /**
     * Whether this node lays out its own children while it is submitted, like a scroll that needs
     * its view size first. The layout engine leaves the children of such nodes alone.
     *
     * @return True if the children are laid out by the node itself.
     */
    boolean laysOutOwnContent() {
        return false;
    }

    /**
     * Set the font size for this node and the nodes below it.
     *
     * @param units The font size in UI units, so it follows the UI scale.
     * @return This node.
     */
    public S fontSize(float units) {
        fontSize = units;
        markDirty();
        return self();
    }

    /**
     * Show or hide the node. Hidden nodes take no space.
     *
     * @param show Whether to show the node.
     * @return This node.
     */
    public S visible(boolean show) {
        visible = show;
        markDirty();
        return self();
    }

    /** The point every node has for automation: its middle. */
    public static final String CENTER_POINT = "center";

    /** Finds the node's named points, for automation, or null for none. */
    private Function<String, Vector2f> points;

    /**
     * Name points inside the node that automation steps can move and click at, for nodes that draw
     * things which aren't nodes or items of their own, like a graph editor's pins and links. The
     * points are looked up when a step runs, so they follow scrolling and zoom.
     *
     * @param finder Gives the point for a name, in IkGui screen pixels, or null if there is no such
     *     point now.
     * @return This node.
     */
    public S points(Function<String, Vector2f> finder) {
        points = finder;
        return self();
    }

    /**
     * A point the node named, for automation. Every node has {@code center}, the middle of where it
     * was last laid out, unless its own points name it otherwise.
     *
     * @param name The point's name, as the node understands it.
     * @return The point in IkGui screen pixels, or null if the node has no such point now.
     * @see #points(Function)
     */
    public Vector2f pointNamed(@NonNull String name) {
        final Vector2f named = points == null ? null : points.apply(name);
        if (named == null && CENTER_POINT.equals(name)) {
            return new Vector2f(rect.getCenterX(), rect.getCenterY());
        }
        return named;
    }

    /**
     * The node's behaviors, made on first use.
     *
     * @return The behaviors.
     */
    private NodeBehaviors behaviors() {
        if (behaviors == null) {
            behaviors = new NodeBehaviors();
        }
        return behaviors;
    }

    /**
     * Show text when the mouse rests on the node. Only nodes that submit an IkGui item, like
     * buttons, text inputs, selectables and images, show it.
     *
     * @param text The tooltip, or null for none.
     * @return This node.
     */
    public S tooltip(String text) {
        behaviors().tooltip = text;
        return self();
    }

    /**
     * Open a menu when the node is right clicked. Only nodes that submit an IkGui item have one.
     *
     * @param items The menu's entries, none to remove the menu.
     * @return This node.
     */
    public S contextMenu(@NonNull MenuItem... items) {
        behaviors().contextMenu = List.of(items);
        return self();
    }

    /**
     * Let the user drag a value out of the node, to drop on nodes that take that type. Only nodes
     * that submit an IkGui item can be dragged from.
     *
     * @param type The payload type, which drop targets ask for.
     * @param payload Makes the value, on the render thread, while the drag goes on.
     * @param label What shows beside the mouse while dragging.
     * @return This node.
     */
    public S dragSource(@NonNull String type, @NonNull Supplier<?> payload, @NonNull String label) {
        behaviors().dragSource = new NodeBehaviors.DragSource(type, payload, label);
        return self();
    }

    /**
     * Take values of a type dropped on the node. Only nodes that submit an IkGui item take drops.
     *
     * @param type The payload type to take.
     * @param payloadClass The class the value must be; others are ignored.
     * @param onDrop What to do with a dropped value, run on the render thread outside drawing.
     * @param <T> The value's type.
     * @return This node.
     */
    public <T> S dropTarget(
            @NonNull String type,
            @NonNull Class<T> payloadClass,
            @NonNull Consumer<? super T> onDrop) {
        behaviors().dropTarget =
                new NodeBehaviors.DropTarget(
                        type, payloadClass, value -> onDrop.accept(payloadClass.cast(value)));
        return self();
    }

    /** Mark this node and its ancestors as needing layout. */
    protected final void markDirty() {
        for (Node<?> node = this; node != null && !node.dirty; node = node.parent) {
            node.dirty = true;
        }
        // The loop stops at a node that is already dirty, which means its ancestors are too
    }

    /**
     * The size of the node's content, not counting padding, before its parent decides its final
     * size. Leaves override this; containers measure their children instead.
     *
     * @param context The layout context.
     * @param out Receives the width at 0 and the height at 1, in pixels.
     */
    protected void measure(@NonNull LayoutContext context, float[] out) {
        out[0] = 0;
        out[1] = 0;
    }

    /**
     * Submit this node to IkGui at {@link #rect}. Called inside the surface's IkGui window, with
     * this node's ID pushed. Containers submit their children.
     *
     * @param frame Details about the current frame.
     */
    protected void submit(@NonNull UiFrame frame) {
        for (Node<?> child : children) {
            child.submitTree(frame);
        }
    }

    /**
     * Submit this node and everything below it, with its ID and font pushed.
     *
     * @param frame Details about the current frame.
     */
    final void submitTree(@NonNull UiFrame frame) {
        if (!visible) {
            return;
        }
        IkGui.pushID(id);
        boolean pushedFont = ownFont;
        if (pushedFont) {
            IkGui.pushFontSize(Math.round(fontPixels));
        }
        submittedFrame = IkGui.getFrameCount();
        submittedVisible = IkGui.isRectVisible(rect);
        submit(frame);
        // Only on the node's own item, not the last item one of its children submitted
        if (behaviors != null && itemID != 0 && IkGui.getItemID() == itemID) {
            behaviors.apply(frame);
        }
        if (pushedFont) {
            IkGui.popFont();
        }
        IkGui.popID();
    }

    /**
     * Mark this node and everything below it as laid out.
     *
     * @return This node.
     */
    final Node<?> clean() {
        dirty = false;
        // Scrolls and canvases lay out their own content, which stays dirty until then
        if (!laysOutOwnContent()) {
            children.forEach(Node::clean);
        }
        return this;
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + id + "]";
    }
}
