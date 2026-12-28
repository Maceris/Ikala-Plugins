package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * How a language shows which part of an action a name is.
 *
 * @param before What goes before the name, or empty.
 * @param after What goes after it, or empty.
 * @param form What has to be true of the name's form, or null.
 * @param worse How much less likely it is than others.
 * @param onlyIn The slot of a sentence it can be in, or null for any.
 */
record Mark(@NonNull String before, @NonNull String after, Form form, int worse, String onlyIn) {

    /** Where the name goes, as three dots or the one character that looks like them. */
    static final Pattern GAP = Pattern.compile("\\.\\.\\.|\u2026");

    /**
     * Split what goes around a gap.
     *
     * @param text The text, such as {@code with ...}.
     * @return What is before and after it, or empty unless it has exactly one gap.
     */
    static Optional<String[]> split(@NonNull String text) {
        final String[] out = GAP.split(text, -1);
        return out.length == 2 ? Optional.of(out) : Optional.empty();
    }
}
