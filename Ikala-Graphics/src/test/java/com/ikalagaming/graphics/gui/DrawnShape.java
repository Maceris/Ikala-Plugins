package com.ikalagaming.graphics.gui;

import com.ikalagaming.graphics.gui.data.DrawData;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.util.RectFloat;

import java.util.ArrayList;
import java.util.List;

/**
 * A shape read back from a draw list.
 *
 * @param type The type of shape.
 * @param points Four floats for each point, whose meaning depends on the type.
 * @param color The color of the first point.
 */
record DrawnShape(DrawList.ElementType type, float[] points, int color) {

    /**
     * Read all the shapes in a draw list that was rendered.
     *
     * @param list The draw list.
     * @return The shapes, in the order they are drawn.
     */
    static List<DrawnShape> of(DrawList list) {
        return read(list, 0, list.commandBuffer.limit());
    }

    /**
     * Read the shapes added to a draw list that is still being filled.
     *
     * @param list The draw list.
     * @param from The position of the command buffer before adding the shapes.
     * @return The shapes, in the order they were added.
     */
    static List<DrawnShape> since(DrawList list, int from) {
        return read(list, from, list.commandBuffer.position());
    }

    private static List<DrawnShape> read(DrawList list, int from, int to) {
        final List<DrawnShape> shapes = new ArrayList<>();
        for (int offset = from; offset < to; offset += DrawData.SIZE_OF_DRAW_COMMAND) {
            final int point = list.commandBuffer.getInt(offset) * DrawData.SIZE_OF_POINT;
            final int detail =
                    list.commandBuffer.getInt(offset + 4) * DrawData.SIZE_OF_POINT_DETAIL;
            final float[] points = new float[list.commandBuffer.getInt(offset + 8) * 4];
            for (int i = 0; i < points.length; ++i) {
                points[i] = list.pointBuffer.getFloat(point + i * Float.BYTES);
            }
            shapes.add(
                    new DrawnShape(
                            DrawList.ElementType.fromID(list.commandBuffer.getInt(offset + 16)),
                            points,
                            list.pointDetailBuffer.getInt(detail + 2 * Float.BYTES)));
        }
        return shapes;
    }

    /**
     * The bounds of a rectangle or circle, which has its center and size as the first point.
     *
     * @return The bounds.
     */
    RectFloat bounds() {
        final float halfWidth = points[2] / 2;
        final float halfHeight = points[3] / 2;
        return new RectFloat(
                points[0] - halfWidth,
                points[1] - halfHeight,
                points[0] + halfWidth,
                points[1] + halfHeight);
    }
}
