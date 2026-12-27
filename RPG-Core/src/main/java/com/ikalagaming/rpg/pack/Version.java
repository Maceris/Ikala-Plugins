package com.ikalagaming.rpg.pack;

import lombok.NonNull;

import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A pack's version.
 *
 * @param major The first number.
 * @param minor The second number, 0 if it wasn't given.
 * @param patch The third number, 0 if it wasn't given.
 */
public record Version(int major, int minor, int patch) implements Comparable<Version> {

    /** One to three whole numbers. */
    private static final Pattern FORMAT =
            Pattern.compile("(\\d{1,6})(?:\\.(\\d{1,6}))?(?:\\.(\\d{1,6}))?");

    /** The order of versions. */
    private static final Comparator<Version> ORDER =
            Comparator.comparingInt(Version::major)
                    .thenComparingInt(Version::minor)
                    .thenComparingInt(Version::patch);

    /**
     * Read a version.
     *
     * @param text One to three whole numbers, like {@code 0.1} or {@code 1.4.2}.
     * @return The version.
     * @throws IllegalArgumentException If it isn't one.
     */
    public static Version parse(@NonNull String text) {
        final Matcher matcher = FORMAT.matcher(text.trim());
        if (!matcher.matches()) {
            throw new IllegalArgumentException(text + " isn't a version");
        }
        return new Version(
                Integer.parseInt(matcher.group(1)), part(matcher.group(2)), part(matcher.group(3)));
    }

    /**
     * A part that may be left out.
     *
     * @param digits The digits, or null.
     * @return The number, 0 if left out.
     */
    private static int part(String digits) {
        return digits == null ? 0 : Integer.parseInt(digits);
    }

    @Override
    public int compareTo(@NonNull Version other) {
        return ORDER.compare(this, other);
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch;
    }
}
