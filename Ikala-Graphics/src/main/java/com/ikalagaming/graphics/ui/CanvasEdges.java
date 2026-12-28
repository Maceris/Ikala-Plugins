package com.ikalagaming.graphics.ui;

import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.ui.graph.Edge;
import com.ikalagaming.graphics.ui.graph.GraphColors;
import com.ikalagaming.graphics.ui.graph.Highlight;
import com.ikalagaming.graphics.ui.graph.PathStroke;
import com.ikalagaming.graphics.ui.graph.Polyline;
import com.ikalagaming.graphics.ui.graph.Route;
import com.ikalagaming.graphics.ui.graph.Router;
import com.ikalagaming.graphics.ui.style.ComputedStyle;
import com.ikalagaming.graphics.ui.style.StyleKey;
import com.ikalagaming.graphics.ui.style.StyleState;
import com.ikalagaming.util.FloatArrayList;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Routes, styles and draws the links between a canvas's children. What was drawn is kept, and only
 * worked out again when something it depends on changed. While only where the nodes are changes, as
 * when one is dragged, that allocates nothing either.
 */
final class CanvasEdges {
    /** The line color when the theme doesn't set one. */
    static final int DEFAULT_LINE = GraphColors.LINE;

    /** The line color of related links when the theme doesn't set one. */
    static final int DEFAULT_RELATED_LINE = GraphColors.HIGHLIGHT;

    /** The line width when the theme doesn't set one, in UI units. */
    static final float DEFAULT_SIZE = 2;

    /** The line width of related links when the theme doesn't set one, in UI units. */
    static final float DEFAULT_RELATED_SIZE = 3;

    /** How far curves reach out from the nodes at least, in UI units. */
    private static final float CURVE_REACH = 30;

    /** How many of the numbers compared are sizes the strokes depend on, before the nodes'. */
    private static final int SIZE_NUMBERS = 2;

    /** The style states of a link that isn't related to the hovered node. */
    private static final Set<StyleState> NORMAL = Set.of();

    /** The style states of a link that lights up. */
    private static final Set<StyleState> RELATED = Set.of(StyleState.RELATED);

    /** A link that will be drawn, kept until the links, their looks or the nodes change. */
    @RequiredArgsConstructor
    private static final class Drawn {
        /** The edge. */
        private final Edge edge;

        /** The child it leaves. */
        private final Node<?> from;

        /** The child it enters. */
        private final Node<?> to;

        /** How it is routed. */
        private final Route route;

        /** Its computed style. */
        private final ComputedStyle style;

        /** Where it goes. */
        private final Router.Link link = new Router.Link();

        /** What is drawn of it. */
        private final PathStroke.Shape shape = new PathStroke.Shape();

        /** How it is drawn when it isn't lit up, or null until it is. */
        private PathStroke normal;

        /** How it is drawn when it is lit up, or null until it is. */
        private PathStroke lit;
    }

    /** The links with both ends shown. */
    private final List<Drawn> drawn = new ArrayList<>();

    /** Where each of them goes. */
    private final List<Router.Link> links = new ArrayList<>();

    /** The links' shapes, in drawing order. */
    private final List<PathStroke.Shape> shapes = new ArrayList<>();

    /** The path being worked out. */
    private final Polyline path = new Polyline();

    /** Paths to work in. */
    private final PathStroke.Scratch scratch = new PathStroke.Scratch();

    /** The child whose links lit up last time, or null. */
    private Node<?> lastHovered;

    /** Which links lit up last time. */
    private Highlight lastHighlight;

    /** The objects the links were worked out from, compared by identity. */
    private List<Object> lastObjects = new ArrayList<>();

    /** The numbers their shapes were worked out from: two for their looks, then the nodes. */
    private FloatArrayList lastNumbers = new FloatArrayList();

    /** Filled with this frame's objects to compare, then swapped with the last ones. */
    private List<Object> spareObjects = new ArrayList<>();

    /** Filled with this frame's numbers. */
    private FloatArrayList spareNumbers = new FloatArrayList();

    /**
     * Draw a canvas's links, under its children, which must be laid out this frame.
     *
     * @param canvas The canvas.
     * @param drawList The canvas window's draw list.
     * @param context The canvas's zoomed layout context.
     */
    void draw(@NonNull Canvas canvas, @NonNull DrawList drawList, @NonNull LayoutContext context) {
        if (canvas.edges.isEmpty() && shapes.isEmpty()) {
            return;
        }
        update(canvas, context);
        for (int i = 0; i < shapes.size(); ++i) {
            shapes.get(i).draw(drawList);
        }
    }

    /**
     * Gather everything the links' shapes depend on, compare it with the last time, and work out
     * again what changed.
     *
     * @param canvas The canvas.
     * @param context The canvas's zoomed layout context.
     */
    private void update(Canvas canvas, LayoutContext context) {
        final List<Object> objects = spareObjects;
        final FloatArrayList numbers = spareNumbers;
        objects.clear();
        numbers.clear();
        objects.add(context.theme());
        numbers.addFloat(context.scale());
        numbers.addFloat(canvas.fontPixels * canvas.getZoom());
        for (int i = 0; i < canvas.edges.size(); ++i) {
            final Edge edge = canvas.edges.get(i);
            objects.add(edge);
            objects.add(edge.getFromPort());
            objects.add(edge.getToPort());
            objects.add(edge.getRoute());
            objects.add(edge.getClasses());
            objects.add(edge.getStyle());
        }
        for (int i = 0; i < canvas.children.size(); ++i) {
            final Node<?> child = canvas.children.get(i);
            if (child.visible) {
                objects.add(child);
                numbers.addFloat(child.rect.getLeft());
                numbers.addFloat(child.rect.getTop());
                numbers.addFloat(child.rect.getRight());
                numbers.addFloat(child.rect.getBottom());
            }
        }
        boolean sameLinks = objects.size() == lastObjects.size();
        for (int i = 0; sameLinks && i < objects.size(); ++i) {
            sameLinks = objects.get(i) == lastObjects.get(i);
        }
        boolean same = numbers.size() == lastNumbers.size();
        boolean sameSizes = same;
        for (int i = 0; same && i < numbers.size(); ++i) {
            same = Float.compare(numbers.getFloat(i), lastNumbers.getFloat(i)) == 0;
            sameSizes = same || i >= SIZE_NUMBERS;
        }
        spareObjects = lastObjects;
        spareNumbers = lastNumbers;
        lastObjects = objects;
        lastNumbers = numbers;
        final Node<?> hovered = hovered(canvas);
        if (sameLinks && same && hovered == lastHovered && canvas.highlight == lastHighlight) {
            return;
        }
        lastHovered = hovered;
        lastHighlight = canvas.highlight;
        if (!sameLinks) {
            findLinks(canvas, context);
        } else if (!sameSizes) {
            for (int i = 0; i < drawn.size(); ++i) {
                drawn.get(i).normal = null;
                drawn.get(i).lit = null;
            }
        }
        updateShapes(canvas, context);
    }

    /**
     * The child whose links light up.
     *
     * @param canvas The canvas.
     * @return The child being dragged or under the mouse, or null.
     */
    private static Node<?> hovered(Canvas canvas) {
        return canvas.getDragging() != null ? canvas.getDragging() : canvas.getHoveredChild();
    }

    /**
     * Find a canvas's links with both ends shown, and their styles.
     *
     * @param canvas The canvas.
     * @param context The canvas's zoomed layout context.
     */
    private void findLinks(Canvas canvas, LayoutContext context) {
        drawn.clear();
        links.clear();
        Map<String, Node<?>> children = new HashMap<>();
        for (Node<?> child : canvas.children) {
            if (child.visible) {
                children.put(child.getId(), child);
            }
        }
        for (Edge edge : canvas.edges) {
            Node<?> from = children.get(edge.getFrom());
            Node<?> to = children.get(edge.getTo());
            if (from == null || to == null) {
                continue;
            }
            ComputedStyle style =
                    context.theme().compute("edge", edge.getClasses(), edge.getStyle());
            Route route = edge.getRoute();
            if (route == null) {
                route = Route.parse(style.words(StyleKey.ROUTE, NORMAL));
            }
            if (route == null) {
                route = Route.ORTHOGONAL;
            }
            Drawn link = new Drawn(edge, from, to, route, style);
            drawn.add(link);
            links.add(link.link);
        }
    }

    /**
     * Work out the shapes of the links with the nodes where they are. Links that light up come
     * last, so they are on top of any trunk they share. Allocates nothing once every link's strokes
     * are known.
     *
     * @param canvas The canvas.
     * @param context The canvas's zoomed layout context.
     */
    private void updateShapes(Canvas canvas, LayoutContext context) {
        for (int i = 0; i < drawn.size(); ++i) {
            final Drawn item = drawn.get(i);
            item.link.connect(
                    item.edge.getFrom(),
                    item.from.rect,
                    item.edge.getFromPort(),
                    item.edge.getTo(),
                    item.to.rect,
                    item.edge.getToPort(),
                    item.route);
        }
        Router.shareTrunks(links);
        canvas.highlight.light(links, lastHovered == null ? null : lastHovered.getId());
        shapes.clear();
        addShapes(false, canvas, context);
        addShapes(true, canvas, context);
    }

    /**
     * Work out the shapes of the links that light up, or of the rest, and add them.
     *
     * @param lit Whether to do the ones that light up.
     * @param canvas The canvas.
     * @param context The canvas's zoomed layout context.
     */
    private void addShapes(boolean lit, Canvas canvas, LayoutContext context) {
        final float unit = context.scale();
        for (int i = 0; i < drawn.size(); ++i) {
            final Drawn item = drawn.get(i);
            if (item.link.isLit() != lit) {
                continue;
            }
            PathStroke stroke = lit ? item.lit : item.normal;
            if (stroke == null) {
                stroke = stroke(item.style, lit, unit, canvas.fontPixels * canvas.getZoom());
                if (lit) {
                    item.lit = stroke;
                } else {
                    item.normal = stroke;
                }
            }
            if (Router.route(item.link, CURVE_REACH * unit, path)) {
                stroke.curve(path, scratch, item.shape);
            } else {
                stroke.shape(path, scratch, item.shape);
            }
            shapes.add(item.shape);
        }
    }

    /**
     * Work out how to draw a link from its style.
     *
     * @param style The link's computed style.
     * @param lit Whether it lights up.
     * @param unit Pixels per UI unit, including the zoom.
     * @param font The font size in pixels, for lengths in ems.
     * @return The stroke.
     */
    static PathStroke stroke(@NonNull ComputedStyle style, boolean lit, float unit, float font) {
        Set<StyleState> states = lit ? RELATED : NORMAL;
        Object color = style.get(StyleKey.LINE, states);
        int line =
                color instanceof Integer packed
                        ? packed
                        : (lit ? DEFAULT_RELATED_LINE : DEFAULT_LINE);
        float width =
                style.get(StyleKey.LINE_SIZE, states) instanceof Length size
                        ? size.resolve(0, unit, font)
                        : (lit ? DEFAULT_RELATED_SIZE : DEFAULT_SIZE) * unit;
        float[] dash = null;
        List<Float> pattern = style.numbers(StyleKey.DASH, states);
        if (pattern != null && !pattern.isEmpty()) {
            dash = new float[pattern.size()];
            for (int i = 0; i < dash.length; ++i) {
                dash[i] = pattern.get(i) * unit;
            }
        }
        int strokes =
                style.get(StyleKey.STROKES, states) instanceof Float count
                        ? Math.max(1, Math.round(count))
                        : 1;
        float strokeGap =
                style.get(StyleKey.STROKE_GAP, states) instanceof Length gap
                        ? gap.resolve(0, unit, font)
                        : width;
        PathStroke.Corner corner =
                PathStroke.Corner.parse(style.words(StyleKey.CORNER, states), unit);
        PathStroke.Arrow arrow = PathStroke.Arrow.parse(style.words(StyleKey.ARROW, states));
        return new PathStroke(width, line, dash, strokes, strokeGap, corner, arrow);
    }
}
