package com.ikalagaming.rpg.pack;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which versions of a pack will do.
 *
 * @param text How it was written, like {@code >=0.1 <0.2}.
 * @param limits What a version must all be.
 */
public record VersionRange(@NonNull String text, @NonNull List<Limit> limits) {

    /** One limit: how to compare, then a version. */
    private static final Pattern FORMAT = Pattern.compile("(>=|<=|>|<|=)?(\\d[\\d.]*)");

    /**
     * One limit.
     *
     * @param comparison How to compare: {@code >=}, {@code <=}, {@code >}, {@code <} or {@code =}.
     * @param version What to compare with.
     */
    public record Limit(@NonNull String comparison, @NonNull Version version) {
        /**
         * Whether a version is within this limit.
         *
         * @param candidate The version.
         * @return True if it is.
         */
        boolean allows(@NonNull Version candidate) {
            final int order = candidate.compareTo(version);
            return switch (comparison) {
                case ">=" -> order >= 0;
                case "<=" -> order <= 0;
                case ">" -> order > 0;
                case "<" -> order < 0;
                default -> order == 0;
            };
        }
    }

    /** Makes the limits unchangeable. */
    public VersionRange {
        limits = List.copyOf(limits);
    }

    /**
     * Read a range.
     *
     * @param text Limits with spaces between them, like {@code >=0.1 <0.2}. A version alone means
     *     exactly that one.
     * @return The range.
     * @throws IllegalArgumentException If it isn't one.
     */
    public static VersionRange parse(@NonNull String text) {
        final List<Limit> limits = new ArrayList<>();
        for (String part : text.trim().split("\\s+")) {
            final Matcher matcher = FORMAT.matcher(part);
            if (!matcher.matches()) {
                throw new IllegalArgumentException(text + " isn't a range of versions");
            }
            limits.add(
                    new Limit(
                            matcher.group(1) == null ? "=" : matcher.group(1),
                            Version.parse(matcher.group(2))));
        }
        return new VersionRange(text, limits);
    }

    /**
     * Whether a version will do.
     *
     * @param version The version.
     * @return True if every limit allows it.
     */
    public boolean allows(@NonNull Version version) {
        return limits.stream().allMatch(limit -> limit.allows(version));
    }

    @Override
    public String toString() {
        return text;
    }
}
