package com.ikalagaming.graphics.gui.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.flags.DrawFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.gui.util.RectFloat;

import org.joml.Vector2f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.function.Consumer;

/** Tests for the data the draw list sets up for the shaders. */
class DrawListTest {

    /** Vertices per quad, two triangles. */
    private static final int VERTICES_PER_QUAD = 6;

    /** Bytes per vertex, x and y floats. */
    private static final int BYTES_PER_VERTEX = DrawData.SIZE_OF_VERTEX;

    // Byte offsets of the fields in the buffers the shaders read, which DrawList writes. They are
    // a contract with the shaders, so they are spelled out here rather than taken from main code.

    /** The offset of the first point index in a draw command. */
    private static final int COMMAND_POINT_INDEX = 0;

    /** The offset of the first point detail index in a draw command. */
    private static final int COMMAND_DETAIL_INDEX = Integer.BYTES;

    /** The offset of the point count in a draw command. */
    private static final int COMMAND_POINT_COUNT = 2 * Integer.BYTES;

    /** The offset of the point detail count in a draw command. */
    private static final int COMMAND_DETAIL_COUNT = 3 * Integer.BYTES;

    /** The offset of the element type in a draw command. */
    private static final int COMMAND_TYPE = 4 * Integer.BYTES;

    /** The offset of the element style in a draw command. */
    private static final int COMMAND_STYLE = 5 * Integer.BYTES;

    /** The offset of the stroke width in a draw command. */
    private static final int COMMAND_STROKE = 6 * Integer.BYTES;

    /** The offset of the flags in a draw command. */
    private static final int COMMAND_FLAGS = 6 * Integer.BYTES + Float.BYTES;

    /** The offset of the x value of a point, the first of its four floats. */
    private static final int POINT_X = 0;

    /** The offset of the y value of a point. */
    private static final int POINT_Y = Float.BYTES;

    /** The offset of the a value of a point, the third float. */
    private static final int POINT_A = 2 * Float.BYTES;

    /** The offset of the b value of a point, the fourth float. */
    private static final int POINT_B = 3 * Float.BYTES;

    /** The offset of the edge fade in a point detail, after the radius. */
    private static final int DETAIL_EDGE_FADE = Float.BYTES;

    /** The offset of the color or texture index in a point detail. */
    private static final int DETAIL_COLOR_OR_TEXTURE = 2 * Float.BYTES;

    /** The offset of the tint in a point detail. */
    private static final int DETAIL_TINT = 2 * Float.BYTES + Integer.BYTES;

    /** The offset of the y position in a vertex. */
    private static final int VERTEX_Y = Float.BYTES;

    /** A single command read back out of the command buffer. */
    private record Command(
            int pointIndex,
            int detailIndex,
            int pointCount,
            int detailCount,
            DrawList.ElementType type,
            DrawList.ElementStyle style,
            float stroke,
            int flags) {}

    private DrawList drawList;

    @BeforeEach
    void setUp() {
        IkGui.createContext();
        // Don't read or write an .ini file
        IkGui.getIO().iniFilename = null;
        IkGui.getIO().displaySize.set(1000, 1000);
        drawList = new DrawList("Test");
    }

    @AfterEach
    void tearDown() {
        IkGui.destroyContext();
    }

    /**
     * Run some drawing, then read back the commands, checking that every command has exactly one
     * quad.
     *
     * @param draw The drawing to do.
     * @return The commands that were added.
     */
    private Command[] draw(Consumer<DrawList> draw) {
        drawList.clear();
        draw.accept(drawList);
        drawList.prepareForRender();

        final int commandCount = drawList.commandBuffer.limit() / DrawData.SIZE_OF_DRAW_COMMAND;
        final int vertexCount = drawList.vertexBuffer.limit() / BYTES_PER_VERTEX;
        assertEquals(
                commandCount * VERTICES_PER_QUAD,
                vertexCount,
                "Every command must have exactly one quad");

        Command[] commands = new Command[commandCount];
        for (int i = 0; i < commandCount; ++i) {
            final int offset = i * DrawData.SIZE_OF_DRAW_COMMAND;
            commands[i] =
                    new Command(
                            drawList.commandBuffer.getInt(offset + COMMAND_POINT_INDEX),
                            drawList.commandBuffer.getInt(offset + COMMAND_DETAIL_INDEX),
                            drawList.commandBuffer.getInt(offset + COMMAND_POINT_COUNT),
                            drawList.commandBuffer.getInt(offset + COMMAND_DETAIL_COUNT),
                            DrawList.ElementType.fromID(
                                    drawList.commandBuffer.getInt(offset + COMMAND_TYPE)),
                            DrawList.ElementStyle.fromID(
                                    drawList.commandBuffer.getInt(offset + COMMAND_STYLE)),
                            drawList.commandBuffer.getFloat(offset + COMMAND_STROKE),
                            drawList.commandBuffer.getInt(offset + COMMAND_FLAGS));
        }
        return commands;
    }

    private static void assertCommand(
            Command command,
            DrawList.ElementType type,
            DrawList.ElementStyle style,
            int pointCount) {
        assertEquals(type, command.type());
        assertEquals(style, command.style());
        assertEquals(pointCount, command.pointCount());
    }

    @Test
    void testLine() {
        Command[] commands = draw(list -> list.addLine(10, 10, 100, 50, Color.WHITE, 3));
        assertEquals(1, commands.length);
        assertCommand(
                commands[0], DrawList.ElementType.LINE_STRAIGHT, DrawList.ElementStyle.FILL, 2);
        assertEquals(2, commands[0].detailCount());
        assertEquals(3, commands[0].stroke(), 0.001f);
    }

    @Test
    void testCircles() {
        Command[] commands =
                draw(
                        list -> {
                            list.addCircle(50, 50, 20, Color.WHITE, 2);
                            list.addCircleFilled(150, 50, 20, Color.WHITE);
                        });
        assertEquals(2, commands.length);
        assertCommand(commands[0], DrawList.ElementType.CIRCLE, DrawList.ElementStyle.BORDER, 1);
        assertCommand(commands[1], DrawList.ElementType.CIRCLE, DrawList.ElementStyle.FILL, 1);
    }

    @Test
    void testTrianglesQuadsAndNgons() {
        Command[] commands =
                draw(
                        list -> {
                            list.addTriangle(0, 0, 10, 0, 5, 10, Color.WHITE, 1);
                            list.addTriangleFilled(0, 0, 10, 0, 5, 10, Color.WHITE);
                            list.addQuadFilled(0, 0, 10, 0, 10, 10, 0, 10, Color.WHITE);
                            list.addNgon(50, 50, 20, Color.WHITE, 6, 2);
                            list.addNgonFilled(50, 50, 20, Color.WHITE, 8);
                        });
        assertEquals(5, commands.length);
        assertCommand(commands[0], DrawList.ElementType.POLYGON, DrawList.ElementStyle.BORDER, 3);
        assertCommand(commands[1], DrawList.ElementType.POLYGON, DrawList.ElementStyle.FILL, 3);
        assertCommand(commands[2], DrawList.ElementType.POLYGON, DrawList.ElementStyle.FILL, 4);
        assertCommand(commands[3], DrawList.ElementType.POLYGON, DrawList.ElementStyle.BORDER, 6);
        assertCommand(commands[4], DrawList.ElementType.POLYGON, DrawList.ElementStyle.FILL, 8);
    }

    @Test
    void testCurves() {
        Command[] commands =
                draw(
                        list -> {
                            list.addBezierQuadratic(0, 0, 50, 100, 100, 0, Color.WHITE, 2);
                            list.addBezierCubic(0, 0, 30, 100, 70, -100, 100, 0, Color.WHITE, 2);
                            list.addArc(50, 50, 30, 0, (float) Math.PI, Color.WHITE, 2);
                        });
        assertEquals(3, commands.length);
        assertCommand(commands[0], DrawList.ElementType.LINE_BEZIER, DrawList.ElementStyle.FILL, 3);
        assertCommand(commands[1], DrawList.ElementType.LINE_BEZIER, DrawList.ElementStyle.FILL, 4);
        assertCommand(commands[2], DrawList.ElementType.LINE_ARC, DrawList.ElementStyle.FILL, 2);
    }

    @Test
    void testPolylines() {
        Vector2f[] points = {
            new Vector2f(0, 0), new Vector2f(50, 0), new Vector2f(50, 50), new Vector2f(0, 50)
        };
        Command[] open = draw(list -> list.addPolyline(points, 4, Color.WHITE, false, 2));
        assertEquals(3, open.length);
        for (Command command : open) {
            assertCommand(
                    command, DrawList.ElementType.LINE_STRAIGHT, DrawList.ElementStyle.FILL, 2);
        }

        Command[] closed = draw(list -> list.addPolyline(points, 4, Color.WHITE, true, 2));
        assertEquals(1, closed.length);
        assertCommand(closed[0], DrawList.ElementType.POLYGON, DrawList.ElementStyle.BORDER, 4);

        Command[] filled = draw(list -> list.addConvexPolyFilled(points, 4, Color.WHITE));
        assertEquals(1, filled.length);
        assertCommand(filled[0], DrawList.ElementType.POLYGON, DrawList.ElementStyle.FILL, 4);
    }

    @Test
    void testPaths() {
        Command[] rounded =
                draw(
                        list -> {
                            list.pathRect(10, 10, 110, 60, 8);
                            list.pathFillConvex(Color.WHITE);
                        });
        assertEquals(1, rounded.length);
        assertEquals(DrawList.ElementType.POLYGON, rounded[0].type());
        // Four corners with multiple points each
        assertTrue(rounded[0].pointCount() > 8);

        Command[] stroked =
                draw(
                        list -> {
                            list.pathLineTo(0, 0);
                            list.pathLineTo(50, 0);
                            list.pathLineToMergeDuplicate(50, 0);
                            list.pathBezierQuadraticCurveTo(75, 25, 50, 50, 4);
                            list.pathStroke(Color.WHITE, false, 2);
                        });
        // 1 straight segment, then 4 curve segments
        assertEquals(5, stroked.length);

        // The path is cleared after use
        Command[] empty = draw(list -> list.pathStroke(Color.WHITE, false, 2));
        assertEquals(0, empty.length);
    }

    @Test
    void testImages() {
        TextureHandle first = new TextureHandle(1, 0, 1, 1, Format.R8G8B8A8_UNORM);
        TextureHandle second = new TextureHandle(2, 0, 1, 1, Format.R8G8B8A8_UNORM);
        DrawTextures drawData = IkGui.getContext().drawTextures;
        drawData.clear();
        Command[] commands =
                draw(
                        list -> {
                            list.addImage(first, 0, 0, 64, 64);
                            list.addImageRounded(
                                    second, 100, 0, 164, 64, 0, 0, 1, 1, Color.WHITE, 8);
                            list.addImageQuad(first, 0, 100, 64, 100, 80, 164, 0, 164);
                        });
        assertEquals(3, commands.length);
        assertCommand(
                commands[0], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.TEXTURE, 2);
        assertCommand(
                commands[1], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.TEXTURE, 2);
        assertCommand(commands[2], DrawList.ElementType.POLYGON, DrawList.ElementStyle.TEXTURE, 4);

        // Each texture is registered once, and referenced by index in the point details
        assertEquals(2, drawData.textures.size());
        assertEquals(first, drawData.textures.get(0));
        assertEquals(second, drawData.textures.get(1));
        assertEquals(0, textureIndexOf(commands[0]));
        assertEquals(1, textureIndexOf(commands[1]));
        assertEquals(0, textureIndexOf(commands[2]));

        // The second point of a textured rect holds the texture coordinate range
        final int uvPoint = (commands[1].pointIndex() + 1) * DrawData.SIZE_OF_POINT;
        assertEquals(0, drawList.pointBuffer.getFloat(uvPoint + POINT_X), 0.001f);
        assertEquals(1, drawList.pointBuffer.getFloat(uvPoint + POINT_A), 0.001f);
    }

    /**
     * Read the texture index (color or texture ID) out of the first point detail of a command.
     *
     * @param command The command.
     * @return The texture index.
     */
    private int textureIndexOf(Command command) {
        final int offset = command.detailIndex() * DrawData.SIZE_OF_POINT_DETAIL;
        return drawList.pointDetailBuffer.getInt(offset + DETAIL_COLOR_OR_TEXTURE);
    }

    /**
     * Read the edge fade out of a point detail of a command.
     *
     * @param command The command.
     * @param detail Which of the command's details to read.
     * @return The edge fade.
     */
    private float edgeFadeOf(Command command, int detail) {
        final int offset = (command.detailIndex() + detail) * DrawData.SIZE_OF_POINT_DETAIL;
        return drawList.pointDetailBuffer.getFloat(offset + DETAIL_EDGE_FADE);
    }

    @Test
    void testRectangleEdgeFade() {
        final RectFloat window = new RectFloat(0, 0, 200, 100);
        Command[] commands =
                draw(
                        list -> {
                            // Faded on some edges, measured from a larger rect, and inverted
                            list.addRectFilledFaded(
                                    0,
                                    20,
                                    200,
                                    100,
                                    Color.WHITE,
                                    4,
                                    DrawFlags.ROUND_CORNERS_BOTTOM,
                                    new Vector4f(0, 8, 16, -4),
                                    window,
                                    true);
                            // No fade, so no fade rect and inverting does nothing
                            list.addRectFilledFaded(
                                    0,
                                    0,
                                    200,
                                    20,
                                    Color.WHITE,
                                    4,
                                    DrawFlags.ROUND_CORNERS_TOP,
                                    new Vector4f(0, 0, 0, 0),
                                    window,
                                    true);
                            // The same fade on every edge, measured from itself
                            list.addRectFilled(0, 0, 10, 10, Color.WHITE, 0, 0, 3);
                        });
        assertEquals(3, commands.length);

        assertCommand(commands[0], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.FILL, 2);
        assertEquals(DrawList.COMMAND_FLAG_INVERT_EDGE_FADE, commands[0].flags());
        // Left, top, right, bottom, with negative fades treated as hard edges
        assertEquals(0, edgeFadeOf(commands[0], 0), 0.001f);
        assertEquals(8, edgeFadeOf(commands[0], 1), 0.001f);
        assertEquals(16, edgeFadeOf(commands[0], 2), 0.001f);
        assertEquals(0, edgeFadeOf(commands[0], 3), 0.001f);
        final float[] fadeRect = point(commands[0].pointIndex() + 1);
        assertEquals(0, fadeRect[0], 0.001f);
        assertEquals(0, fadeRect[1], 0.001f);
        assertEquals(200, fadeRect[2], 0.001f);
        assertEquals(100, fadeRect[3], 0.001f);

        assertCommand(commands[1], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.FILL, 1);
        assertEquals(0, commands[1].flags());

        assertCommand(commands[2], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.FILL, 1);
        assertEquals(0, commands[2].flags());
        for (int i = 0; i < 4; ++i) {
            assertEquals(3, edgeFadeOf(commands[2], i), 0.001f);
        }
    }

    @Test
    void testRectangleFadesToAColor() {
        final int fadeColor = Color.rgba(10, 20, 30, 128);
        Command[] commands =
                draw(
                        list -> {
                            list.addRectFilledFaded(
                                    0,
                                    0,
                                    200,
                                    100,
                                    Color.WHITE,
                                    fadeColor,
                                    4,
                                    DrawFlags.ROUND_CORNERS_ALL,
                                    new Vector4f(8, 8, 8, 8),
                                    null,
                                    true);
                            // Nothing fades, so there is nothing to fade to
                            list.addRectFilledFaded(
                                    0,
                                    0,
                                    200,
                                    100,
                                    Color.WHITE,
                                    fadeColor,
                                    4,
                                    DrawFlags.ROUND_CORNERS_ALL,
                                    new Vector4f(0, 0, 0, 0),
                                    null,
                                    true);
                        });
        assertEquals(2, commands.length);

        assertEquals(
                DrawList.COMMAND_FLAG_INVERT_EDGE_FADE | DrawList.COMMAND_FLAG_FADE_TO_COLOR,
                commands[0].flags());
        // Each corner's tint is the color it fades to
        for (int i = 0; i < 4; ++i) {
            assertEquals(fadeColor, tintOf(commands[0], i));
        }

        assertEquals(0, commands[1].flags());
        for (int i = 0; i < 4; ++i) {
            assertEquals(Color.CLEAR, tintOf(commands[1], i));
        }
    }

    /**
     * Read the tint out of a point detail of a command.
     *
     * @param command The command.
     * @param detail Which of the command's details to read.
     * @return The tint.
     */
    private int tintOf(Command command, int detail) {
        final int offset = (command.detailIndex() + detail) * DrawData.SIZE_OF_POINT_DETAIL;
        return drawList.pointDetailBuffer.getInt(offset + DETAIL_TINT);
    }

    @Test
    void testRectangleOutlineEdgeFade() {
        Command[] commands =
                draw(
                        list -> {
                            list.addRectFaded(
                                    0,
                                    0,
                                    200,
                                    100,
                                    Color.WHITE,
                                    4,
                                    DrawFlags.ROUND_CORNERS_ALL,
                                    1,
                                    new Vector4f(0, 8, 0, 0),
                                    null,
                                    true);
                            list.addRect(0, 0, 10, 10, Color.WHITE, 0, 0, 1);
                        });
        assertEquals(2, commands.length);

        // No separate fade rect, so the fade is measured from the outline's own rectangle
        assertCommand(commands[0], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.BORDER, 1);
        assertEquals(DrawList.COMMAND_FLAG_INVERT_EDGE_FADE, commands[0].flags());
        assertEquals(8, edgeFadeOf(commands[0], 1), 0.001f);

        // Plain outlines don't fade
        assertCommand(commands[1], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.BORDER, 1);
        assertEquals(0, commands[1].flags());
        for (int i = 0; i < 4; ++i) {
            assertEquals(0, edgeFadeOf(commands[1], i), 0.001f);
        }
    }

    @Test
    void testFullyClippedShapesAreSkipped() {
        Command[] commands =
                draw(
                        list -> {
                            list.pushClipRect(0, 0, 100, 100);
                            list.addCircleFilled(500, 500, 10, Color.WHITE);
                            list.addLine(200, 200, 300, 300, Color.WHITE, 1);
                            list.addTriangleFilled(200, 200, 300, 200, 250, 300, Color.WHITE);
                            list.addCircleFilled(50, 50, 10, Color.WHITE);
                            list.popClipRect();
                        });
        assertEquals(1, commands.length);
        assertCommand(commands[0], DrawList.ElementType.CIRCLE, DrawList.ElementStyle.FILL, 1);
    }

    @Test
    void testGradients() {
        final int red = Color.rgba(255, 0, 0, 255);
        final int blue = Color.rgba(0, 0, 255, 255);
        Command[] commands =
                draw(
                        list -> {
                            list.addArc(50, 50, 30, 0, (float) Math.PI, red, blue, 2);
                            list.addArc(50, 50, 30, 0, (float) Math.PI, red, red, 2);
                            list.addTriangleFilledMultiColor(0, 0, 50, 0, 25, 50, red, blue, red);
                            list.addRectFilledMultiColor(0, 0, 50, 50, red, red, blue, blue);
                        });
        assertEquals(4, commands.length);
        assertCommand(commands[0], DrawList.ElementType.LINE_ARC, DrawList.ElementStyle.FILL, 2);
        assertEquals(2, commands[0].detailCount(), "Gradient arcs need a color for each end");
        assertEquals(1, commands[1].detailCount(), "Solid arcs only need one color");
        assertCommand(commands[2], DrawList.ElementType.POLYGON, DrawList.ElementStyle.FILL, 3);
        assertEquals(3, commands[2].detailCount(), "Multi-color triangles need a color per vertex");
        assertCommand(commands[3], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.FILL, 1);
        assertEquals(4, commands[3].detailCount());
    }

    @Test
    void testChannelsReorderCommands() {
        Command[] commands =
                draw(
                        list -> {
                            list.channelsSplit(2);
                            list.channelsSetCurrent(1);
                            list.addRectFilled(0, 0, 10, 10, Color.WHITE);
                            list.channelsSetCurrent(0);
                            list.addCircleFilled(50, 50, 5, Color.WHITE);
                            list.channelsMerge();
                        });
        assertEquals(2, commands.length);
        // Channel 0 comes first, even though it was drawn second
        assertEquals(DrawList.ElementType.CIRCLE, commands[0].type());
        assertEquals(DrawList.ElementType.RECTANGLE, commands[1].type());
    }

    @Test
    void testNestedSplitters() {
        final DrawListSplitter outer = new DrawListSplitter();
        final DrawListSplitter inner = new DrawListSplitter();
        Command[] commands =
                draw(
                        list -> {
                            outer.split(list, 2);
                            outer.setCurrentChannel(list, 1);
                            // Nested split inside outer channel 1
                            inner.split(list, 2);
                            inner.setCurrentChannel(list, 1);
                            list.addCircleFilled(50, 50, 5, Color.WHITE);
                            inner.setCurrentChannel(list, 0);
                            list.addLine(0, 0, 10, 10, Color.WHITE, 1);
                            inner.merge(list);
                            outer.setCurrentChannel(list, 0);
                            list.addRectFilled(0, 0, 10, 10, Color.WHITE);
                            outer.merge(list);
                        });
        assertEquals(3, commands.length);
        assertEquals(DrawList.ElementType.RECTANGLE, commands[0].type());
        assertEquals(DrawList.ElementType.LINE_STRAIGHT, commands[1].type());
        assertEquals(DrawList.ElementType.CIRCLE, commands[2].type());
    }

    @Test
    void testChannelBuffersGrow() {
        Command[] commands =
                draw(
                        list -> {
                            list.channelsSplit(3);
                            for (int i = 0; i < 200; ++i) {
                                list.channelsSetCurrent(i % 3);
                                list.addRectFilled(i, 0, i + 1, 10, Color.WHITE);
                            }
                            list.channelsMerge();
                        });
        assertEquals(200, commands.length);
    }

    @Test
    void testHorizontalAndVerticalLines() {
        Command[] commands =
                draw(
                        list -> {
                            list.addLineH(10, 50, 20, Color.WHITE, 1);
                            list.addLineV(30, 5, 60, Color.WHITE, 1);
                            // Fully transparent lines are skipped
                            list.addLineH(10, 50, 20, Color.CLEAR, 1);
                        });
        assertEquals(2, commands.length);
        assertCommand(commands[0], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.FILL, 1);
        assertCommand(commands[1], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.FILL, 1);
    }

    /**
     * Read a vertex position from the vertex buffer, after preparing for rendering.
     *
     * @param vertex The vertex index.
     * @return The position.
     */
    private Vector2f vertex(int vertex) {
        final int offset = vertex * BYTES_PER_VERTEX;
        return new Vector2f(
                drawList.vertexBuffer.getFloat(offset),
                drawList.vertexBuffer.getFloat(offset + VERTEX_Y));
    }

    /**
     * Read a point (x, y, a, b) from the point buffer, after preparing for rendering.
     *
     * @param point The point index.
     * @return The point values.
     */
    private float[] point(int point) {
        final int offset = point * DrawData.SIZE_OF_POINT;
        return new float[] {
            drawList.pointBuffer.getFloat(offset + POINT_X),
            drawList.pointBuffer.getFloat(offset + POINT_Y),
            drawList.pointBuffer.getFloat(offset + POINT_A),
            drawList.pointBuffer.getFloat(offset + POINT_B)
        };
    }

    @Test
    void testTransformedGlyphIsRotated() {
        final FontAtlas.CharInfo info = new FontAtlas.CharInfo('A');
        info.x = 5;
        info.y = 6;
        info.width = 10;
        info.height = 20;
        Command[] commands =
                draw(
                        list -> {
                            // Rotate 90 degrees around the label origin, then move to (100, 100)
                            list.pushTextTransform(0, 0, 0, 1, 100, 100);
                            list.addTransformedGlyph(0, 0, 10, 20, info, 0);
                            list.popTextTransform();
                        });
        assertEquals(1, commands.length);
        assertCommand(commands[0], DrawList.ElementType.TEXT, DrawList.ElementStyle.TEXTURE, 2);

        // (x, y) -> (-y, x): the glyph covers x 80 to 100, y 100 to 110, plus padding
        final Vector2f topLeft = vertex(0);
        final Vector2f bottomRight = vertex(2);
        assertEquals(79, topLeft.x, 0.001f);
        assertEquals(99, topLeft.y, 0.001f);
        assertEquals(101, bottomRight.x, 0.001f);
        assertEquals(111, bottomRight.y, 0.001f);

        // The rotated top left corner, with the rotation as (cos, sin)
        final float[] origin = point(commands[0].pointIndex());
        assertEquals(100, origin[0], 0.001f);
        assertEquals(100, origin[1], 0.001f);
        assertEquals(0, origin[2], 0.001f);
        assertEquals(1, origin[3], 0.001f);
        final float[] atlas = point(commands[0].pointIndex() + 1);
        assertEquals(5, atlas[0], 0.001f);
        assertEquals(10, atlas[2], 0.001f);
        assertEquals(20, atlas[3], 0.001f);
    }

    @Test
    void testTransformedGlyphLabelClip() {
        final FontAtlas.CharInfo info = new FontAtlas.CharInfo('A');
        info.width = 10;
        info.height = 20;
        Command[] commands =
                draw(
                        list -> {
                            list.pushClipRect(0, 0, 1000, 1000);
                            list.pushTextTransform(0, 0, 1, 0, 0, 0);
                            // A label space clip rect, which is not intersected with the screen
                            // clip rect
                            list.pushClipRect(-50, 0, 5, 20, true);
                            list.addTransformedGlyph(0, 0, 10, 20, info, 0);
                            // Entirely outside the label clip rect
                            list.addTransformedGlyph(20, 0, 30, 20, info, 0);
                            list.popClipRect();
                            list.popTextTransform();
                            list.popClipRect();
                        });
        assertEquals(1, commands.length);
        assertCommand(commands[0], DrawList.ElementType.TEXT, DrawList.ElementStyle.TEXTURE, 3);
        // The clip rect relative to the glyph top left
        final float[] clip = point(commands[0].pointIndex() + 2);
        assertEquals(-50, clip[0], 0.001f);
        assertEquals(0, clip[1], 0.001f);
        assertEquals(5, clip[2], 0.001f);
        assertEquals(20, clip[3], 0.001f);
    }

    @Test
    void testImageView() {
        TextureHandle texture = new TextureHandle(1, 0, 4, 4, Format.R8G8B8A8_UNORM);
        TextureView view =
                new TextureView(TextureView.Channel.ALPHA, 2, 1.5f, true, false, true, true);
        Command[] commands =
                draw(list -> list.addImageView(texture, 0, 0, 64, 32, 0.25f, 0, 0.75f, 1, view));
        assertEquals(1, commands.length);
        assertCommand(
                commands[0], DrawList.ElementType.RECTANGLE, DrawList.ElementStyle.TEXTURE, 3);
        assertEquals(DrawList.COMMAND_FLAG_TEXTURE_VIEW, commands[0].flags());
        final float[] uv = point(commands[0].pointIndex() + 1);
        assertEquals(0.25f, uv[0], 0.001f);
        assertEquals(0.75f, uv[2], 0.001f);
        // Channel and mip, then exposure and the option bits: nearest, normal and checker
        final float[] how = point(commands[0].pointIndex() + 2);
        assertEquals(5, how[0], 0.001f);
        assertEquals(2, how[1], 0.001f);
        assertEquals(1.5f, how[2], 0.001f);
        assertEquals(1 | 4 | 8, (int) how[3]);
    }
}
