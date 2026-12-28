package com.ikalagaming.rpg.content;

import com.ikalagaming.rpg.RpgStrings;

import java.math.BigDecimal;

/**
 * Lengths and angles. Files say meters and degrees; the game keeps thousandths of them as whole
 * numbers, so results are exact.
 */
public final class Units {

    /** How many of our units are in one of a file's. */
    public static final int THOUSAND = 1000;

    /** The biggest a plain number in the rules can be. */
    public static final double BIGGEST_NUMBER = 1_000_000;

    /** A whole turn. */
    public static final int FULL_TURN = 360 * THOUSAND;

    /** The furthest from the corner anything can be, in meters. Areas still fit in a long. */
    private static final int FURTHEST = 100_000;

    /**
     * A number from a file in thousandths.
     *
     * @param value The number, such as 2.35 meters.
     * @return The number of thousandths, exactly, such as 2350.
     * @throws IllegalArgumentException If it has more than three decimals or is too big.
     */
    public static int thousandths(double value) {
        if (!Double.isFinite(value) || Math.abs(value) > FURTHEST) {
            throw new IllegalArgumentException(RpgStrings.format("NUMBER_TOO_BIG", FURTHEST));
        }
        try {
            // The shortest text that gives this double, which is what the file said
            return BigDecimal.valueOf(value).movePointRight(3).intValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(RpgStrings.format("NUMBER_TOO_FINE", value), e);
        }
    }

    /**
     * An angle from zero up to a whole turn.
     *
     * @param turn The angle, in thousandths of a degree clockwise.
     * @return The same angle within one turn.
     */
    public static int withinTurn(int turn) {
        return Math.floorMod(turn, FULL_TURN);
    }

    /**
     * Thousandths as a file would say them.
     *
     * @param value The number of thousandths.
     * @return The number, such as 2.35.
     */
    public static String text(int value) {
        return BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString();
    }

    private Units() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
