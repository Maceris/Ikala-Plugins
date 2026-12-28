package com.ikalagaming.graphics.ui.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.graph.Port.Side;
import com.ikalagaming.util.FloatArrayList;

import org.joml.Vector2f;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Routing, path strokes and highlights, without IkGui. */
class GraphGeometryTest {

    private static void assertPoint(float x, float y, Vector2f point) {
        assertEquals(x, point.x, 1e-3, "x of " + point);
        assertEquals(y, point.y, 1e-3, "y of " + point);
    }

    private static void assertPoint(float x, float y, Polyline line, int index) {
        assertPoint(x, y, new Vector2f(line.x(index), line.y(index)));
    }

    private static Polyline route(Router.Link link) {
        Polyline path = new Polyline();
        Router.route(link, 30, path);
        return path;
    }

    private static Router.Link link(
            Object from, RectFloat fromRect, Object to, RectFloat toRect, Route route) {
        return new Router.Link().connect(from, fromRect, Port.AUTO, to, toRect, Port.AUTO, route);
    }

    @Test
    void autoSidesFaceEachOther() {
        RectFloat top = new RectFloat(0, 0, 20, 20);
        RectFloat below = new RectFloat(0, 100, 20, 120);
        RectFloat right = new RectFloat(100, 0, 120, 20);
        Router.Link down = link("a", top, "b", below, Route.STRAIGHT);
        assertEquals(Side.BOTTOM, down.fromSide());
        assertEquals(Side.TOP, down.toSide());
        Router.Link across = link("a", right, "b", top, Route.STRAIGHT);
        assertEquals(Side.LEFT, across.fromSide());
        assertEquals(Side.RIGHT, across.toSide());
        // A side that is asked for is kept
        across.connect("a", top, new Port(Side.LEFT, 0), "b", below, Port.AUTO, Route.STRAIGHT);
        assertEquals(Side.LEFT, across.fromSide());
        assertEquals(Side.TOP, across.toSide());
    }

    private static Vector2f anchor(RectFloat rect, Side side, float offset) {
        return new Vector2f(Router.anchorX(rect, side, offset), Router.anchorY(rect, side, offset));
    }

    @Test
    void anchorsSitOnTheSideWithAnOffset() {
        RectFloat rect = new RectFloat(0, 0, 40, 20);
        assertPoint(20, 0, anchor(rect, Side.TOP, 0));
        assertPoint(30, 20, anchor(rect, Side.BOTTOM, 0.25f));
        assertPoint(0, 5, anchor(rect, Side.LEFT, -0.25f));
        assertPoint(20, 10, anchor(rect, Side.CENTER, 0));
    }

    @Test
    void orthogonalRoutesTurnAtTheMidline() {
        Router.Link down =
                link(
                        "a",
                        new RectFloat(0, 0, 20, 20),
                        "b",
                        new RectFloat(60, 100, 80, 120),
                        Route.ORTHOGONAL);
        Polyline points = route(down);
        assertEquals(4, points.size());
        assertPoint(10, 20, points, 0);
        assertPoint(10, 60, points, 1);
        assertPoint(70, 60, points, 2);
        assertPoint(70, 100, points, 3);

        // Lined up, so it goes straight
        Router.Link straight =
                link(
                        "a",
                        new RectFloat(0, 0, 20, 20),
                        "b",
                        new RectFloat(0, 100, 20, 120),
                        Route.ORTHOGONAL);
        assertEquals(2, route(straight).size());
    }

    @Test
    void orthogonalRoutesBetweenAxesTurnOnce() {
        RectFloat from = new RectFloat(0, 0, 20, 20);
        RectFloat to = new RectFloat(100, 100, 120, 120);
        Router.Link link =
                new Router.Link()
                        .connect(
                                "a",
                                from,
                                new Port(Side.BOTTOM, 0),
                                "b",
                                to,
                                new Port(Side.LEFT, 0),
                                Route.ORTHOGONAL);
        Polyline points = route(link);
        assertEquals(3, points.size());
        assertPoint(10, 110, points, 1);
    }

    @Test
    void curvesLeaveAlongTheirSides() {
        Router.Link link =
                link(
                        "a",
                        new RectFloat(0, 0, 20, 20),
                        "b",
                        new RectFloat(0, 200, 20, 220),
                        Route.CURVE);
        Polyline points = new Polyline();
        assertTrue(Router.route(link, 30, points));
        // Down out of the bottom of the first, and up into the top of the second
        assertEquals(10, points.x(1), 1e-3);
        assertTrue(points.y(1) > points.y(0));
        assertEquals(10, points.x(2), 1e-3);
        assertTrue(points.y(2) < points.y(3));
    }

    @Test
    void linksLeavingTheSameSideShareATrunk() {
        RectFloat parent = new RectFloat(40, 0, 60, 20);
        RectFloat near = new RectFloat(0, 60, 20, 80);
        RectFloat far = new RectFloat(80, 100, 100, 120);
        List<Router.Link> links =
                List.of(
                        link("p", parent, "near", near, Route.ORTHOGONAL),
                        link("p", parent, "far", far, Route.ORTHOGONAL));
        Router.shareTrunks(links);
        // Halfway between the parent's bottom and the nearest child's top
        assertEquals(40, links.get(0).midline(), 1e-3);
        assertEquals(40, links.get(1).midline(), 1e-3);
    }

    @Test
    void linksEnteringTheSameSideMergeIntoOne() {
        RectFloat child = new RectFloat(40, 100, 60, 120);
        RectFloat left = new RectFloat(0, 0, 20, 20);
        RectFloat right = new RectFloat(80, 40, 100, 60);
        List<Router.Link> links =
                List.of(
                        link("left", left, "child", child, Route.ORTHOGONAL),
                        link("right", right, "child", child, Route.ORTHOGONAL));
        Router.shareTrunks(links);
        // Halfway between the child's top and the nearest parent's bottom
        assertEquals(80, links.get(0).midline(), 1e-3);
        assertEquals(80, links.get(1).midline(), 1e-3);
    }

    @Test
    void onlyOrthogonalLinksShareTrunks() {
        RectFloat parent = new RectFloat(40, 0, 60, 20);
        List<Router.Link> links =
                List.of(
                        link("p", parent, "a", new RectFloat(0, 60, 20, 80), Route.STRAIGHT),
                        link("p", parent, "b", new RectFloat(80, 60, 100, 80), Route.STRAIGHT));
        Router.shareTrunks(links);
        assertTrue(Float.isNaN(links.getFirst().midline()));
    }

    @Test
    void roundAndChamferedCorners() {
        Polyline corner = Polyline.of(0, 0, 10, 0, 10, 10);
        Polyline chamfered =
                PathStroke.cornered(
                        corner,
                        new PathStroke.Corner(PathStroke.CornerKind.CHAMFER, 3),
                        new Polyline());
        assertEquals(4, chamfered.size());
        assertPoint(7, 0, chamfered, 1);
        assertPoint(10, 3, chamfered, 2);

        Polyline rounded =
                PathStroke.cornered(
                        corner,
                        new PathStroke.Corner(PathStroke.CornerKind.ROUND, 3),
                        new Polyline());
        assertTrue(rounded.size() > 4);
        assertPoint(7, 0, rounded, 1);
        assertPoint(10, 3, rounded, rounded.size() - 2);

        // A corner can't use more than half of a side
        Polyline clamped =
                PathStroke.cornered(
                        corner,
                        new PathStroke.Corner(PathStroke.CornerKind.CHAMFER, 50),
                        new Polyline());
        assertPoint(5, 0, clamped, 1);
        assertSame(corner, PathStroke.cornered(corner, PathStroke.Corner.SHARP, new Polyline()));
    }

    @Test
    void dashesContinueAroundCorners() {
        Polyline corner = Polyline.of(0, 0, 10, 0, 10, 10);
        FloatArrayList dashes = new FloatArrayList();
        PathStroke.addSegments(corner, new float[] {4, 4}, dashes);
        float[] expected = {0, 0, 4, 0, 8, 0, 10, 0, 10, 0, 10, 2, 10, 6, 10, 10};
        assertEquals(expected.length, dashes.size(), dashes.toString());
        for (int i = 0; i < expected.length; ++i) {
            assertEquals(expected[i], dashes.getFloat(i), 1e-3, "Coordinate " + i);
        }
        FloatArrayList solid = new FloatArrayList();
        PathStroke.addSegments(corner, null, solid);
        assertEquals(2 * 4, solid.size());
    }

    @Test
    void parallelStrokesAreOffsetSideways() {
        Polyline line = Polyline.of(0, 0, 10, 0);
        Polyline left = PathStroke.offset(line, 2, new Polyline());
        assertPoint(0, -2, left, 0);
        assertPoint(10, -2, left, 1);

        // Around a corner, the stroke stays the same distance from both sides
        Polyline corner = Polyline.of(0, 0, 10, 0, 10, 10);
        // Positive offsets go left of the direction, which is the outside of this corner
        Polyline outside = PathStroke.offset(corner, 2, new Polyline());
        assertPoint(12, -2, outside, 1);
    }

    @Test
    void pathsAreTrimmedAlongTheirLength() {
        Polyline line = Polyline.of(0, 0, 100, 0);
        Polyline trimmed = PathStroke.trimmed(line, 10, 20, new Polyline());
        assertEquals(2, trimmed.size());
        assertPoint(10, 0, trimmed, 0);
        assertPoint(80, 0, trimmed, 1);
        assertSame(line, PathStroke.trimmed(line, 0, 0, new Polyline()));

        // Trimming walks around corners, dropping the pieces it passes
        Polyline corner = Polyline.of(0, 0, 10, 0, 10, 10);
        Polyline shortEnd = PathStroke.trimmed(corner, 0, 15, new Polyline());
        assertEquals(2, shortEnd.size());
        assertPoint(0, 0, shortEnd, 0);
        assertPoint(5, 0, shortEnd, 1);
        Polyline shortStart = PathStroke.trimmed(corner, 12, 0, new Polyline());
        assertEquals(2, shortStart.size());
        assertPoint(10, 2, shortStart, 0);
        assertPoint(10, 10, shortStart, 1);

        assertTrue(PathStroke.trimmed(line, 60, 60, new Polyline()).size() == 0);
    }

    @Test
    void arrowheadsCoverTheStrokesTheyEnd() {
        float width = 3;
        float gap = 1.5f;
        int strokes = 3;
        PathStroke stroke =
                new PathStroke(
                        width,
                        0,
                        null,
                        strokes,
                        gap,
                        PathStroke.Corner.SHARP,
                        PathStroke.Arrow.END);
        float spread = (strokes - 1) * (width + gap);
        // Four line widths long, plus the spread of the parallel strokes
        assertEquals(4 * width + spread, stroke.arrowLength(), 1e-4);
        // The strokes stop half a line width behind the base
        assertEquals(stroke.arrowLength() - width / 2, stroke.arrowTrim(), 1e-4);
        // Where they stop, the arrowhead (as wide as it is long from the tip) covers all of them
        assertTrue(stroke.arrowTrim() >= spread + width);

        // Thin lines still get an arrowhead big enough to see
        PathStroke thin =
                new PathStroke(1, 0, null, 1, 0, PathStroke.Corner.SHARP, PathStroke.Arrow.END);
        assertEquals(6, thin.arrowLength(), 1e-4);
    }

    @Test
    void stylesParseCornersAndArrows() {
        assertEquals(
                new PathStroke.Corner(PathStroke.CornerKind.ROUND, 12),
                PathStroke.Corner.parse("round 6", 2));
        assertEquals(PathStroke.Corner.SHARP, PathStroke.Corner.parse("wavy", 2));
        assertEquals(PathStroke.Arrow.END, PathStroke.Arrow.parse("end"));
        assertEquals(PathStroke.Arrow.NONE, PathStroke.Arrow.parse(null));
        assertEquals(Route.CURVE, Route.parse("Curve"));
        assertNull(Route.parse("zigzag"));
        assertEquals(new Port(Side.TOP, 0.25f), Port.parse("top 0.25"));
        assertThrows(IllegalArgumentException.class, () -> Port.parse("middle"));
    }

    private static Router.Link link(String from, String to) {
        RectFloat rect = new RectFloat(0, 0, 20, 20);
        return link(from, rect, to, rect, Route.STRAIGHT);
    }

    /**
     * Which links light up.
     *
     * @param highlight Which to light up.
     * @param links Every link.
     * @param node The node the mouse is over, or null.
     * @return The indices of the ones that do.
     */
    private static Set<Integer> lit(Highlight highlight, List<Router.Link> links, String node) {
        highlight.light(links, node);
        Set<Integer> result = new HashSet<>();
        for (int i = 0; i < links.size(); ++i) {
            if (links.get(i).isLit()) {
                result.add(i);
            }
        }
        return result;
    }

    @Test
    void highlightsFollowLinks() {
        List<Router.Link> links =
                List.of(link("a", "b"), link("b", "c"), link("d", "b"), link("c", "e"));
        assertEquals(Set.of(0, 1, 2), lit(Highlight.EDGES, links, "b"));
        assertEquals(Set.of(0, 1, 2), lit(Highlight.ANCESTORS, links, "c"));
        assertEquals(Set.of(1, 3), lit(Highlight.DESCENDANTS, links, "b"));
        assertTrue(lit(Highlight.NONE, links, "b").isEmpty());
        assertTrue(lit(Highlight.EDGES, links, null).isEmpty());
    }

    @Test
    void highlightsStopAtCycles() {
        List<Router.Link> loop = List.of(link("a", "b"), link("b", "a"));
        assertEquals(Set.of(0, 1), lit(Highlight.DESCENDANTS, loop, "a"));
        assertEquals(Set.of(0, 1), lit(Highlight.ANCESTORS, loop, "a"));
    }

    @Test
    void graphNodeOutlinesStayInTheirBounds() {
        RectFloat bounds = new RectFloat(10, 10, 58, 58);
        for (GraphNode.Shape shape : GraphNode.Shape.values()) {
            Vector2f[] points = GraphNode.outline(shape, bounds);
            if (points == null) {
                continue;
            }
            for (Vector2f point : points) {
                assertTrue(
                        bounds.containsWithPadding(point, new Vector2f(1e-3f)),
                        shape + " point " + point + " is outside");
            }
        }
        assertEquals(8, GraphNode.outline(GraphNode.Shape.OCTAGON, bounds).length);
        assertEquals(6, GraphNode.outline(GraphNode.Shape.HEXAGON, bounds).length);
        assertNull(GraphNode.outline(GraphNode.Shape.ROUNDED, bounds));
        assertEquals(GraphNode.Shape.OCTAGON, GraphNode.Shape.parse("octagon"));
    }
}
