package com.ikalagaming.factory.gui;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * The inventory screen's search, in EMI's syntax: words the name contains, {@code @mod}, {@code
 * #tag}, {@code "exact phrase"}, {@code a|b} for either, and {@code -term} to leave out. Every term
 * must match. See the Inventories design doc, "Search".
 *
 * <p>Tooltip text, regular expressions and fields come later.
 */
public final class ItemSearch {

    /** A search that matches everything. */
    public static final ItemSearch ALL = new ItemSearch(List.of());

    /** Each term, as its alternatives; every term must match. */
    private final List<Term> terms;

    /**
     * One term of a search.
     *
     * @param alternatives Any of these matching is enough.
     * @param excluded Whether a match leaves the item out instead.
     */
    private record Term(@NonNull List<String> alternatives, boolean excluded) {}

    /**
     * A search.
     *
     * @param terms The terms.
     */
    private ItemSearch(@NonNull List<Term> terms) {
        this.terms = terms;
    }

    /**
     * Read a search as typed.
     *
     * @param text The text.
     * @return The search.
     */
    public static ItemSearch parse(@NonNull String text) {
        final List<Term> terms = new ArrayList<>();
        for (String word : words(text.toLowerCase(Locale.ROOT))) {
            final boolean excluded = word.startsWith("-") && word.length() > 1;
            final String body = excluded ? word.substring(1) : word;
            final List<String> alternatives = new ArrayList<>();
            for (String alternative : body.split("\\|")) {
                final String clean = alternative.replace("\"", "");
                if (!clean.isEmpty()) {
                    alternatives.add(clean);
                }
            }
            if (!alternatives.isEmpty()) {
                terms.add(new Term(List.copyOf(alternatives), excluded));
            }
        }
        return terms.isEmpty() ? ALL : new ItemSearch(List.copyOf(terms));
    }

    /**
     * Split text into words at spaces outside quotes.
     *
     * @param text The text.
     * @return The words, quotes kept.
     */
    private static List<String> words(@NonNull String text) {
        final List<String> words = new ArrayList<>();
        final StringBuilder word = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); ++i) {
            final char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            }
            if (Character.isWhitespace(c) && !quoted) {
                if (!word.isEmpty()) {
                    words.add(word.toString());
                    word.setLength(0);
                }
            } else {
                word.append(c);
            }
        }
        if (!word.isEmpty()) {
            words.add(word.toString());
        }
        return words;
    }

    /**
     * Whether an item matches.
     *
     * @param item The item's full name, like {@code lotomation:oak_planks}.
     * @param tags The item's tags.
     * @return True if every term matches.
     */
    public boolean matches(@NonNull String item, @NonNull Set<String> tags) {
        for (Term term : terms) {
            boolean any = false;
            for (String alternative : term.alternatives()) {
                if (matchesOne(alternative, item, tags)) {
                    any = true;
                    break;
                }
            }
            if (any == term.excluded()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether one alternative matches an item.
     *
     * @param alternative The alternative, lowercase.
     * @param item The item's full name.
     * @param tags The item's tags.
     * @return True if it matches.
     */
    private static boolean matchesOne(
            @NonNull String alternative, @NonNull String item, @NonNull Set<String> tags) {
        final int colon = item.indexOf(':');
        if (alternative.startsWith("@")) {
            return colon > 0 && item.substring(0, colon).startsWith(alternative.substring(1));
        }
        if (alternative.startsWith("#")) {
            final String wanted = alternative.substring(1);
            return tags.stream().anyMatch(tag -> tag.toLowerCase(Locale.ROOT).equals(wanted));
        }
        return displayName(item).toLowerCase(Locale.ROOT).contains(alternative)
                || item.substring(colon + 1).contains(alternative);
    }

    /**
     * An item's name to show, from its full name until items have localized names: {@code
     * lotomation:oak_planks} shows as {@code Oak Planks}.
     *
     * @param item The item's full name.
     * @return The name.
     */
    public static String displayName(@NonNull String item) {
        final String path = item.substring(item.indexOf(':') + 1);
        final String last = path.substring(path.lastIndexOf('/') + 1);
        final StringBuilder name = new StringBuilder();
        for (String part : last.split("_")) {
            if (part.isEmpty()) {
                continue;
            }
            if (!name.isEmpty()) {
                name.append(' ');
            }
            name.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return name.toString();
    }

    /**
     * Filter and sort items for a grid: by name to show, ties broken by full name, so the same
     * items always come in the same order.
     *
     * @param items The items' full names.
     * @param tagsOf Each item's tags.
     * @return The items that match, sorted.
     */
    public List<String> filter(
            @NonNull Iterable<String> items, @NonNull Function<String, Set<String>> tagsOf) {
        final List<String> shown = new ArrayList<>();
        for (String item : items) {
            if (matches(item, tagsOf.apply(item))) {
                shown.add(item);
            }
        }
        shown.sort(
                java.util.Comparator.comparing(
                                (String item) -> displayName(item).toLowerCase(Locale.ROOT))
                        .thenComparing(item -> item));
        return shown;
    }
}
