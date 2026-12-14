package com.ikalagaming.converter.workbench;

import lombok.NonNull;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * A node's points, like a sweep's control points, as handles dragged in the 3D view. A drag moves
 * the handle as the mouse moves, and sets the node's points once, when let go, so it is one edit
 * and the part is made again only then.
 */
final class PointHandles implements SceneView.Handles {
    /** The points, x, y, z each, in meters. */
    private final List<double[]> points;

    /** Gets the points' new text when a drag ends. */
    private final Consumer<String> edited;

    /**
     * Make handles.
     *
     * @param points The points.
     * @param edited Gets the points' new text when a drag ends.
     */
    PointHandles(@NonNull List<double[]> points, @NonNull Consumer<String> edited) {
        this.points = new ArrayList<>(points);
        this.edited = edited;
    }

    /**
     * Read points as nodes write them: x, y, z, each point separated by semicolons.
     *
     * @param text The text.
     * @return The points, or null if the text isn't points.
     */
    static @Nullable List<double[]> parse(@NonNull String text) {
        final List<double[]> out = new ArrayList<>();
        for (String point : text.split(";")) {
            if (point.isBlank()) {
                continue;
            }
            final String[] parts = point.split(",");
            if (parts.length != 3) {
                return null;
            }
            final double[] xyz = new double[3];
            try {
                for (int i = 0; i < 3; ++i) {
                    xyz[i] = Double.parseDouble(parts[i].strip());
                }
            } catch (NumberFormatException e) {
                // An expression or a parameter, which can't be dragged
                return null;
            }
            out.add(xyz);
        }
        return out;
    }

    /**
     * Write points as nodes read them, to a tenth of a millimeter.
     *
     * @param points The points.
     * @return The text.
     */
    static String format(@NonNull List<double[]> points) {
        final StringBuilder out = new StringBuilder();
        for (double[] point : points) {
            if (!out.isEmpty()) {
                out.append("; ");
            }
            for (int i = 0; i < 3; ++i) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(number(point[i]));
            }
        }
        return out.toString();
    }

    /**
     * A coordinate to a tenth of a millimeter, without trailing zeros.
     *
     * @param value The coordinate, in meters.
     * @return Its text.
     */
    static String number(double value) {
        String text = String.format(Locale.ROOT, "%.4f", value);
        text = text.replaceAll("0+$", "").replaceAll("\\.$", "");
        return "-0".equals(text) ? "0" : text;
    }

    @Override
    public int count() {
        return points.size();
    }

    @Override
    public void position(int index, @NonNull Vector3d out) {
        final double[] point = points.get(index);
        out.set(point[0], point[1], point[2]);
    }

    @Override
    public void moved(int index, @NonNull Vector3d to, boolean done) {
        points.set(index, new double[] {to.x, to.y, to.z});
        if (done) {
            edited.accept(format(points));
        }
    }
}
