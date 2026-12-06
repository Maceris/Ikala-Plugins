package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.inventory.AmountText;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.SortedSet;
import java.util.function.ToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The inventory screen's search, in EMI's syntax. Every term must match:
 *
 * <ul>
 *   <li>{@code word}: the name or key contains it
 *   <li>{@code @mod}: the item's mod starts with it
 *   <li>{@code #tag}: the item has the tag, from itself, its material, or a parent tag
 *   <li>{@code $text}: the tooltip contains it
 *   <li>{@code /regex/}: the name or key matches the regular expression somewhere
 *   <li>{@code "two words"}: the name contains the phrase
 *   <li>{@code a|b}: either
 *   <li>{@code -term}: leaves out what the term matches
 *   <li>fields: {@code material:iron}, {@code mod:loto}, {@code tag:solid}, and {@code count} with
 *       {@code : = > < >= <=} and amounts like {@code 1m}
 * </ul>
 *
 * See the Inventories design doc, "Search".
 */
public final class ItemSearch {

    /** A search that matches everything. */
    public static final ItemSearch ALL = new ItemSearch(List.of());

    /** The material field. */
    public static final String FIELD_MATERIAL = "material";

    /** The mod field. */
    public static final String FIELD_MOD = "mod";

    /** The tag field. */
    public static final String FIELD_TAG = "tag";

    /** The count field. */
    public static final String FIELD_COUNT = "count";

    /** A field: its name, then the comparison, then the value. */
    private static final Pattern FIELD = Pattern.compile("^([a-z]+)(>=|<=|:|=|>|<)(.*)$");

    /** Each term, as its alternatives; every term must match. */
    private final List<Term> terms;

    /** What one alternative of a term tests. */
    @FunctionalInterface
    private interface Atom {
        /**
         * Whether an item matches.
         *
         * @param item The item.
         * @param count How many the player holds.
         * @return True if it matches.
         */
        boolean matches(@NonNull ItemInfo item, long count);
    }

    /**
     * One term of a search.
     *
     * @param alternatives Any of these matching is enough.
     * @param excluded Whether a match leaves the item out instead.
     */
    private record Term(@NonNull List<Atom> alternatives, boolean excluded) {}

    /**
     * A completion for the word being typed.
     *
     * @param label What to show, like {@code #solid}.
     * @param text The whole search with the word completed.
     */
    public record Completion(@NonNull String label, @NonNull String text) {}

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
        for (String word : words(text)) {
            final boolean excluded = word.startsWith("-") && word.length() > 1;
            final String body = excluded ? word.substring(1) : word;
            final List<Atom> alternatives = new ArrayList<>();
            // A regular expression keeps its | for itself
            final String[] parts = isRegex(body) ? new String[] {body} : body.split("\\|");
            for (String alternative : parts) {
                final Atom atom = atom(alternative);
                if (atom != null) {
                    alternatives.add(atom);
                }
            }
            if (!alternatives.isEmpty()) {
                terms.add(new Term(List.copyOf(alternatives), excluded));
            }
        }
        return terms.isEmpty() ? ALL : new ItemSearch(List.copyOf(terms));
    }

    /**
     * Whether a word is a regular expression, between slashes.
     *
     * @param word The word.
     * @return True for {@code /like this/}.
     */
    private static boolean isRegex(@NonNull String word) {
        return word.length() > 2 && word.startsWith("/") && word.endsWith("/");
    }

    /**
     * Read one alternative.
     *
     * @param text The alternative as typed.
     * @return What it tests, or null if it is empty.
     */
    private static Atom atom(@NonNull String text) {
        if (isRegex(text)) {
            try {
                final Pattern pattern =
                        Pattern.compile(
                                text.substring(1, text.length() - 1),
                                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                return (item, count) ->
                        pattern.matcher(item.name()).find() || pattern.matcher(item.key()).find();
            } catch (PatternSyntaxException e) {
                // Half typed: matches nothing until it is whole
                return (item, count) -> false;
            }
        }
        final String lower = text.toLowerCase(Locale.ROOT);
        final boolean quoted = lower.startsWith("\"");
        final String clean = lower.replace("\"", "");
        if (clean.isEmpty()) {
            return null;
        }
        if (quoted) {
            return (item, count) -> item.lowerName().contains(clean);
        }
        if (clean.startsWith("@")) {
            final String mod = clean.substring(1);
            return (item, count) -> item.mod().toLowerCase(Locale.ROOT).startsWith(mod);
        }
        if (clean.startsWith("#")) {
            return tag(clean.substring(1));
        }
        if (clean.startsWith("$")) {
            final String wanted = clean.substring(1);
            return (item, count) ->
                    item.lowerName().contains(wanted)
                            || item.tooltip().toLowerCase(Locale.ROOT).contains(wanted);
        }
        final Atom field = field(clean);
        if (field != null) {
            return field;
        }
        return (item, count) ->
                item.lowerName().contains(clean)
                        || item.key().toLowerCase(Locale.ROOT).contains(clean);
    }

    /**
     * A tag test: the item has the tag, with or without its namespace.
     *
     * @param wanted The tag, lowercase.
     * @return The test.
     */
    private static Atom tag(@NonNull String wanted) {
        return (item, count) -> {
            for (String tag : item.tags()) {
                if (tag.equals(wanted) || tag.substring(tag.indexOf(':') + 1).equals(wanted)) {
                    return true;
                }
            }
            return false;
        };
    }

    /**
     * A field test, like {@code material:iron} or {@code count>1m}.
     *
     * @param text The alternative, lowercase.
     * @return The test, or null if the text isn't a known field.
     */
    private static Atom field(@NonNull String text) {
        final Matcher matcher = FIELD.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        final String key = matcher.group(1);
        final String op = matcher.group(2);
        final String value = matcher.group(3);
        final boolean equality = ":".equals(op) || "=".equals(op);
        return switch (key) {
            case FIELD_MATERIAL ->
                    equality
                            ? (item, count) ->
                                    item.material().toLowerCase(Locale.ROOT).contains(value)
                            : null;
            case FIELD_MOD ->
                    equality
                            ? (item, count) -> item.mod().toLowerCase(Locale.ROOT).startsWith(value)
                            : null;
            case FIELD_TAG -> equality ? tag(value) : null;
            case FIELD_COUNT -> count(op, value);
                // Not a field, like a full key: a word
            default -> null;
        };
    }

    /**
     * A count test, like {@code count>1m}.
     *
     * @param op The comparison.
     * @param value The amount as typed.
     * @return The test; one that matches nothing while the amount is half typed.
     */
    private static Atom count(@NonNull String op, @NonNull String value) {
        final OptionalLong amount = AmountText.parse(value);
        if (amount.isEmpty()) {
            return (item, count) -> false;
        }
        final long limit = amount.getAsLong();
        return switch (op) {
            case ">" -> (item, count) -> count > limit;
            case "<" -> (item, count) -> count < limit;
            case ">=" -> (item, count) -> count >= limit;
            case "<=" -> (item, count) -> count <= limit;
            default -> (item, count) -> count == limit;
        };
    }

    /**
     * Split text into words at spaces outside quotes and regular expressions.
     *
     * @param text The text.
     * @return The words, quotes and slashes kept.
     */
    private static List<String> words(@NonNull String text) {
        final List<String> words = new ArrayList<>();
        final StringBuilder word = new StringBuilder();
        boolean quoted = false;
        boolean regex = false;
        for (int i = 0; i < text.length(); ++i) {
            final char c = text.charAt(i);
            if (c == '"' && !regex) {
                quoted = !quoted;
            } else if (c == '/' && !quoted) {
                // A slash opens a regular expression at the start of a word, after any -
                final boolean atStart = word.isEmpty() || "-".contentEquals(word);
                if (atStart) {
                    regex = true;
                } else if (regex) {
                    regex = false;
                }
            }
            if (Character.isWhitespace(c) && !quoted && !regex) {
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
     * @param item The item.
     * @param count How many the player holds, for {@code count} fields.
     * @return True if every term matches.
     */
    public boolean matches(@NonNull ItemInfo item, long count) {
        for (Term term : terms) {
            boolean any = false;
            for (Atom alternative : term.alternatives()) {
                if (alternative.matches(item, count)) {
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
     * The items that match, in the order given.
     *
     * @param items The items' keys.
     * @param catalog What is known about them.
     * @param counts How many of each the player holds.
     * @return The keys that match.
     */
    public List<String> filter(
            @NonNull Iterable<String> items,
            @NonNull ItemCatalog catalog,
            @NonNull ToLongFunction<String> counts) {
        final List<String> shown = new ArrayList<>();
        for (String key : items) {
            if (matches(catalog.info(key), counts.applyAsLong(key))) {
                shown.add(key);
            }
        }
        return shown;
    }

    /**
     * Completions for the last word of a search, when it names a mod, tag or material: {@code @},
     * {@code #}, {@code mod:}, {@code tag:} and {@code material:}, after a {@code -} or the last
     * {@code |} too.
     *
     * @param text The search as typed.
     * @param catalog Where the names come from.
     * @param most The most to give.
     * @return The completions, sorted; empty when the last word names none of those.
     */
    public static List<Completion> completions(
            @NonNull String text, @NonNull ItemCatalog catalog, int most) {
        if (text.isEmpty() || Character.isWhitespace(text.charAt(text.length() - 1))) {
            return List.of();
        }
        final int start = text.lastIndexOf(' ') + 1;
        final String typed = text.substring(start);
        int from = typed.lastIndexOf('|') + 1;
        if (from == 0 && typed.startsWith("-")) {
            from = 1;
        }
        final String kept = text.substring(0, start + from);
        final String word = typed.substring(from).toLowerCase(Locale.ROOT);
        final String prefix;
        final SortedSet<String> names;
        if (word.startsWith("@")) {
            prefix = "@";
            names = catalog.mods();
        } else if (word.startsWith("#")) {
            prefix = "#";
            names = catalog.tags();
        } else if (word.startsWith(FIELD_MATERIAL + ":")) {
            prefix = FIELD_MATERIAL + ":";
            names = catalog.materials();
        } else if (word.startsWith(FIELD_MOD + ":")) {
            prefix = FIELD_MOD + ":";
            names = catalog.mods();
        } else if (word.startsWith(FIELD_TAG + ":")) {
            prefix = FIELD_TAG + ":";
            names = catalog.tags();
        } else {
            return List.of();
        }
        final String partial = word.substring(prefix.length());
        final List<Completion> found = new ArrayList<>();
        for (String name : names) {
            if (found.size() >= most) {
                break;
            }
            if (name.startsWith(partial) && !name.equals(partial)) {
                found.add(new Completion(prefix + name, kept + prefix + name + " "));
            }
        }
        return found;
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
}
