package com.ikalagaming.graphics.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ikalagaming.graphics.Allocations;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.ui.graph.Edge;
import com.ikalagaming.graphics.ui.graph.Highlight;
import com.ikalagaming.graphics.ui.graph.Port;
import com.ikalagaming.graphics.ui.graph.Route;
import com.ikalagaming.graphics.ui.style.Style;
import com.ikalagaming.graphics.ui.style.StyleKey;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/** A canvas's links are kept from frame to frame, but never drawn as they were before a change. */
class CanvasEdgesDrawTest {
    /** The canvas. */
    private final Canvas canvas = new Canvas("canvas");

    /** One of its children, which the links leave. */
    private final Node<?> from = new Label("from", "From");

    /** The other. */
    private final Node<?> to = new Label("to", "To");

    /** Draws the links, as kept through a test. */
    private final CanvasEdges edges = new CanvasEdges();

    @BeforeEach
    void setUp() {
        IkGui.createContext().io.iniFilename = null;
        canvas.add(from, to);
        from.rect.set(10, 10, 60, 40);
        to.rect.set(200, 150, 260, 190);
    }

    @AfterEach
    void tearDown() {
        IkGui.destroyContext();
    }

    /**
     * A layout context.
     *
     * @param scale Pixels per UI unit.
     * @return The context.
     */
    private static LayoutContext context(float scale) {
        return new LayoutContext(scale, 13, 4, 3, (text, size, out) -> {});
    }

    /**
     * What a drawer of links draws.
     *
     * @param drawer The drawer.
     * @param scale Pixels per UI unit.
     * @return What it put in a draw list, as bytes.
     */
    private byte[] drawn(CanvasEdges drawer, float scale) {
        final DrawList list = new DrawList("test");
        drawer.draw(canvas, list, context(scale));
        final ByteBuffer[] buffers = {
            list.pointBuffer, list.pointDetailBuffer, list.vertexBuffer, list.commandBuffer
        };
        int size = 0;
        for (ByteBuffer buffer : buffers) {
            size += buffer.position();
        }
        final byte[] bytes = new byte[size];
        int at = 0;
        for (ByteBuffer buffer : buffers) {
            buffer.get(0, bytes, at, buffer.position());
            at += buffer.position();
        }
        return bytes;
    }

    /**
     * Check the kept links are drawn as new ones would be, and not as they were before.
     *
     * @param before What was drawn before a change.
     * @param scale Pixels per UI unit.
     * @return What is drawn now.
     */
    private byte[] assertFollows(byte[] before, float scale) {
        final byte[] now = drawn(edges, scale);
        assertArrayEquals(drawn(new CanvasEdges(), scale), now);
        assertFalse(Arrays.equals(before, now));
        assertArrayEquals(now, drawn(edges, scale), "The second frame differs");
        return now;
    }

    /** Everything a link's path or look depends on is noticed. */
    @Test
    void testChangesAreDrawn() {
        final Edge edge = canvas.connect("from", "to");
        byte[] last = assertFollows(new byte[0], 1);
        to.rect.set(220, 150, 280, 190);
        last = assertFollows(last, 1);
        last = assertFollows(last, 2);
        edge.route(Route.CURVE);
        last = assertFollows(last, 2);
        edge.ports(new Port(Port.Side.TOP, 0), Port.AUTO);
        last = assertFollows(last, 2);
        edge.style(Style.builder().set(StyleKey.ARROW, "both").build());
        last = assertFollows(last, 2);
        canvas.connect("to", "from").route(Route.STRAIGHT);
        last = assertFollows(last, 2);
        to.visible(false);
        assertEquals(0, assertFollows(last, 2).length);
        to.visible(true);
        last = assertFollows(new byte[0], 2);
        canvas.clearEdges();
        assertEquals(0, assertFollows(last, 2).length);
    }

    /** Links that stay the same allocate nothing. */
    @Test
    @Tag("slow")
    void testAllocatesNothing() {
        Allocations.requireMeaningfulCounts();
        canvas.connect("from", "to").style(Style.builder().set(StyleKey.ARROW, "both").build());
        canvas.connect("to", "from").route(Route.CURVE);
        final DrawList list = new DrawList("test");
        final LayoutContext context = context(1);
        assertEquals(
                0,
                Allocations.perRun(
                        () -> {
                            list.clear();
                            edges.draw(canvas, list, context);
                        }));
    }

    /** Links that follow a node being dragged allocate nothing. */
    @Test
    @Tag("slow")
    void testDraggingAllocatesNothing() {
        Allocations.requireMeaningfulCounts();
        final Node<?> other = new Label("other", "Other");
        canvas.add(other);
        other.rect.set(300, 20, 340, 60);
        final Style style =
                Style.builder()
                        .set(StyleKey.ARROW, "both")
                        .set(StyleKey.CORNER, "round 6")
                        .set(StyleKey.DASH, List.of(6f, 3f))
                        .set(StyleKey.STROKES, 3f)
                        .build();
        canvas.connect("from", "to").style(style);
        canvas.connect("from", "other");
        canvas.connect("other", "to");
        canvas.connect("to", "from").route(Route.CURVE);
        final DrawList list = new DrawList("test");
        final LayoutContext context = context(1);
        final int[] frame = {0};
        for (Highlight highlight : Highlight.values()) {
            canvas.highlight = highlight;
            assertEquals(
                    0,
                    Allocations.perRun(
                            () -> {
                                final float x = 200 + ++frame[0] % 100;
                                to.rect.set(x, 150, x + 60, 190);
                                list.clear();
                                edges.draw(canvas, list, context);
                            }),
                    "With " + highlight);
        }
    }
}
