package com.ikalagaming.graphics.ui.graph;

import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.util.FloatArrayList;

import lombok.NonNull;

import java.util.Locale;

/**
 * How to draw a path: its width and color, dashes, parallel strokes, how it turns corners and
 * whether it ends in arrowheads. Sizes are in pixels. Paths are polylines; curves are flattened
 * into one first, so dashes and strokes follow them too.
 *
 * @param width How thick each stroke is.
 * @param color The packed color.
 * @param dash On and off lengths that repeat along the path, or null for a solid line.
 * @param strokes How many parallel lines to draw, at least 1.
 * @param strokeGap The space between parallel lines.
 * @param corner How the path turns corners.
 * @param arrow Which ends get an arrowhead.
 */
public record PathStroke(
        float width,
        int color,
        float[] dash,
        int strokes,
        float strokeGap,
        @NonNull Corner corner,
        @NonNull Arrow arrow) {

    /** How a path turns a corner. */
    public enum CornerKind {
        /** A sharp corner. */
        SHARP,
        /** A rounded corner. */
        ROUND,
        /** A corner cut off with a straight line. */
        CHAMFER
    }

    /**
     * How a path turns corners.
     *
     * @param kind The kind of corner.
     * @param size How far from the corner the rounding or cut starts, in pixels.
     */
    public record Corner(@NonNull CornerKind kind, float size) {
        /** Sharp corners. */
        public static final Corner SHARP = new Corner(CornerKind.SHARP, 0);

        /**
         * Read a corner from a style: {@code sharp}, {@code round 6} or {@code chamfer 4}.
         *
         * @param words The style value.
         * @param unit Pixels per UI unit, for the size.
         * @return The corner, sharp if it isn't understood.
         */
        public static Corner parse(String words, float unit) {
            if (words == null) {
                return SHARP;
            }
            String[] parts = words.trim().split("\\s+");
            float size = 0;
            if (parts.length > 1) {
                try {
                    size = Float.parseFloat(parts[1]) * unit;
                } catch (NumberFormatException e) {
                    return SHARP;
                }
            }
            return switch (parts[0].toLowerCase(Locale.ROOT)) {
                case "round" -> new Corner(CornerKind.ROUND, size);
                case "chamfer" -> new Corner(CornerKind.CHAMFER, size);
                default -> SHARP;
            };
        }
    }

    /** Which ends of a path get an arrowhead. */
    public enum Arrow {
        /** No arrowheads. */
        NONE,
        /** An arrowhead at the start. */
        START,
        /** An arrowhead at the end. */
        END,
        /** Arrowheads at both ends. */
        BOTH;

        /**
         * Read arrows from a style: {@code none}, {@code start}, {@code end} or {@code both}.
         *
         * @param words The style value.
         * @return The arrows, none if it isn't understood.
         */
        public static Arrow parse(String words) {
            if (words == null) {
                return NONE;
            }
            return switch (words.trim().toLowerCase(Locale.ROOT)) {
                case "start" -> START;
                case "end" -> END;
                case "both" -> BOTH;
                default -> NONE;
            };
        }
    }

    /** Numbers in a line piece: the x and y of its start, then of its end. */
    private static final int SEGMENT_FLOATS = 4;

    /** How many line pieces a rounded corner or a curve is flattened into. */
    private static final int CURVE_STEPS = 8;

    /** The shortest an arrowhead gets, in pixels, so thin lines still get a visible one. */
    private static final float MIN_ARROW_LENGTH = 6;

    /** How long an arrowhead is for each pixel of line width. */
    private static final float ARROW_LENGTH_PER_WIDTH = 4;

    /** How wide an arrowhead's base is for each pixel of its length. */
    private static final float ARROW_WIDTH_PER_LENGTH = 1;

    /**
     * How far apart the middles of the outermost parallel strokes are.
     *
     * @return The distance in pixels, 0 for a single stroke.
     */
    private float strokeSpread() {
        return (Math.max(1, strokes) - 1) * (width + strokeGap);
    }

    /**
     * How long the arrowheads are: in proportion to the line width, and wider by the spread of
     * parallel strokes, so the base covers all of them.
     *
     * @return The length from base to tip, in pixels.
     */
    public float arrowLength() {
        float single = Math.max(MIN_ARROW_LENGTH, width * ARROW_LENGTH_PER_WIDTH);
        return single + strokeSpread() / ARROW_WIDTH_PER_LENGTH;
    }

    /**
     * How far the strokes stop short of an end with an arrowhead, so they end under the arrowhead
     * instead of poking out past its narrow tip. They stop half a line width past the base, so
     * there is no gap between line and arrowhead.
     *
     * @return The distance from the tip, in pixels.
     */
    public float arrowTrim() {
        return arrowLength() - width / 2;
    }

    /** The paths between a link's path and its shape, kept so working shapes out makes nothing. */
    public static final class Scratch {
        /** A curve as a polyline. */
        private final Polyline flat = new Polyline();

        /** The path with its corners turned. */
        private final Polyline cornered = new Polyline();

        /** The part of it lines are drawn along. */
        private final Polyline trimmed = new Polyline();

        /** One of the parallel strokes. */
        private final Polyline offset = new Polyline();
    }

    /**
     * Everything there is to draw of a path, worked out once so that a path that stays the same can
     * be drawn every frame without working it out again. Working it out again reuses its room.
     */
    public static final class Shape {
        /** How it is drawn, or null before it is worked out. */
        private PathStroke stroke;

        /** The pieces of its lines, each the x and y of its start, then of its end. */
        private final FloatArrayList lines = new FloatArrayList();

        /** Its arrowheads, each the x and y of a point it points away from, then of its tip. */
        private final FloatArrayList arrows = new FloatArrayList();

        /**
         * Draw it. This allocates nothing.
         *
         * @param drawList Where to draw.
         */
        public void draw(@NonNull DrawList drawList) {
            for (int i = 0; i < lines.size(); i += SEGMENT_FLOATS) {
                drawList.addLine(
                        lines.getFloat(i),
                        lines.getFloat(i + 1),
                        lines.getFloat(i + 2),
                        lines.getFloat(i + 3),
                        stroke.color,
                        stroke.width);
            }
            for (int i = 0; i < arrows.size(); i += SEGMENT_FLOATS) {
                stroke.drawArrow(
                        drawList,
                        arrows.getFloat(i),
                        arrows.getFloat(i + 1),
                        arrows.getFloat(i + 2),
                        arrows.getFloat(i + 3),
                        stroke.arrowLength());
            }
        }

        /**
         * Add an arrowhead.
         *
         * @param path The path it is on.
         * @param behind The point it points away from.
         * @param tip The point its tip is at.
         */
        private void addArrow(@NonNull Polyline path, int behind, int tip) {
            arrows.addFloat(path.x(behind));
            arrows.addFloat(path.y(behind));
            arrows.addFloat(path.x(tip));
            arrows.addFloat(path.y(tip));
        }
    }

    /**
     * Work out what to draw for a path.
     *
     * @param points The polyline, at least two points.
     * @param scratch Paths to work in.
     * @param out Receives what to draw, nothing for fewer points.
     */
    public void shape(@NonNull Polyline points, @NonNull Scratch scratch, @NonNull Shape out) {
        out.stroke = this;
        out.lines.clear();
        out.arrows.clear();
        if (points.size() < 2) {
            return;
        }
        final Polyline path = cornered(points, corner, scratch.cornered);
        final boolean startArrow = arrow == Arrow.START || arrow == Arrow.BOTH;
        final boolean endArrow = arrow == Arrow.END || arrow == Arrow.BOTH;
        final float trim = arrowTrim();
        final Polyline line =
                trimmed(path, startArrow ? trim : 0, endArrow ? trim : 0, scratch.trimmed);
        final int count = Math.max(1, strokes);
        for (int k = 0; k < count && line.size() >= 2; ++k) {
            final float distance = (k - (count - 1) / 2.0f) * (width + strokeGap);
            addSegments(
                    distance == 0 ? line : offset(line, distance, scratch.offset), dash, out.lines);
        }
        // The arrowheads point along the untrimmed ends, with their tips on the path's ends
        if (endArrow) {
            out.addArrow(path, path.size() - 2, path.size() - 1);
        }
        if (startArrow) {
            out.addArrow(path, 1, 0);
        }
    }

    /**
     * Cut lengths off the ends of a polyline, measured along it.
     *
     * @param points The polyline.
     * @param fromStart How much to cut off the start.
     * @param fromEnd How much to cut off the end.
     * @param out Receives the shorter polyline, if anything is cut off.
     * @return The shorter polyline, empty if nothing is left; the one given if nothing is cut off.
     */
    static Polyline trimmed(
            @NonNull Polyline points, float fromStart, float fromEnd, @NonNull Polyline out) {
        if (fromStart <= 0 && fromEnd <= 0) {
            return points;
        }
        out.clear();
        float total = 0;
        for (int i = 0; i + 1 < points.size(); ++i) {
            total += points.length(i);
        }
        final float start = Math.max(0, fromStart);
        final float end = total - Math.max(0, fromEnd);
        if (end - start <= 1e-4f) {
            return out;
        }
        float walked = 0;
        for (int i = 0; i + 1 < points.size(); ++i) {
            final float length = points.length(i);
            final float next = walked + length;
            if (next > start && walked < end && length > 0) {
                if (out.size() == 0) {
                    addBetween(points, i, Math.max(0, start - walked) / length, out);
                }
                addBetween(points, i, (Math.min(end, next) - walked) / length, out);
            }
            walked = next;
        }
        return out;
    }

    /**
     * Add a point between a point of a polyline and the next.
     *
     * @param points The polyline.
     * @param index The point.
     * @param t How far toward the next, from 0 to 1.
     * @param out Receives the point.
     */
    private static void addBetween(
            @NonNull Polyline points, int index, float t, @NonNull Polyline out) {
        out.add(
                points.x(index) + (points.x(index + 1) - points.x(index)) * t,
                points.y(index) + (points.y(index + 1) - points.y(index)) * t);
    }

    /**
     * Work out what to draw for a cubic bezier curve, flattened so it can be dashed and stroked
     * like any path.
     *
     * @param curve The start, the two control points and the end.
     * @param scratch Paths to work in.
     * @param out Receives what to draw.
     */
    public void curve(@NonNull Polyline curve, @NonNull Scratch scratch, @NonNull Shape out) {
        flattenCubic(curve, CURVE_STEPS * 3, scratch.flat);
        shape(scratch.flat, scratch, out);
    }

    /**
     * Draw an arrowhead pointing from one point toward another, with its tip at the second.
     *
     * @param drawList Where to draw.
     * @param fromX The x of a point behind the tip, giving the direction.
     * @param fromY Its y.
     * @param tipX The tip's x.
     * @param tipY The tip's y.
     * @param size The arrowhead's length.
     */
    private void drawArrow(
            DrawList drawList, float fromX, float fromY, float tipX, float tipY, float size) {
        float dx = tipX - fromX;
        float dy = tipY - fromY;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 1e-4f) {
            return;
        }
        dx /= length;
        dy /= length;
        float baseX = tipX - dx * size;
        float baseY = tipY - dy * size;
        float half = size * ARROW_WIDTH_PER_LENGTH / 2;
        drawList.addTriangleFilled(
                tipX,
                tipY,
                baseX - dy * half,
                baseY + dx * half,
                baseX + dy * half,
                baseY - dx * half,
                color);
    }

    /**
     * Turn a polyline's corners: leave them sharp, round them, or cut them off.
     *
     * @param points The polyline.
     * @param corner How to turn corners.
     * @param out Receives the new polyline, if any corner changes.
     * @return The new polyline, which may have more points; the one given if it stays as it is.
     */
    static Polyline cornered(
            @NonNull Polyline points, @NonNull Corner corner, @NonNull Polyline out) {
        if (corner.kind() == CornerKind.SHARP || corner.size() <= 0 || points.size() < 3) {
            return points;
        }
        out.clear();
        out.add(points.x(0), points.y(0));
        for (int i = 1; i < points.size() - 1; ++i) {
            final float x = points.x(i);
            final float y = points.y(i);
            final float in = points.length(i - 1);
            final float leaving = points.length(i);
            // Each corner can use up to half of each side, so neighboring corners don't overlap
            final float size = Math.min(corner.size(), Math.min(in, leaving) / 2);
            if (size <= 1e-4f) {
                out.add(x, y);
                continue;
            }
            final float enterX = (points.x(i - 1) - x) * (size / in) + x;
            final float enterY = (points.y(i - 1) - y) * (size / in) + y;
            final float leaveX = (points.x(i + 1) - x) * (size / leaving) + x;
            final float leaveY = (points.y(i + 1) - y) * (size / leaving) + y;
            if (corner.kind() == CornerKind.CHAMFER) {
                out.add(enterX, enterY);
                out.add(leaveX, leaveY);
            } else {
                // A quadratic curve through the corner, close to a circular arc for right angles
                for (int step = 0; step <= CURVE_STEPS; ++step) {
                    final float t = (float) step / CURVE_STEPS;
                    final float u = 1 - t;
                    out.add(
                            u * u * enterX + 2 * u * t * x + t * t * leaveX,
                            u * u * enterY + 2 * u * t * y + t * t * leaveY);
                }
            }
        }
        out.add(points.x(points.size() - 1), points.y(points.size() - 1));
        return out;
    }

    /**
     * Move a polyline sideways by a distance, keeping its corners joined, for parallel strokes.
     * Positive distances move it to the left of its direction in screen coordinates, where y points
     * down.
     *
     * @param points The polyline.
     * @param distance How far to move it.
     * @param out Receives the moved polyline.
     * @return The moved polyline.
     */
    static Polyline offset(@NonNull Polyline points, float distance, @NonNull Polyline out) {
        out.clear();
        // The unit normal of the line into each point, pointing to its left; zero if there is none
        float beforeX = 0;
        float beforeY = 0;
        for (int i = 0; i < points.size(); ++i) {
            float afterX = 0;
            float afterY = 0;
            final float length = i + 1 < points.size() ? points.length(i) : 0;
            if (length >= 1e-6f) {
                afterX = (points.y(i + 1) - points.y(i)) / length;
                afterY = -(points.x(i + 1) - points.x(i)) / length;
            }
            float shiftX = (beforeX + afterX) * distance;
            float shiftY = (beforeY + afterY) * distance;
            if ((beforeX != 0 || beforeY != 0) && (afterX != 0 || afterY != 0)) {
                // A miter join: along the average normal, long enough to keep the strokes apart
                float x = beforeX + afterX;
                float y = beforeY + afterY;
                if (x * x + y * y < 1e-8f) {
                    x = afterX;
                    y = afterY;
                }
                final float scale = 1 / (float) Math.sqrt(x * x + y * y);
                x *= scale;
                y *= scale;
                final float cos = Math.max(0.25f, x * afterX + y * afterY);
                shiftX = x * (distance / cos);
                shiftY = y * (distance / cos);
            }
            out.add(points.x(i) + shiftX, points.y(i) + shiftY);
            beforeX = afterX;
            beforeY = afterY;
        }
        return out;
    }

    /**
     * Split a polyline into the lines to draw: one per piece for a solid line, or the "on" parts of
     * a dash pattern, which continues around corners.
     *
     * @param points The polyline.
     * @param dash On and off lengths, or null or empty for a solid line.
     * @param out The lines are added to it, each the x and y of its start, then of its end.
     */
    static void addSegments(@NonNull Polyline points, float[] dash, @NonNull FloatArrayList out) {
        boolean solid = dash == null || dash.length == 0;
        float patternLength = 0;
        if (!solid) {
            for (float part : dash) {
                patternLength += Math.max(0, part);
            }
            solid = patternLength <= 1e-4f;
        }
        int dashIndex = 0;
        float dashLeft = solid ? 0 : dash[0];
        for (int i = 0; i + 1 < points.size(); ++i) {
            final float length = points.length(i);
            if (solid) {
                if (length > 0) {
                    out.addFloat(points.x(i));
                    out.addFloat(points.y(i));
                    out.addFloat(points.x(i + 1));
                    out.addFloat(points.y(i + 1));
                }
                continue;
            }
            float walked = 0;
            while (walked < length) {
                final float step = Math.min(dashLeft, length - walked);
                if (dashIndex % 2 == 0 && step > 0) {
                    addSegment(points, i, walked / length, (walked + step) / length, out);
                }
                walked += step;
                dashLeft -= step;
                if (dashLeft <= 1e-4f) {
                    dashIndex = (dashIndex + 1) % dash.length;
                    dashLeft = dash[dashIndex];
                }
            }
        }
    }

    /**
     * Add part of the line from a point of a polyline to the next.
     *
     * @param points The polyline.
     * @param index The point.
     * @param from How far toward the next the part starts, from 0 to 1.
     * @param to How far toward the next it ends.
     * @param out Receives its start and end.
     */
    private static void addSegment(
            @NonNull Polyline points,
            int index,
            float from,
            float to,
            @NonNull FloatArrayList out) {
        final float x = points.x(index);
        final float y = points.y(index);
        final float dx = points.x(index + 1) - x;
        final float dy = points.y(index + 1) - y;
        out.addFloat(x + dx * from);
        out.addFloat(y + dy * from);
        out.addFloat(x + dx * to);
        out.addFloat(y + dy * to);
    }

    /**
     * Flatten a cubic bezier curve into a polyline.
     *
     * @param curve The start, the two control points and the end.
     * @param steps How many lines to use.
     * @param out Receives the polyline, steps + 1 points.
     */
    static void flattenCubic(@NonNull Polyline curve, int steps, @NonNull Polyline out) {
        out.clear();
        for (int i = 0; i <= steps; ++i) {
            final float t = (float) i / steps;
            final float u = 1 - t;
            final float a = u * u * u;
            final float b = 3 * u * u * t;
            final float c = 3 * u * t * t;
            final float d = t * t * t;
            out.add(
                    a * curve.x(0) + b * curve.x(1) + c * curve.x(2) + d * curve.x(3),
                    a * curve.y(0) + b * curve.y(1) + c * curve.y(2) + d * curve.y(3));
        }
    }
}
