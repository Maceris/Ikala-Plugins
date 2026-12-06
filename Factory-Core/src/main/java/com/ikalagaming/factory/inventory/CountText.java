package com.ikalagaming.factory.inventory;

/**
 * Counts as players see them: exact up to {@value #EXACT_LIMIT}, then three significant figures
 * with a suffix, always rounded down, so a player never sees more than they have. See the
 * Inventories design doc, "Showing Counts".
 */
public final class CountText {

    /** The largest count shown exactly. */
    public static final long EXACT_LIMIT = 9999;

    /** The suffixes for each power of 1000, from thousands. */
    private static final String[] SUFFIXES = {"K", "M", "B", "T", "Qa", "Qi"};

    /** Not made. */
    private CountText() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * A count as shown on an icon.
     *
     * @param count The count, 0 or more.
     * @return Like {@code 9999}, {@code 10.2K}, {@code 152K}, {@code 1.52M} or {@code 2.30Qi}.
     */
    public static String of(long count) {
        if (count <= EXACT_LIMIT) {
            return Long.toString(count);
        }
        int power = 0;
        long scale = 1000;
        // The largest power of 1000 not above the count
        while (power + 1 < SUFFIXES.length && count / scale >= 1000) {
            scale *= 1000;
            ++power;
        }
        final long whole = count / scale;
        final long rest = count % scale;
        final String suffix = SUFFIXES[power];
        if (whole >= 100) {
            return whole + suffix;
        }
        if (whole >= 10) {
            // Divide the scale, not multiply the rest, which would overflow at Qi
            return whole + "." + rest / (scale / 10) + suffix;
        }
        final long hundredths = rest / (scale / 100);
        return whole + "." + (hundredths < 10 ? "0" : "") + hundredths + suffix;
    }

    /**
     * A count as shown in a tooltip: exact, with thousands separators.
     *
     * @param count The count.
     * @return Like {@code 2,305,843,009,213,693,952}.
     */
    public static String exact(long count) {
        return String.format(java.util.Locale.ROOT, "%,d", count);
    }
}
