package com.ikalagaming.graphics.ui;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.IkGuiInternal;
import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.util.RectFloat;

import lombok.NonNull;
import org.joml.Vector2f;

/**
 * A scrolling view of one child, drawn as an IkGui child window, so it gets scrolling, a scrollbar,
 * and scrolling to the item that has keyboard or gamepad focus.
 *
 * <p>The child is laid out as wide as the view and at least as tall as it, and taller if its
 * content needs. A scroll grows to fill its parent by default; give it a fixed size or a grow with
 * a maximum to limit it.
 */
public class Scroll extends Container<Scroll> {
    /** Whether to draw a border around the view. */
    private boolean border;

    /** The child window from the last frame it was open, or null. */
    private Window window;

    /** Where the content starts on screen, set each frame. */
    private final Vector2f contentStart = new Vector2f();

    /** The room for the content, set each frame. */
    private final Vector2f contentView = new Vector2f();

    /**
     * Create a scroll that grows to fill its parent.
     *
     * @param id The ID, which must be unique among its siblings.
     */
    public Scroll(@NonNull String id) {
        super(id);
        width(Sizing.grow());
        height(Sizing.grow());
    }

    /**
     * Set the content, replacing any existing content.
     *
     * @param node The content, which must not have a parent.
     * @return This scroll.
     */
    public Scroll content(@NonNull Node<?> node) {
        for (Node<?> child : getChildren()) {
            remove(child);
        }
        return add(node);
    }

    @Override
    public Scroll add(@NonNull Node<?>... nodes) {
        if (children.size() + nodes.length > 1) {
            throw new IllegalArgumentException(this + " holds one child, put several in a column");
        }
        return super.add(nodes);
    }

    /**
     * Draw a border around the view.
     *
     * @param show Whether to draw the border.
     * @return This scroll.
     */
    public Scroll border(boolean show) {
        border = show;
        return this;
    }

    @Override
    public String styleType() {
        return "scroll";
    }

    @Override
    public boolean scrollIntoView(@NonNull Node<?> target) {
        if (window == null) {
            return false;
        }
        scrollWindowTo(window, target.rect);
        return true;
    }

    /**
     * Scroll a window so the middle of a rectangle is in the middle of its view, from the next
     * frame.
     *
     * @param window The window.
     * @param target The rectangle, in screen pixels, at the window's current scroll.
     */
    static void scrollWindowTo(@NonNull Window window, @NonNull RectFloat target) {
        IkGuiInternal.setScrollFromPosX(window, target.getCenterX() - window.position.x, 0.5f);
        IkGuiInternal.setScrollFromPosY(window, target.getCenterY() - window.position.y, 0.5f);
    }

    @Override
    boolean laysOutOwnContent() {
        return true;
    }

    @Override
    protected void submit(@NonNull UiFrame frame) {
        IkGuiStyler.Pushed pushed = IkGuiStyler.push(IkGuiStyler.Kind.CHILD, this, frame);
        IkGui.setCursorScreenPos(rect.getLeft(), rect.getTop());
        boolean open =
                IkGui.beginChild(
                        "scroll",
                        rect.getWidth(),
                        rect.getHeight(),
                        border ? ChildFlags.BORDERS : ChildFlags.NONE);
        // The child window has read its colors, its content uses their own
        pushed.pop();
        window = open ? IkGuiInternal.getCurrentWindow() : null;
        if (open) {
            if (!children.isEmpty()) {
                Node<?> content = children.getFirst();
                // The cursor already includes the scroll offset
                // Kept, as the scroll is laid out every frame
                final Vector2f start = contentStart;
                final Vector2f view = contentView;
                IkGui.getCursorScreenPos(start);
                IkGui.getContentRegionAvailable(view);
                float height = Math.max(view.y, content.fit[1]);
                frame.engine().layout(content, start.x, start.y, view.x, height, frame.context());
                content.submitTree(frame);
            }
        }
        IkGui.endChild();
    }
}
