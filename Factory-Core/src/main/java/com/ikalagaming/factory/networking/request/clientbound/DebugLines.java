package com.ikalagaming.factory.networking.request.clientbound;

import com.ikalagaming.factory.networking.base.Request;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Lines the server wants drawn in the world for debugging, such as a path from {@code /nav}. Lines
 * come on channels: new lines on a channel replace the ones it had, and none clears it.
 *
 * <p>Fields have setters and there is a no-argument constructor, so remote connections can
 * serialize it. A local connection passes the object itself, so nothing may change it after it is
 * sent.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DebugLines implements Request {

    /** How many numbers {@link #points} has per line: x, y and z at each end. */
    public static final int NUMBERS_PER_LINE = 6;

    /** How many units {@link #points} has per meter. */
    public static final int UNITS_PER_METER = 16;

    /** The channel, whose lines these replace. */
    private String channel = "";

    /** Each line's ends, x, y and z at each, in 1/16 m. */
    private List<Integer> points = new ArrayList<>();

    /** Each line's color as 0xRRGGBBAA, in the same order. */
    private List<Integer> colors = new ArrayList<>();

    /**
     * Lines on a channel, with none yet.
     *
     * @param channel The channel.
     */
    public DebugLines(@NonNull String channel) {
        this.channel = channel;
    }

    /**
     * Add a line.
     *
     * @param fromX Where it starts, in meters.
     * @param fromY Where it starts, in meters.
     * @param fromZ Where it starts, in meters.
     * @param toX Where it ends, in meters.
     * @param toY Where it ends, in meters.
     * @param toZ Where it ends, in meters.
     * @param color Its color as 0xRRGGBBAA.
     */
    public void add(
            double fromX,
            double fromY,
            double fromZ,
            double toX,
            double toY,
            double toZ,
            int color) {
        points.add(units(fromX));
        points.add(units(fromY));
        points.add(units(fromZ));
        points.add(units(toX));
        points.add(units(toY));
        points.add(units(toZ));
        colors.add(color);
    }

    /**
     * How many lines there are.
     *
     * @return The count.
     */
    public int size() {
        return colors.size();
    }

    /**
     * Meters in units of 1/16 m.
     *
     * @param meters The distance.
     * @return The nearest whole number of units.
     */
    private static int units(double meters) {
        return (int) Math.round(meters * UNITS_PER_METER);
    }

    @Override
    public void handleUsing(@NonNull ClientBoundRequestHandler handler) {
        handler.handle(this);
    }
}
