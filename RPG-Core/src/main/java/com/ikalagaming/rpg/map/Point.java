package com.ikalagaming.rpg.map;

import com.ikalagaming.rpg.content.Units;

import lombok.NonNull;

/**
 * A place on a map, or a step from one place to another, in thousandths of a meter.
 *
 * @param x How far right, which is east.
 * @param y How far down, which is south.
 */
public record Point(int x, int y) {

    /** No step at all. */
    public static final Point ZERO = new Point(0, 0);

    /**
     * How far this is from another place.
     *
     * @param other The other place.
     * @return The distance.
     */
    public double distance(@NonNull Point other) {
        final double across = (double) other.x - x;
        final double down = (double) other.y - y;
        // The same on every computer, which Math.hypot doesn't promise
        return Math.sqrt(across * across + down * down);
    }

    /**
     * This place and a step from it.
     *
     * @param step The step.
     * @return Where that leads.
     */
    public Point plus(@NonNull Point step) {
        return new Point(x + step.x, y + step.y);
    }

    /**
     * How far someone here is turned who looks at another place. Those who aren't turned look down
     * the map.
     *
     * @param other The place.
     * @return The turn, in thousandths of a degree clockwise as seen from above.
     */
    public int turnTo(@NonNull Point other) {
        final double angle = StrictMath.atan2((double) x - other.x, (double) other.y - y);
        return Units.withinTurn(
                (int) StrictMath.rint(StrictMath.toDegrees(angle) * Units.THOUSAND));
    }

    /**
     * This step turned around its start, the same on every computer.
     *
     * @param turn How far, in thousandths of a degree clockwise as seen from above.
     * @return The turned step.
     */
    public Point turned(int turn) {
        final int within = Units.withinTurn(turn);
        if (within == 0) {
            return this;
        }
        final double angle = StrictMath.toRadians(within / (double) Units.THOUSAND);
        final double cos = StrictMath.cos(angle);
        final double sin = StrictMath.sin(angle);
        return new Point(
                (int) StrictMath.rint(x * cos - y * sin), (int) StrictMath.rint(x * sin + y * cos));
    }

    @Override
    public String toString() {
        return "[" + Units.text(x) + ", " + Units.text(y) + "]";
    }
}
