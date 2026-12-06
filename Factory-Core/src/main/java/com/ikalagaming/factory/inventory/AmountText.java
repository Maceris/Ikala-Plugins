package com.ikalagaming.factory.inventory;

import lombok.NonNull;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.OptionalLong;

/**
 * Amounts as players type them: {@code 64}, {@code 1,000}, {@code 1k}, {@code 1.5m}, up to the
 * suffixes {@link CountText} shows, and for taking, {@code half} and {@code all}. See the
 * Inventories design doc, "Taking and Depositing".
 */
public final class AmountText {

    /** Takes half of what there is. */
    public static final String HALF = "half";

    /** Takes all of it. */
    public static final String ALL = "all";

    /** The suffixes, longest first so {@code qa} isn't read as something shorter. */
    private static final String[] SUFFIXES = {"qa", "qi", "k", "m", "b", "t"};

    /** The power of 1000 each suffix in {@link #SUFFIXES} stands for. */
    private static final int[] POWERS = {5, 6, 1, 2, 3, 4};

    /** Not made. */
    private AmountText() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Read an amount: a number, with a suffix or not. Fractions round down, and amounts above
     * {@link MergedInventory#MAX_COUNT} are capped at it.
     *
     * @param text The text.
     * @return The amount, 0 or more; empty if it isn't one.
     */
    public static OptionalLong parse(@NonNull String text) {
        String clean = text.strip().toLowerCase(Locale.ROOT).replace(",", "").replace("_", "");
        int power = 0;
        for (int i = 0; i < SUFFIXES.length; ++i) {
            if (clean.endsWith(SUFFIXES[i])) {
                clean = clean.substring(0, clean.length() - SUFFIXES[i].length()).strip();
                power = POWERS[i];
                break;
            }
        }
        if (clean.isEmpty() || clean.charAt(0) == '-' || clean.startsWith("+")) {
            return OptionalLong.empty();
        }
        final BigDecimal number;
        try {
            number = new BigDecimal(clean);
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
        final BigDecimal amount = number.scaleByPowerOfTen(3 * power);
        if (amount.compareTo(BigDecimal.valueOf(MergedInventory.MAX_COUNT)) >= 0) {
            return OptionalLong.of(MergedInventory.MAX_COUNT);
        }
        return OptionalLong.of(amount.longValue());
    }

    /**
     * Read an amount to take: {@link #parse} or {@code half} or {@code all}, at most what there is.
     *
     * @param text The text.
     * @param available How many there are.
     * @return How many to take, 1 or more; empty if the text isn't an amount or comes to none.
     */
    public static OptionalLong take(@NonNull String text, long available) {
        if (available <= 0) {
            return OptionalLong.empty();
        }
        final String word = text.strip().toLowerCase(Locale.ROOT);
        final long amount;
        if (HALF.equals(word)) {
            amount = Math.max(1, available / 2);
        } else if (ALL.equals(word)) {
            amount = available;
        } else {
            final OptionalLong parsed = parse(word);
            if (parsed.isEmpty()) {
                return OptionalLong.empty();
            }
            amount = Math.min(parsed.getAsLong(), available);
        }
        return amount > 0 ? OptionalLong.of(amount) : OptionalLong.empty();
    }
}
